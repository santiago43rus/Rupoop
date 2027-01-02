package com.santiago43rus.rupoop.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

// Step by 10 so per-upload PendingIntent request codes (notifId + 1..9) never collide.
internal val notifIdCounter = AtomicInteger(1000)
internal val uploadToNotifId = ConcurrentHashMap<String, Int>()
private const val COMPLETE_NOTIF_OFFSET = 100_000

internal fun getOrCreateNotifId(uploadId: String): Int {
    uploadToNotifId[uploadId]?.let { return it }
    val created = notifIdCounter.getAndAdd(10)
    return uploadToNotifId.putIfAbsent(uploadId, created) ?: created
}

internal fun getCompleteNotifId(uploadId: String): Int =
    getOrCreateNotifId(uploadId) + COMPLETE_NOTIF_OFFSET

// Generation counter per upload. Bumped on every explicit state change (pause/resume/cancel/complete/error).
// A background progress update from DownloadTask's coroutine is tagged with the generation
// it started with; if that generation is stale by the time it's about to be posted, it's dropped
// instead of clobbering the more recent state.
internal val uploadGeneration = ConcurrentHashMap<String, AtomicInteger>()

private fun getOrCreateGeneration(uploadId: String): AtomicInteger {
    uploadGeneration[uploadId]?.let { return it }
    val created = AtomicInteger(0)
    return uploadGeneration.putIfAbsent(uploadId, created) ?: created
}

internal fun bumpGeneration(uploadId: String): Int =
    getOrCreateGeneration(uploadId).incrementAndGet()

internal fun currentGeneration(uploadId: String): Int =
    getOrCreateGeneration(uploadId).get()

internal fun DownloadService.createNotificationChannel() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = getSystemService(NotificationManager::class.java)
    val serviceChannel = NotificationChannel(CHANNEL_ID, "Download Service", NotificationManager.IMPORTANCE_LOW)
    manager?.createNotificationChannel(serviceChannel)
    val completeChannel = NotificationChannel(CHANNEL_COMPLETE_ID, "Download Complete", NotificationManager.IMPORTANCE_DEFAULT).apply {
        description = "Уведомления о завершении загрузки"
    }
    manager?.createNotificationChannel(completeChannel)
    val silentChannel = NotificationChannel(CHANNEL_SILENT_ID, "Download Service (Silent)", NotificationManager.IMPORTANCE_MIN).apply {
        description = "Тихие уведомления для скачивания в фоновом режиме"
        setShowBadge(false)
        enableLights(false)
        enableVibration(false)
        setSound(null, null)
    }
    manager?.createNotificationChannel(silentChannel)
}

