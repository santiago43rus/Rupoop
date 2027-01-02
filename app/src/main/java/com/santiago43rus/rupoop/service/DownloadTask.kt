package com.santiago43rus.rupoop.service

import android.content.Intent
import android.media.MediaScannerConnection
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import com.santiago43rus.rupoop.data.DownloadStatus
import com.santiago43rus.rupoop.network.SearchHttpClient
import com.santiago43rus.rupoop.util.HlsVariantPicker
import com.santiago43rus.rupoop.util.isNetworkAvailable
import kotlinx.coroutines.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class DownloadTask(
    val service: DownloadService,
    val videoId: String,
    val url: String,
    val title: String,
    val quality: String,
    var isAudio: Boolean,
    val thumbnailUrl: String?,
    val headers: Map<String, String> = emptyMap()
) {
    val orderTimestamp: Long = System.currentTimeMillis()
    var job: Job? = null
    var isPaused = false
    var isPausedByUser = false
    var isSuspended = false
    var isCancelled = false
    var downloadedSegments = 0
    var totalSegments = 0
    private var lastProgressPercent = 0
    var outputFile: File? = null

    val isRunning: Boolean
        get() = job?.isActive == true && !isPaused && !isCancelled && !isSuspended

    fun currentProgressPercent(): Int =
        if (totalSegments > 0) ((downloadedSegments * 100) / totalSegments).coerceIn(0, 100)
        else lastProgressPercent.coerceIn(0, 100)

    fun suspendTask() {
        isSuspended = true
        job?.cancel()
        service.downloadTracker.updateStatus(videoId, DownloadStatus.PENDING)
        service.updateNotification(videoId, title, currentProgressPercent(), isAudio, true, "В очереди...")
    }

    fun startOrResume() {
        isSuspended = false
        isPaused = false
        isPausedByUser = false
        service.downloadTracker.updateStatus(videoId, DownloadStatus.DOWNLOADING)
        service.updateNotification(videoId, title, currentProgressPercent(), isAudio, false)
        start()
    }

    private var myGeneration = 0
    private var lastNotifiedProgress = -1

    private class HlsKeySpec(val method: String, val uri: String, val explicitIv: ByteArray?)
    private data class HlsSegment(val url: String, val key: HlsKeySpec?, val sequenceNumber: Long)
    private data class ParsedMediaPlaylist(val initSegmentUrl: String?, val segments: List<HlsSegment>)
    private data class FetchedText(val finalUrl: HttpUrl, val body: String)

    private sealed class ProbeResult {
        data class DirectMedia(val finalUrl: String) : ProbeResult()
        data class Playlist(val fetched: FetchedText) : ProbeResult()
    }

    private class DownloadException(message: String) : Exception(message)
    private class RetryableHttpException(val code: Int, message: String) : IOException(message)

    companion object {
        private const val TAG = "RupoopDownload"
        private const val MAX_ATTEMPTS = 4
        private val RETRY_DELAYS_MS = longArrayOf(1000L, 2500L, 5000L)
        private val RETRYABLE_HTTP_CODES = setOf(408, 429, 500, 502, 503, 504)
    }

    fun start() {
        isPaused = false
        isCancelled = false
        myGeneration = bumpGeneration(videoId)
        job = service.serviceScope.launch {
            try {
                if (!isNetworkAvailable(service)) {
                    throw DownloadException("Нет подключения к интернету")
                }

                Log.d(TAG, "Start task=$videoId host=${url.toHttpUrlOrNull()?.host} audio=$isAudio quality=$quality headers=${headers.keys}")

                val finalFile = DownloadService.buildDownloadFile(isAudio, title, videoId)
                val tempFile = if (isAudio) {
                    DownloadService.buildTempAudioFile(service.applicationContext.cacheDir, title, videoId)
                } else {
                    finalFile
                }
                outputFile = tempFile

                val targetUrl = if (isAudio && !HlsVariantPicker.isDirectMediaFileUrl(url)) {
                    HlsVariantPicker.audioOnlyUrl(url, headers) ?: url
                } else {
                    url
                }

                val httpClient = service.clientFor(targetUrl)

                val downloadCompleted: Boolean = if (HlsVariantPicker.isDirectMediaFileUrl(targetUrl)) {
                    downloadDirectFile(httpClient, targetUrl, tempFile)
                } else {
                    val probe = retryIo("probe") { probeUrl(httpClient, targetUrl) }
                    when (probe) {
                        is ProbeResult.DirectMedia -> {
                            downloadDirectFile(httpClient, probe.finalUrl, tempFile)
                        }
                        is ProbeResult.Playlist -> {
                            downloadHlsPlaylist(httpClient, probe.fetched, tempFile)
                        }
                    }
                }

                if (!downloadCompleted) {
                    return@launch
                }

                if (isAudio) {
                    try {
                        extractAudioTrack(tempFile, finalFile)
                        Log.d(TAG, "audio extracted: ${finalFile.length()} bytes")
                    } catch (e: Exception) {
                        finalFile.delete()
                        throw e
                    } finally {
                        tempFile.delete()
                    }
                }

                // Media3 Transformer runs on its own thread and can finish right as Cancel fires.
                if (!isActive || isPaused || isCancelled) {
                    finalFile.delete()
                    return@launch
                }

                myGeneration = bumpGeneration(videoId)
                outputFile = finalFile
                MediaScannerConnection.scanFile(
                    service,
                    arrayOf(outputFile!!.absolutePath),
                    arrayOf(if (isAudio) "audio/mp4" else "video/mp4")
                ) { path, uri ->
                    Log.d("DownloadService", "Scanned $path: uri=$uri")
                }
                service.downloadTracker.updateStatus(videoId, DownloadStatus.COMPLETED, filePath = outputFile!!.absolutePath)
                service.sendBroadcast(Intent(DownloadService.ACTION_DOWNLOAD_COMPLETE).putExtra("title", title))
                service.showCompleteNotification(title, isAudio, videoId)
                Log.d(TAG, "Completed task=$videoId size=${finalFile.length()} bytes")
            } catch (e: Exception) {
                if (isCancelled) {
                    service.downloadTracker.updateStatus(videoId, DownloadStatus.CANCELLED)
                    service.sendBroadcast(Intent(DownloadService.ACTION_DOWNLOAD_CANCELLED).putExtra("video_id", videoId))
                    service.releaseProgressNotification(videoId)
                    Log.d(TAG, "Task cancelled: $videoId")
                    return@launch
                } else if (isPaused) {
                    service.downloadTracker.updateStatus(videoId, DownloadStatus.PAUSED)
                    val prog = currentProgressPercent()
                    service.updateNotification(videoId, title, prog, isAudio, true, "Приостановлено")
                    service.sendBroadcast(Intent(DownloadService.ACTION_DOWNLOAD_PAUSED).putExtra("video_id", videoId))
                    Log.d(TAG, "Task paused: $videoId progress=$prog")
                    return@launch
                } else if (e is CancellationException) {
                    if (isSuspended) {
                        Log.d(TAG, "Task suspended to queue: $videoId")
                        return@launch
                    }
                    service.downloadTracker.updateStatus(videoId, DownloadStatus.CANCELLED)
                    service.sendBroadcast(Intent(DownloadService.ACTION_DOWNLOAD_CANCELLED).putExtra("video_id", videoId))
                    service.releaseProgressNotification(videoId)
                    Log.d(TAG, "Task cancelled (CancellationException): $videoId")
                    return@launch
                }
                bumpGeneration(videoId)
                val msg = formatErrorMessage(e)
                Log.e(TAG, "Download error in task $videoId: $msg", e)
                service.downloadTracker.updateStatus(videoId, DownloadStatus.ERROR, msg)
                service.sendBroadcast(Intent(DownloadService.ACTION_DOWNLOAD_ERROR).putExtra("title", title).putExtra("error", msg))
                service.showErrorNotification(title, isAudio, videoId, msg)
            } finally {
                if (isSuspended) {
                    service.checkAndStopService()
                } else if (isPaused || isPausedByUser) {
                    service.checkAndStopService()
                    service.processQueue()
                } else {
                    service.activeTasks.remove(videoId)
                    service.checkAndStopService()
                    service.processQueue()
                }
            }
        }
    }

    private fun formatErrorMessage(e: Exception): String = when (e) {
        is DownloadException -> e.message?.takeIf { it.isNotBlank() } ?: "Неизвестная ошибка"
        is SocketTimeoutException -> "Таймаут соединения"
        is UnknownHostException -> "Нет доступа к серверу"
        is ConnectException -> "Не удалось подключиться к серверу"
        is InterruptedIOException -> "Прервано соединение (таймаут)"
        else -> e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
    }

    private suspend fun <T> retryIo(label: String, block: suspend () -> T): T {
        var lastError: IOException? = null
        for (attempt in 1..MAX_ATTEMPTS) {
            if (!currentCoroutineContext().isActive || isPaused || isCancelled) {
                throw CancellationException("Download paused or cancelled")
            }
            try {
                return block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: DownloadException) {
                throw e
            } catch (e: IOException) {
                lastError = e
                if (attempt == MAX_ATTEMPTS) break
                if (!isNetworkAvailable(service)) {
                    throw DownloadException("Нет подключения к интернету")
                }
                val delayMs = RETRY_DELAYS_MS.getOrElse(attempt - 1) { RETRY_DELAYS_MS.last() }
                Log.w(TAG, "Retry $label attempt=$attempt/$MAX_ATTEMPTS task=$videoId err=${e.message}; waiting ${delayMs}ms")
                delay(delayMs)
            }
        }
        throw lastError ?: DownloadException("Ошибка сети")
    }

    private fun Request.Builder.applyHeaders(): Request.Builder {
        var hasUa = false
        headers.forEach { (k, v) ->
            if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
            header(k, v)
        }
        if (!hasUa) {
            header("User-Agent", SearchHttpClient.DESKTOP_USER_AGENT)
        }
        return this
    }

    private suspend fun probeUrl(httpClient: OkHttpClient, targetUrl: String): ProbeResult {
        val request = Request.Builder().url(targetUrl).applyHeaders().build()
        val call = httpClient.newCall(request)
        return coroutineScope {
            val handler = coroutineContext[Job]?.invokeOnCompletion { call.cancel() }
            try {
                withContext(Dispatchers.IO) {
                    call.execute().use { response ->
                        if (response.code in RETRYABLE_HTTP_CODES) {
                            throw RetryableHttpException(response.code, "Ошибка сервера: HTTP ${response.code}")
                        }
                        if (!response.isSuccessful) {
                            throw DownloadException("Ошибка сервера: HTTP ${response.code}")
                        }
                        val contentType = response.header("Content-Type")?.lowercase().orEmpty()
                        val finalUrl = response.request.url
                        val looksBinary = (contentType.startsWith("video/") ||
                            contentType.startsWith("audio/") ||
                            contentType.startsWith("application/octet-stream")) &&
                            !contentType.contains("mpegurl")

                        Log.d(TAG, "Probe task=$videoId code=${response.code} ct=$contentType host=${finalUrl.host}")

                        if (looksBinary || HlsVariantPicker.isDirectMediaFileUrl(finalUrl.toString())) {
                            ProbeResult.DirectMedia(finalUrl.toString())
                        } else {
                            val body = response.body.string()
                            if (body.isEmpty()) {
                                throw DownloadException("Пустой ответ сервера")
                            }
                            if (!body.contains("#EXTM3U") && !body.contains("#EXT-X-")) {
                                throw DownloadException("Ответ сервера не является видео или плейлистом")
                            }
                            ProbeResult.Playlist(FetchedText(finalUrl, body))
                        }
                    }
                }
            } finally {
                handler?.dispose()
            }
        }
    }

    private suspend fun downloadDirectFile(
        httpClient: OkHttpClient,
        targetUrl: String,
        output: File
    ): Boolean {
        var consecutiveFailures = 0
        while (currentCoroutineContext().isActive && !isPaused && !isCancelled) {
            val existingBytes = if (output.exists()) output.length() else 0L
            val bytesBeforeAttempt = existingBytes
            try {
                val done = downloadDirectFileOnce(httpClient, targetUrl, output, existingBytes)
                return done
            } catch (e: CancellationException) {
                throw e
            } catch (e: DownloadException) {
                throw e
            } catch (e: IOException) {
                val progressed = output.exists() && output.length() > bytesBeforeAttempt
                consecutiveFailures = if (progressed) 1 else consecutiveFailures + 1
                if (consecutiveFailures >= MAX_ATTEMPTS) throw e
                if (!isNetworkAvailable(service)) {
                    throw DownloadException("Нет подключения к интернету")
                }
                val delayMs = RETRY_DELAYS_MS.getOrElse(consecutiveFailures - 1) { RETRY_DELAYS_MS.last() }
                Log.w(TAG, "Direct download retry $consecutiveFailures/$MAX_ATTEMPTS task=$videoId offset=${output.length()} err=${e.message}; waiting ${delayMs}ms")
                delay(delayMs)
            }
        }
        return false
    }

    private suspend fun downloadDirectFileOnce(
        httpClient: OkHttpClient,
        targetUrl: String,
        output: File,
        existingBytes: Long
    ): Boolean {
        val reqBuilder = Request.Builder().url(targetUrl).applyHeaders()
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }
        val call = httpClient.newCall(reqBuilder.build())
        return coroutineScope {
            val handler = coroutineContext[Job]?.invokeOnCompletion { call.cancel() }
            try {
                withContext(Dispatchers.IO) {
                    call.execute().use { response ->
                        if (response.code == 416 && existingBytes > 0L) {
                            lastProgressPercent = 100
                            return@withContext true
                        }
                        if (response.code in RETRYABLE_HTTP_CODES) {
                            throw RetryableHttpException(response.code, "Ошибка сервера: HTTP ${response.code}")
                        }
                        if (!response.isSuccessful) {
                            throw DownloadException("Ошибка сервера: HTTP ${response.code}")
                        }
                        val isResumed = response.code == 206 && existingBytes > 0L
                        val body = response.body
                        val contentLength = body.contentLength()
                        val totalBytes = when {
                            contentLength > 0 && isResumed -> existingBytes + contentLength
                            contentLength > 0 -> contentLength
                            else -> -1L
                        }
                        var writtenBytes = if (isResumed) existingBytes else 0L
                        var lastReportedBytes = writtenBytes
                        var lastPercent = if (totalBytes > 0) ((writtenBytes * 100L) / totalBytes).toInt() else 0

                        FileOutputStream(output, isResumed).use { fos ->
                            val buffer = ByteArray(16 * 1024)
                            body.byteStream().use { input ->
                                var read: Int
                                while (input.read(buffer).also { read = it } != -1) {
                                    if (!isActive || isPaused || isCancelled) {
                                        call.cancel()
                                        return@withContext false
                                    }
                                    fos.write(buffer, 0, read)
                                    writtenBytes += read
                                    if (totalBytes > 0) {
                                        val progress = ((writtenBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                        if (progress != lastPercent) {
                                            lastPercent = progress
                                            lastProgressPercent = progress
                                            if (progress < 100 && progress != lastNotifiedProgress) {
                                                lastNotifiedProgress = progress
                                                service.updateNotification(videoId, title, progress, isAudio, false, generation = myGeneration)
                                            }
                                            service.downloadTracker.updateProgress(videoId, progress, 0, 0)
                                        }
                                    } else if (writtenBytes - lastReportedBytes >= 256 * 1024) {
                                        lastReportedBytes = writtenBytes
                                        service.downloadTracker.updateProgress(videoId, lastProgressPercent, 0, 0)
                                    }
                                }
                            }
                        }

                        if (!isActive || isPaused || isCancelled) return@withContext false
                        if (writtenBytes == 0L) {
                            throw DownloadException("Скачан пустой файл")
                        }
                        lastProgressPercent = 100
                        true
                    }
                }
            } finally {
                handler?.dispose()
            }
        }
    }

    private suspend fun downloadHlsPlaylist(
        httpClient: OkHttpClient,
        initial: FetchedText,
        tempFile: File
    ): Boolean {
        val mediaPlaylist = if (initial.body.contains("#EXT-X-STREAM-INF")) {
            val variantUrl = pickVariantPlaylistUrl(initial, quality)
            retryIo("variantPlaylist") { fetchPlaylistText(httpClient, variantUrl) }
        } else {
            initial
        }

        val parsed = parseMediaPlaylist(mediaPlaylist.finalUrl, mediaPlaylist.body)
        if (parsed.segments.isEmpty()) {
            throw DownloadException("Плейлист не содержит сегментов")
        }

        totalSegments = parsed.segments.size
        Log.d(TAG, "audio=$isAudio requested=${if (isAudio) "LOWEST" else quality} playlistHost=${mediaPlaylist.finalUrl.host} segments=$totalSegments init=${parsed.initSegmentUrl != null}")

        val tracked = service.downloadTracker.downloads.value.find { it.videoId == videoId }
        val startSegment = if (tracked != null && tempFile.exists() && tempFile.length() > 0L) {
            if (tracked.downloadedSegments > 0) {
                tracked.downloadedSegments.coerceAtMost(totalSegments)
            } else if (tracked.progress > 0) {
                ((tracked.progress * totalSegments) / 100).coerceIn(0, totalSegments)
            } else {
                0
            }
        } else {
            0
        }
        downloadedSegments = startSegment

        val keyCache = HashMap<String, ByteArray>()

        FileOutputStream(tempFile, downloadedSegments > 0).use { fos ->
            if (downloadedSegments == 0 && parsed.initSegmentUrl != null) {
                val initBytes = retryIo("initSegment") { fetchBytes(httpClient, parsed.initSegmentUrl) }
                if (!currentCoroutineContext().isActive || isPaused || isCancelled) return false
                fos.write(initBytes)
            }

            for (i in downloadedSegments until totalSegments) {
                if (!currentCoroutineContext().isActive || isPaused || isCancelled) return false

                if (i % 10 == 0 && !isNetworkAvailable(service)) {
                    throw DownloadException("Соединение потеряно")
                }

                val seg = parsed.segments[i]
                val rawBytes = retryIo("segment[$i/$totalSegments]") { fetchBytes(httpClient, seg.url) }
                if (!currentCoroutineContext().isActive || isPaused || isCancelled) return false

                val finalBytes = if (seg.key != null && seg.key.method.equals("AES-128", ignoreCase = true)) {
                    val keyBytes = keyCache[seg.key.uri] ?: retryIo("key") {
                        fetchBytes(httpClient, seg.key.uri)
                    }.also { keyCache[seg.key.uri] = it }
                    decryptAes128(rawBytes, keyBytes, seg.key.explicitIv, seg.sequenceNumber)
                } else {
                    rawBytes
                }

                fos.write(finalBytes)

                downloadedSegments++
                val progress = ((downloadedSegments * 100) / totalSegments).coerceIn(0, 100)
                lastProgressPercent = progress
                if (currentCoroutineContext().isActive && !isPaused && !isCancelled) {
                    if (progress < 100 && progress != lastNotifiedProgress) {
                        lastNotifiedProgress = progress
                        service.updateNotification(videoId, title, progress, isAudio, false, generation = myGeneration)
                    }
                    service.downloadTracker.updateProgress(videoId, progress, downloadedSegments, totalSegments)
                }
            }
        }

        return downloadedSegments == totalSegments && currentCoroutineContext().isActive && !isPaused && !isCancelled
    }

    private fun pickVariantPlaylistUrl(master: FetchedText, requestedQuality: String): String {
        val targetHeight = requestedQuality.toIntOrNull()
        val lines = master.body.lines().map { it.trim() }
        val variants = mutableListOf<Pair<Int, String>>()

        for (i in lines.indices) {
            if (!lines[i].startsWith("#EXT-X-STREAM-INF")) continue
            val info = lines[i]
            val h = "RESOLUTION=(\\d+)x(\\d+)".toRegex().find(info)?.groupValues?.get(2)?.toIntOrNull() ?: 0
            val uriLine = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: continue
            val resolved = HlsVariantPicker.resolveRelativeUrl(master.finalUrl, uriLine)
            variants.add(h to resolved)
        }

        if (variants.isEmpty()) throw DownloadException("Не найден вариант видео")
        if (targetHeight != null) {
            variants.firstOrNull { it.first == targetHeight }?.let { return it.second }
            variants.filter { it.first in 1..targetHeight }.maxByOrNull { it.first }?.let { return it.second }
            variants.filter { it.first > 0 }.minByOrNull { it.first }?.let { return it.second }
        }
        return variants.maxByOrNull { it.first }!!.second
    }

    private fun parseMediaPlaylist(baseUrl: HttpUrl, body: String): ParsedMediaPlaylist {
        val lines = body.lines().map { it.trim() }
        var mediaSequence = 0L
        var initSegmentUrl: String? = null
        var currentKey: HlsKeySpec? = null
        val segments = mutableListOf<HlsSegment>()
        var seqOffset = 0L

        for (line in lines) {
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    mediaSequence = line.substringAfter(":").trim().toLongOrNull() ?: 0L
                }
                line.startsWith("#EXT-X-MAP:") -> {
                    if (initSegmentUrl == null) {
                        val uri = Regex("""URI="([^"]+)"""").find(line)?.groupValues?.get(1)
                        if (!uri.isNullOrBlank()) {
                            initSegmentUrl = HlsVariantPicker.resolveRelativeUrl(baseUrl, uri)
                        }
                    }
                }
                line.startsWith("#EXT-X-KEY:") -> {
                    val method = Regex("""METHOD=([^,\s]+)""").find(line)?.groupValues?.get(1)?.trim().orEmpty()
                    when {
                        method.equals("NONE", ignoreCase = true) -> currentKey = null
                        method.equals("AES-128", ignoreCase = true) -> {
                            val uri = Regex("""URI="([^"]+)"""").find(line)?.groupValues?.get(1)
                            if (uri.isNullOrBlank()) throw DownloadException("Некорректный ключ шифрования HLS")
                            val ivHex = Regex("""IV=0[xX]([0-9a-fA-F]+)""").find(line)?.groupValues?.get(1)
                            val ivBytes = ivHex?.let { parseHexIv(it) }
                            currentKey = HlsKeySpec(
                                method = method,
                                uri = HlsVariantPicker.resolveRelativeUrl(baseUrl, uri),
                                explicitIv = ivBytes
                            )
                        }
                        method.isNotEmpty() -> {
                            throw DownloadException("Поток защищён DRM ($method) и не может быть скачан")
                        }
                    }
                }
                line.startsWith("#") -> continue
                else -> {
                    val segUrl = HlsVariantPicker.resolveRelativeUrl(baseUrl, line)
                    segments.add(HlsSegment(segUrl, currentKey, mediaSequence + seqOffset))
                    seqOffset++
                }
            }
        }
        return ParsedMediaPlaylist(initSegmentUrl, segments)
    }

    private fun parseHexIv(hex: String): ByteArray {
        val padded = hex.padStart(32, '0').takeLast(32)
        return ByteArray(16) { idx ->
            padded.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
    }

    private fun decryptAes128(data: ByteArray, key: ByteArray, explicitIv: ByteArray?, sequence: Long): ByteArray {
        val iv = explicitIv ?: ByteArray(16).also { buf ->
            var seq = sequence
            for (i in 15 downTo 8) {
                buf[i] = (seq and 0xFFL).toByte()
                seq = seq ushr 8
            }
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(data)
    }

    private suspend fun fetchPlaylistText(httpClient: OkHttpClient, targetUrl: String): FetchedText {
        val request = Request.Builder().url(targetUrl).applyHeaders().build()
        val call = httpClient.newCall(request)
        return coroutineScope {
            val handler = coroutineContext[Job]?.invokeOnCompletion { call.cancel() }
            try {
                withContext(Dispatchers.IO) {
                    call.execute().use { response ->
                        if (response.code in RETRYABLE_HTTP_CODES) {
                            throw RetryableHttpException(response.code, "Ошибка загрузки плейлиста: HTTP ${response.code}")
                        }
                        if (!response.isSuccessful) {
                            throw DownloadException("Ошибка загрузки плейлиста: HTTP ${response.code}")
                        }
                        val body = response.body.string()
                        if (body.isEmpty()) throw DownloadException("Пустой плейлист")
                        FetchedText(response.request.url, body)
                    }
                }
            } finally {
                handler?.dispose()
            }
        }
    }

    private suspend fun fetchBytes(httpClient: OkHttpClient, targetUrl: String): ByteArray {
        val request = Request.Builder().url(targetUrl).applyHeaders().build()
        val call = httpClient.newCall(request)
        return coroutineScope {
            val handler = coroutineContext[Job]?.invokeOnCompletion { call.cancel() }
            try {
                withContext(Dispatchers.IO) {
                    call.execute().use { response ->
                        if (response.code in RETRYABLE_HTTP_CODES) {
                            throw RetryableHttpException(response.code, "Ошибка загрузки сегмента: HTTP ${response.code}")
                        }
                        if (!response.isSuccessful) {
                            throw DownloadException("Ошибка загрузки сегмента: HTTP ${response.code}")
                        }
                        response.body.bytes()
                    }
                }
            } finally {
                handler?.dispose()
            }
        }
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private suspend fun extractAudioTrack(inputFile: File, outputFile: File) {
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { continuation ->
                try {
                    val mediaItem = MediaItem.fromUri(inputFile.toURI().toString())
                    val editedMediaItem = EditedMediaItem.Builder(mediaItem)
                        .setRemoveVideo(true)
                        .build()

                    val transformer = Transformer.Builder(service.applicationContext)
                        .setAudioMimeType(MimeTypes.AUDIO_AAC)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                Log.d("DownloadService", "Audio extraction completed successfully via Media3")
                                if (continuation.isActive) continuation.resume(Unit)
                            }

                            override fun onError(
                                composition: Composition,
                                exportResult: ExportResult,
                                exportException: ExportException
                            ) {
                                Log.e(TAG, "Audio extraction failed", exportException)
                                if (continuation.isActive) continuation.resumeWithException(exportException)
                            }
                        })
                        .build()

                    transformer.start(editedMediaItem, outputFile.absolutePath)

                    continuation.invokeOnCancellation {
                        transformer.cancel()
                        if (outputFile.exists()) {
                            outputFile.delete()
                        }
                    }
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
        }
    }
}
