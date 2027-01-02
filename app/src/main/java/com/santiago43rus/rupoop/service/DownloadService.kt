package com.santiago43rus.rupoop.service

import android.app.*
import android.content.Intent
import android.os.Environment
import android.os.IBinder
import android.util.Log
import com.santiago43rus.rupoop.data.DownloadItem
import com.santiago43rus.rupoop.data.DownloadStatus
import com.santiago43rus.rupoop.data.DownloadTracker
import com.santiago43rus.rupoop.data.SettingsManager
import com.santiago43rus.rupoop.network.RetrofitClient
import com.santiago43rus.rupoop.network.SearchHttpClient
import com.santiago43rus.rupoop.parser.UniversalVideoParser
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class DownloadService : Service() {
    internal val CHANNEL_ID = "download_channel"
    internal val CHANNEL_COMPLETE_ID = "download_complete_channel"
    internal val CHANNEL_SILENT_ID = "download_silent_channel_v2"
    private val serviceJob = SupervisorJob()
    internal val serviceScope = CoroutineScope(Dispatchers.IO + serviceJob)

    private val defaultDownloadClient: OkHttpClient by lazy {
        SearchHttpClient.baseClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
    private val vkDownloadClient: OkHttpClient by lazy {
        SearchHttpClient.vkClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
    private val okDownloadClient: OkHttpClient by lazy {
        SearchHttpClient.okClient.newBuilder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    internal fun clientFor(url: String): OkHttpClient = when {
        url.contains("vk", ignoreCase = true) || url.contains("userapi", ignoreCase = true) -> vkDownloadClient
        url.contains("okcdn", ignoreCase = true) || url.contains("ok.ru", ignoreCase = true) -> okDownloadClient
        else -> defaultDownloadClient
    }

    internal lateinit var downloadTracker: DownloadTracker

    internal val activeTasks = java.util.concurrent.ConcurrentHashMap<String, DownloadTask>()
    internal var foregroundVideoId: String? = null
    internal var isServiceForeground = false

    companion object {
        const val ACTION_DOWNLOAD_COMPLETE = "com.santiago43rus.rupoop.DOWNLOAD_COMPLETE"
        const val ACTION_DOWNLOAD_ERROR = "com.santiago43rus.rupoop.DOWNLOAD_ERROR"
        const val ACTION_DOWNLOAD_CANCELLED = "com.santiago43rus.rupoop.DOWNLOAD_CANCELLED"
        const val ACTION_DOWNLOAD_PAUSED = "com.santiago43rus.rupoop.DOWNLOAD_PAUSED"
        const val ACTION_DOWNLOAD_RESUMED = "com.santiago43rus.rupoop.DOWNLOAD_RESUMED"
        const val ACTION_UPDATE_CONCURRENCY = "com.santiago43rus.rupoop.UPDATE_CONCURRENCY"
        const val ACTION_PLAYBACK_STATE_CHANGED = "com.santiago43rus.rupoop.PLAYBACK_STATE_CHANGED"

        var isVideoPlaying: Boolean = false
        var activeInstance: DownloadService? = null

        internal fun sanitizeTitle(title: String): String {
            val cleaned = title.replace("[^a-zA-Z0-9А-Яа-я]".toRegex(), "_")
                .replace("_+".toRegex(), "_")
                .trim('_')
            // Cap at 50 chars so UTF-8 Cyrillic (2 bytes/char) + suffix stays well below 255 bytes
            return cleaned.take(50).ifEmpty { "video" }
        }

        internal fun sanitizeIdSegment(raw: String): String {
            val cleaned = raw.replace("[^a-zA-Z0-9_-]".toRegex(), "_")
                .replace("_+".toRegex(), "_")
                .trim('_')
            return cleaned.take(48).ifEmpty { "video" }
        }

        internal fun buildDownloadFile(isAudio: Boolean, title: String, uploadId: String): File {
            val dir = if (isAudio) {
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
            } else {
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
            }
            if (!dir.exists()) dir.mkdirs()
            val ext = if (isAudio) "m4a" else "mp4"
            return File(dir, "${sanitizeTitle(title)}_rupoop_${uploadId}.$ext")
        }

        internal fun buildTempAudioFile(cacheDir: File, title: String, uploadId: String): File {
            return File(cacheDir, "${sanitizeTitle(title)}_temp_${uploadId}.mp4")
        }

        fun updateConcurrency(context: android.content.Context) {
            val inst = activeInstance
            if (inst != null) {
                inst.serviceScope.launch { inst.processQueue() }
            } else {
                try {
                    context.startService(Intent(context, DownloadService::class.java).apply {
                        action = ACTION_UPDATE_CONCURRENCY
                    })
                } catch (_: Exception) {}
            }
        }

        fun onPlaybackStateChanged(context: android.content.Context, isPlaying: Boolean) {
            isVideoPlaying = isPlaying
            val inst = activeInstance
            if (inst != null) {
                inst.serviceScope.launch { inst.processQueue() }
            } else {
                try {
                    context.startService(Intent(context, DownloadService::class.java).apply {
                        action = ACTION_PLAYBACK_STATE_CHANGED
                        putExtra("IS_PLAYING", isPlaying)
                    })
                } catch (_: Exception) {}
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
        createNotificationChannel()
        downloadTracker = DownloadTracker.getInstance(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        Log.d("DownloadService", "onStartCommand action: $action")

        if (action == ACTION_UPDATE_CONCURRENCY) {
            processQueue()
            return START_NOT_STICKY
        }
        if (action == ACTION_PLAYBACK_STATE_CHANGED) {
            isVideoPlaying = intent.getBooleanExtra("IS_PLAYING", false)
            processQueue()
            return START_NOT_STICKY
        }

        val actionVideoId = intent?.getStringExtra("VIDEO_ID") ?: ""

        when (action) {
            "CANCEL" -> {
                if (actionVideoId.isNotEmpty()) {
                    bumpGeneration(actionVideoId)
                    val task = activeTasks[actionVideoId]
                    if (task != null) {
                        task.isCancelled = true
                        task.job?.cancel()
                        task.outputFile?.let { if (it.exists()) it.delete() }
                        activeTasks.remove(actionVideoId)
                    } else {
                        val tracked = downloadTracker.downloads.value.find { it.videoId == actionVideoId }
                        tracked?.filePath?.let { path ->
                            val f = File(path)
                            if (f.exists()) f.delete()
                            val partFile = File("$path.part")
                            if (partFile.exists()) partFile.delete()
                        }
                    }
                    downloadTracker.updateStatus(actionVideoId, DownloadStatus.CANCELLED)
                    sendBroadcast(Intent(ACTION_DOWNLOAD_CANCELLED).putExtra("video_id", actionVideoId))
                    releaseProgressNotification(actionVideoId)
                    checkAndStopService()
                    processQueue()
                }
                return START_NOT_STICKY
            }
            "PAUSE" -> {
                if (actionVideoId.isNotEmpty()) {
                    bumpGeneration(actionVideoId)
                    val task = activeTasks[actionVideoId]
                    if (task != null) {
                        task.isPausedByUser = true
                        task.isPaused = true
                        task.isSuspended = false
                        downloadTracker.updateStatus(actionVideoId, DownloadStatus.PAUSED)
                        sendBroadcast(Intent(ACTION_DOWNLOAD_PAUSED).putExtra("video_id", actionVideoId))
                        if (foregroundVideoId == actionVideoId) {
                            foregroundVideoId = null
                            isServiceForeground = false
                            stopForegroundSafely(removeNotification = false)
                        }
                        updateNotification(task.videoId, task.title, task.currentProgressPercent(), task.isAudio, true, "Приостановлено")
                        task.job?.cancel()
                        Log.d("DownloadService", "Paused active task: $actionVideoId")
                        checkAndStopService()
                        processQueue()
                    } else {
                        val tracked = downloadTracker.downloads.value.find { it.videoId == actionVideoId }
                        if (tracked != null) {
                            val isAudioTrack = tracked.filePath?.endsWith(".m4a") == true || tracked.filePath?.endsWith(".mp3") == true
                            if (foregroundVideoId == actionVideoId) {
                                foregroundVideoId = null
                                isServiceForeground = false
                                stopForegroundSafely(removeNotification = false)
                            }
                            updateNotification(actionVideoId, tracked.title, tracked.progress, isAudioTrack, true, "Приостановлено")
                            downloadTracker.updateStatus(actionVideoId, DownloadStatus.PAUSED)
                            sendBroadcast(Intent(ACTION_DOWNLOAD_PAUSED).putExtra("video_id", actionVideoId))
                        }
                    }
                }
                return START_NOT_STICKY
            }
            "RESUME" -> {
                if (actionVideoId.isNotEmpty()) {
                    bumpGeneration(actionVideoId)
                    val activeTask = activeTasks[actionVideoId]
                    if (activeTask != null) {
                        activeTask.isPausedByUser = false
                        activeTask.isPaused = false
                        downloadTracker.updateStatus(actionVideoId, DownloadStatus.PENDING)
                        sendBroadcast(Intent(ACTION_DOWNLOAD_RESUMED).putExtra("video_id", actionVideoId))
                        Log.d("DownloadService", "Resuming task: $actionVideoId")
                        processQueue()
                    } else {
                        val tracked = downloadTracker.downloads.value.find { it.videoId == actionVideoId }
                        if (tracked != null) {
                            serviceScope.launch {
                                try {
                                    val srcUrl = tracked.sourceUrl
                                    val isExternal = !srcUrl.isNullOrBlank() &&
                                        UniversalVideoParser.isHttpUrl(srcUrl) &&
                                        !UniversalVideoParser.isRutubeUrl(srcUrl)
                                    var resolvedUrl: String?
                                    var resolvedHeaders: Map<String, String> = tracked.headers
                                    if (isExternal && srcUrl != null) {
                                        val parsed = UniversalVideoParser.parse(
                                            srcUrl,
                                            ageConfirmed = SettingsManager(this@DownloadService).ageVerified18Plus
                                        )
                                        resolvedUrl = parsed?.streamUrl
                                        if (parsed != null && parsed.headers.isNotEmpty()) {
                                            resolvedHeaders = parsed.headers
                                        }
                                    } else {
                                        val realId = if (!srcUrl.isNullOrBlank()) {
                                            UniversalVideoParser.extractRutubeId(srcUrl) ?: actionVideoId.substringBefore("___")
                                        } else {
                                            actionVideoId.substringBefore("___")
                                        }
                                        val opt = RetrofitClient.api.getVideoOptions(realId)
                                        resolvedUrl = opt.videoBalancer?.m3u8
                                    }

                                    if (!resolvedUrl.isNullOrBlank()) {
                                        val isAudioTrack = tracked.filePath?.endsWith(".m4a") == true || tracked.filePath?.endsWith(".mp3") == true
                                        val quality = tracked.quality.ifBlank {
                                            SettingsManager(this@DownloadService).downloadQuality.ifBlank { "1080" }
                                        }
                                        val task = DownloadTask(
                                            this@DownloadService,
                                            actionVideoId,
                                            resolvedUrl,
                                            tracked.title,
                                            quality,
                                            isAudioTrack,
                                            tracked.thumbnailUrl,
                                            resolvedHeaders
                                        )
                                        activeTasks[actionVideoId] = task
                                        downloadTracker.updateStatus(actionVideoId, DownloadStatus.PENDING)
                                        sendBroadcast(Intent(ACTION_DOWNLOAD_RESUMED).putExtra("video_id", actionVideoId))
                                        processQueue()
                                    } else {
                                        downloadTracker.updateStatus(actionVideoId, DownloadStatus.ERROR, "Не удалось получить ссылку на поток")
                                    }
                                } catch (e: Exception) {
                                    Log.e("DownloadService", "Error resuming task", e)
                                    downloadTracker.updateStatus(actionVideoId, DownloadStatus.ERROR, e.message)
                                }
                            }
                        }
                    }
                }
                return START_NOT_STICKY
            }
        }

        val url = intent?.getStringExtra("VIDEO_URL") ?: return START_NOT_STICKY
        val title = intent.getStringExtra("TITLE") ?: "Video"
        val requestedVideoId = intent.getStringExtra("VIDEO_ID") ?: ""
        val quality = intent.getStringExtra("QUALITY") ?: "1080"
        val isAudioTrack = intent.getBooleanExtra("IS_AUDIO", false)
        val thumbnailUrl = intent.getStringExtra("THUMBNAIL_URL")
        val sourceUrl = intent.getStringExtra("SOURCE_URL")
        val headerKeys = intent.getStringArrayListExtra("HEADERS_KEYS") ?: arrayListOf()
        val headerValues = intent.getStringArrayListExtra("HEADERS_VALUES") ?: arrayListOf()
        val headersMap = headerKeys.zip(headerValues).toMap()

        if (requestedVideoId.isNotEmpty()) {
            val uploadId = generateUploadId(requestedVideoId, isAudioTrack)
            val path = buildDownloadFile(isAudioTrack, title, uploadId).absolutePath

            downloadTracker.addDownload(DownloadItem(
                videoId = uploadId,
                title = title,
                thumbnailUrl = thumbnailUrl,
                filePath = path,
                status = DownloadStatus.PENDING,
                sourceUrl = sourceUrl,
                headers = headersMap,
                quality = quality
            ))

            val task = DownloadTask(this, uploadId, url, title, quality, isAudioTrack, thumbnailUrl, headersMap)
            activeTasks[uploadId] = task

            val showNotif = SettingsManager(this).showDownloadNotifications
            if (showNotif || foregroundVideoId == null) {
                updateNotification(uploadId, title, 0, isAudioTrack, false, "В очереди...")
            }

            processQueue()
        }

        return START_NOT_STICKY
    }

    @Synchronized
    internal fun processQueue() {
        val settingsManager = SettingsManager(this)
        val maxAllowed = settingsManager.maxConcurrentDownloads.coerceIn(1, 4)
        val isWatching = isVideoPlaying || (com.santiago43rus.rupoop.AppViewModel.instance?.playbackController?.let {
            it.playerState != com.santiago43rus.rupoop.util.PlayerState.CLOSED && it.isPlaying
        } == true)
        val effectiveMax = if (isWatching && maxAllowed > 1) 1 else maxAllowed

        val orderedTasks = activeTasks.values.sortedBy { it.orderTimestamp }
        val eligibleTasks = orderedTasks.filter { !it.isCancelled && !it.isPausedByUser }

        val runningTasks = eligibleTasks.filter { it.isRunning }
        val pendingTasks = eligibleTasks.filter { !it.isRunning }

        if (runningTasks.size > effectiveMax) {
            val toSuspend = runningTasks.drop(effectiveMax)
            for (task in toSuspend) {
                task.suspendTask()
            }
        } else if (runningTasks.size < effectiveMax) {
            val availableSlots = effectiveMax - runningTasks.size
            val toStart = pendingTasks.take(availableSlots)
            for (task in toStart) {
                task.startOrResume()
            }
        }
        checkAndStopService()
    }

    /**
     * Builds a unique, filesystem-safe upload id: "<safeRealId>___<type>_<timestamp>_<rand>".
     * Matches DownloadIndexer.parseRupoopFile and RESUME id recovery.
     */
    private fun generateUploadId(realVideoId: String, isAudio: Boolean): String {
        val basePart = realVideoId.substringBefore("___")
        val safeBase = sanitizeIdSegment(basePart)
        val type = if (isAudio) "audio" else "video"
        val suffix = "${System.currentTimeMillis()}_${(1000..9999).random()}"
        return "${safeBase}___${type}_${suffix}"
    }

    internal fun checkAndStopService() {
        val nextTask = activeTasks.values.firstOrNull { it.isRunning }

        if (nextTask == null) {
            if (activeTasks.isEmpty() || activeTasks.values.none { it.isRunning || (!it.isCancelled && !it.isPausedByUser) }) {
                if (foregroundVideoId != null) {
                    foregroundVideoId = null
                    isServiceForeground = false
                    stopForegroundSafely(removeNotification = true)
                }
                stopSelf()
            }
            return
        }

        if (foregroundVideoId != nextTask.videoId) {
            foregroundVideoId = nextTask.videoId
            isServiceForeground = false
            updateNotification(
                nextTask.videoId,
                nextTask.title,
                nextTask.currentProgressPercent(),
                nextTask.isAudio,
                false
            )
        }
    }

    override fun onDestroy() {
        if (activeInstance == this) {
            activeInstance = null
        }
        serviceJob.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