internal fun DownloadService.createNotification(
    title: String,
    progress: Int,
    uploadId: String,
    isAudioTrack: Boolean,
    isPaused: Boolean,
    statusText: String? = null,
    showNotif: Boolean
): Notification {
    val notifId = getOrCreateNotifId(uploadId)

    val cancelIntent = Intent(this, DownloadService::class.java).apply {
        action = "CANCEL"
        putExtra("VIDEO_ID", uploadId)
    }
    val cancelPendingIntent = PendingIntent.getService(
        this,
        notifId + 1,
        cancelIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val channelId = if (showNotif) CHANNEL_ID else CHANNEL_SILENT_ID

    val contentIntent = PendingIntent.getActivity(
        this,
        notifId + 2,
        Intent(this, Class.forName("com.santiago43rus.rupoop.MainActivity")).apply {
            action = "OPEN_DOWNLOADS"
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        },
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val displayTitle = if (isAudioTrack) "Загрузка аудио: $title" else "Загрузка: $title"
    val displayText = statusText?.let { if (progress > 0) "$it • $progress%" else it } ?: "Скачивание... $progress%"

    val builder = NotificationCompat.Builder(this, channelId)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(displayTitle)
        .setContentText(displayText)
        .setOngoing(!isPaused && statusText == null)
        .setProgress(100, progress.coerceIn(0, 100), false)
        .setPriority(if (showNotif) NotificationCompat.PRIORITY_LOW else NotificationCompat.PRIORITY_MIN)
        .setContentIntent(contentIntent)
        .setSilent(true)
        .setOnlyAlertOnce(true)

    val playPauseAction = if (isPaused || (statusText != null && statusText.contains("Приостановлено"))) {
        val resumeIntent = Intent(this, DownloadService::class.java).apply {
            action = "RESUME"
            putExtra("VIDEO_ID", uploadId)
        }
        val resumePendingIntent = PendingIntent.getService(
            this,
            notifId + 3,
            resumeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        NotificationCompat.Action(android.R.drawable.ic_media_play, "Возобновить", resumePendingIntent)
    } else {
        val pauseIntent = Intent(this, DownloadService::class.java).apply {
            action = "PAUSE"
            putExtra("VIDEO_ID", uploadId)
        }
        val pausePendingIntent = PendingIntent.getService(
            this,
            notifId + 4,
            pauseIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        NotificationCompat.Action(android.R.drawable.ic_media_pause, "Пауза", pausePendingIntent)
    }

    builder.addAction(playPauseAction)
    builder.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Отмена", cancelPendingIntent)

    return builder.build()
}

internal fun DownloadService.updateNotification(
    uploadId: String,
    title: String,
    progress: Int,
    isAudioTrack: Boolean,
    isPaused: Boolean,
    statusText: String? = null,
    generation: Int? = null
) {
    if (generation != null && generation != currentGeneration(uploadId)) {
        return
    }

    val manager = getSystemService(NotificationManager::class.java) ?: return
    val showNotif = com.santiago43rus.rupoop.data.SettingsManager(this).showDownloadNotifications

    val notifId = getOrCreateNotifId(uploadId)
    val notification = createNotification(title, progress, uploadId, isAudioTrack, isPaused, statusText, showNotif)

    // Always satisfy startForegroundService contract when no foreground task is attached yet.
    if (foregroundVideoId == null && !isPaused && (statusText == null || statusText == "В очереди...")) {
        foregroundVideoId = uploadId
    }

    if (foregroundVideoId == uploadId) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(notifId, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(notifId, notification)
            }
            isServiceForeground = true
        } catch (e: Exception) {
            Log.e("DownloadService", "Error updating foreground notification", e)
            manager.notify(notifId, notification)
        }
    } else {
        manager.notify(notifId, notification)
    }
}

/**
 * Releases the foreground anchor from [finishedUploadId] (transferring it to another running
 * task if one exists, or stopping foreground with REMOVE otherwise), and explicitly cancels the
 * ongoing progress notification so it can never remain stuck at 100%.
 */
internal fun DownloadService.releaseProgressNotification(finishedUploadId: String) {
    val manager = getSystemService(NotificationManager::class.java)
    val progressNotifId = getOrCreateNotifId(finishedUploadId)

    synchronized(this) {
        if (foregroundVideoId == finishedUploadId) {
            val nextTask = activeTasks.values.firstOrNull { it.videoId != finishedUploadId && it.isRunning }
            if (nextTask != null) {
                foregroundVideoId = nextTask.videoId
                val nextProg = nextTask.currentProgressPercent()
                val showNotif = com.santiago43rus.rupoop.data.SettingsManager(this).showDownloadNotifications
                val nextNotifId = getOrCreateNotifId(nextTask.videoId)
                val nextNotif = createNotification(nextTask.title, nextProg, nextTask.videoId, nextTask.isAudio, false, null, showNotif)
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(nextNotifId, nextNotif, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
                    } else {
                        startForeground(nextNotifId, nextNotif)
                    }
                    isServiceForeground = true
                } catch (e: Exception) {
                    Log.e("DownloadService", "Error transferring foreground notification", e)
                    foregroundVideoId = null
                    isServiceForeground = false
                    stopForegroundSafely(removeNotification = true)
                }
            } else {
                foregroundVideoId = null
                isServiceForeground = false
                stopForegroundSafely(removeNotification = true)
            }
        }
    }

    manager?.cancel(progressNotifId)
}

internal fun DownloadService.showCompleteNotification(title: String, isAudioTrack: Boolean, uploadId: String) {
    // Release and cancel the progress notification FIRST, then post completion on its own ID
    // so Android never keeps FLAG_FOREGROUND_SERVICE / FLAG_ONGOING_EVENT stuck on it or drops it
    // due to per-ID notification rate limiting right after the final progress update.
    releaseProgressNotification(uploadId)

    val manager = getSystemService(NotificationManager::class.java) ?: return
    val completeNotifId = getCompleteNotifId(uploadId)

    val intent = Intent(this, Class.forName("com.santiago43rus.rupoop.MainActivity")).apply {
        action = "OPEN_DOWNLOADS"
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
    val pendingIntent = PendingIntent.getActivity(
        this,
        completeNotifId + 1,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val completeNotif = NotificationCompat.Builder(this, CHANNEL_COMPLETE_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download_done)
        .setContentTitle("Загрузка завершена")
        .setContentText(if (isAudioTrack) "Аудио: $title" else "Видео: $title")
        .setContentIntent(pendingIntent)
        .setOngoing(false)
        .setAutoCancel(true)
        .build()

    manager.notify(completeNotifId, completeNotif)
}

internal fun DownloadService.showErrorNotification(title: String, isAudioTrack: Boolean, uploadId: String, error: String?) {
    releaseProgressNotification(uploadId)

    val manager = getSystemService(NotificationManager::class.java) ?: return
    val errorNotifId = getCompleteNotifId(uploadId)

    val intent = Intent(this, Class.forName("com.santiago43rus.rupoop.MainActivity")).apply {
        action = "OPEN_DOWNLOADS"
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
    val pendingIntent = PendingIntent.getActivity(
        this,
        errorNotifId + 1,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val label = if (isAudioTrack) "аудио" else "видео"
    val errorNotif = NotificationCompat.Builder(this, CHANNEL_COMPLETE_ID)
        .setSmallIcon(android.R.drawable.stat_notify_error)
        .setContentTitle("Ошибка загрузки $label: $title")
        .setContentText(error?.takeIf { it.isNotBlank() } ?: "Не удалось скачать файл")
        .setContentIntent(pendingIntent)
        .setOngoing(false)
        .setAutoCancel(true)
        .build()

    manager.notify(errorNotifId, errorNotif)
}

internal fun DownloadService.stopForegroundSafely(removeNotification: Boolean) {
    try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(if (removeNotification) android.app.Service.STOP_FOREGROUND_REMOVE else android.app.Service.STOP_FOREGROUND_DETACH)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(removeNotification)
        }
    } catch (e: Exception) {
        Log.e("DownloadService", "Error stopping foreground", e)
    }
}
