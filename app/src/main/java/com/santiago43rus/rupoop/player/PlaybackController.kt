package com.santiago43rus.rupoop.player

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.santiago43rus.rupoop.auth.GistSyncManager
import com.santiago43rus.rupoop.data.Author
import com.santiago43rus.rupoop.data.SearchResult
import com.santiago43rus.rupoop.data.SettingsManager
import com.santiago43rus.rupoop.data.UserRegistry
import com.santiago43rus.rupoop.data.UserRegistryManager
import com.santiago43rus.rupoop.data.WatchHistoryItem
import com.santiago43rus.rupoop.data.RelatedVideoRecommendationStrategy
import com.santiago43rus.rupoop.network.PlatformSearchEngineResolver
import com.santiago43rus.rupoop.parser.UniversalVideoParser
import com.santiago43rus.rupoop.util.HlsVariantPicker
import com.santiago43rus.rupoop.util.PlayerState
import com.santiago43rus.rupoop.util.extractId
import com.santiago43rus.rupoop.util.isNetworkAvailable
import com.santiago43rus.rupoop.network.RetrofitClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackController(
    internal val context: Context,
    internal val scope: CoroutineScope,
    internal val registryManager: UserRegistryManager,
    internal val settingsManager: SettingsManager,
    private val relatedVideoRecommender: RelatedVideoRecommendationStrategy,
    internal val pushToGitHub: () -> Unit,
    internal val flushToGitHub: () -> Unit = {},
    private val filterHiddenAndDisliked: (List<SearchResult>) -> List<SearchResult>,
    private val removeVideoFromUiLists: (SearchResult) -> Unit,
    private val snackbarMessage: MutableSharedFlow<String>,
    internal val onRegistryUpdate: (UserRegistry) -> Unit
) {

    // ── Playback queue ──
    var currentVideoList by mutableStateOf<List<SearchResult>>(emptyList())
    var currentVideoIndex by mutableIntStateOf(-1)
    var isPlaylistMode by mutableStateOf(false)

    // ── Player state ──
    var playerState by mutableStateOf(PlayerState.CLOSED)
    var playerTransitionProgress by mutableStateOf(1f)
    var currentVideo by mutableStateOf<SearchResult?>(null)
    var isFullscreenVideo by mutableStateOf(false)
    var isFullscreenTriggeredManually by mutableStateOf(false)
    var isPortraitLocked by mutableStateOf(false)
    var isPlaying by mutableStateOf(false)
    var isBuffering by mutableStateOf(false)
    var isBackgroundPlaybackEnabled by mutableStateOf(settingsManager.backgroundPlaybackEnabled)
    var isAudioOnlyMode by mutableStateOf(settingsManager.audioOnlyMode)
    var isFastForwarding by mutableStateOf(false)
    var isZoomed by mutableStateOf(false)

    var relatedVideos by mutableStateOf<List<SearchResult>>(emptyList())
    var isLoadingRelated by mutableStateOf(false)
    var currentEpisodes by mutableStateOf<List<com.santiago43rus.rupoop.parser.Episode>>(emptyList())
    var currentEpisodeIndex by mutableStateOf(0)
    var availableAudioTracks by mutableStateOf<List<com.santiago43rus.rupoop.parser.AudioTrackSource>>(emptyList())
    var selectedAudioTrackId by mutableStateOf<String?>(null)
    var pendingAgeGateVideo by mutableStateOf<SearchResult?>(null)
    private var currentVideoHeaders: Map<String, String> = emptyMap()

    fun applyPreferredAudioLanguage(langSetting: String = settingsManager.preferredAudioLanguage) {
        val resolvedLang = when (langSetting) {
            "system" -> java.util.Locale.getDefault().language
            "" -> null
            else -> langSetting
        }
        val params = exoPlayer.trackSelectionParameters.buildUpon()
        if (resolvedLang != null) {
            params.setPreferredAudioLanguages(resolvedLang, "ru", "rus")
        } else {
            params.setPreferredAudioLanguage(null)
        }
        exoPlayer.trackSelectionParameters = params.build()
    }

    fun confirmAgeGateAndPlay() {
        val video = pendingAgeGateVideo ?: return
        pendingAgeGateVideo = null
        settingsManager.ageVerified18Plus = true
        playVideo(video, currentVideoList.takeIf { it.isNotEmpty() }, isPlaylistMode, isAudioOnlyMode)
    }

    fun dismissAgeGate() {
        pendingAgeGateVideo = null
        if (playerState != PlayerState.CLOSED && currentVideo == null) {
            playerState = PlayerState.CLOSED
        }
    }

    // ── Старт звука и таймера только после первого кадра ──
    // На слабом ТВ декодер и видеоповерхность поднимаются дольше, чем аудио,
    // поэтому без этого звук и таймер идут раньше картинки.
    private var waitingFirstFrame = false
    private var firstFrameTimeoutJob: Job? = null
    private val firstFrameTimeoutMs = 2000L

    // Вызывать перед prepare() при старте нового видео
    internal fun armFirstFrameGate() {
        waitingFirstFrame = true
        firstFrameTimeoutJob?.cancel()
        exoPlayer.playWhenReady = false
        Log.d("RupoopPlayer", "first-frame gate armed")
    }

    // Запасной вариант: если кадра нет (поверхность не готова), запускаем по таймауту
    private fun startFirstFrameTimeout() {
        firstFrameTimeoutJob?.cancel()
        firstFrameTimeoutJob = scope.launch {
            delay(firstFrameTimeoutMs)
            if (waitingFirstFrame) Log.w("RupoopPlayer", "first frame timeout, starting playback")
            releaseFirstFrameGate()
        }
    }

    internal fun releaseFirstFrameGate() {
        if (!waitingFirstFrame) return
        waitingFirstFrame = false
        firstFrameTimeoutJob?.cancel()
        exoPlayer.playWhenReady = true
        Log.d("RupoopPlayer", "playback released")
    }

    // ── ExoPlayer ──
    val exoPlayer: ExoPlayer = run {
        val httpDataSourceFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(15000)

        val mediaSourceFactory = DefaultMediaSourceFactory(context)
            .setDataSourceFactory(DefaultDataSource.Factory(context, httpDataSourceFactory))

        ExoPlayer.Builder(context)
            .setMediaSourceFactory(mediaSourceFactory)
            .build()
    }.also { player ->
        // Не стартовать сам после prepare: запуск делает releaseFirstFrameGate()
        player.playWhenReady = false
        val prefLang = settingsManager.preferredAudioLanguage.let {
            if (it == "system") java.util.Locale.getDefault().language else it
        }
        val paramsBuilder = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_VIDEO, isAudioOnlyMode)
        if (prefLang.isNotBlank()) {
            paramsBuilder.setPreferredAudioLanguages(prefLang, "ru", "rus")
        }
        player.trackSelectionParameters = paramsBuilder.build()
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onRenderedFirstFrame(eventTime: AnalyticsListener.EventTime, output: Any, renderTimeMs: Long) {
                Log.d("RupoopPlayer", "first frame rendered")
                releaseFirstFrameGate()
            }
        })
        player.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                // Пауза, в том числе при уходе приложения в фон, отправляется сразу.
                // Временная пауза на время ожидания первого кадра не отправляется.
                if (!playWhenReady && !waitingFirstFrame) flushToGitHub()
            }
            override fun onIsPlayingChanged(playing: Boolean) {
                this@PlaybackController.isPlaying = playing
                com.santiago43rus.rupoop.service.DownloadService.onPlaybackStateChanged(context, playing)
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                Log.e("Rupoop", "ExoPlayer error", error)
                scope.launch {
                    snackbarMessage.emit("Ошибка воспроизведения: видео недоступно или отсутствует подключение")
                }
                closePlayerOnError()
            }
            override fun onPlaybackStateChanged(state: Int) {
                this@PlaybackController.isBuffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY && waitingFirstFrame) {
                    // Аудио без видео: кадров не будет, стартуем сразу. Иначе ждём первый кадр.
                    if (player.videoFormat == null) releaseFirstFrameGate() else startFirstFrameTimeout()
                }
                if (state == Player.STATE_READY && currentVideo != null) {
                    val id = extractId(currentVideo!!.videoUrl) ?: currentVideo!!.videoUrl
                    registryManager.updateWatchProgress(id, player.contentPosition, player.duration)
                    onRegistryUpdate(registryManager.registry)
                }
                if (state == Player.STATE_ENDED && currentVideo != null) {
                    val id = extractId(currentVideo!!.videoUrl) ?: currentVideo!!.videoUrl
                    registryManager.updateWatchProgress(id, player.duration, player.duration)
                    onRegistryUpdate(registryManager.registry)
                    flushToGitHub()
                }
            }
        })
    }

    internal var videoLoadingJob: Job? = null
    internal var progressSavingJob: Job? = null



    internal fun closePlayerOnError() {
        videoLoadingJob?.cancel()
        firstFrameTimeoutJob?.cancel()
        waitingFirstFrame = false
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        isPlaying = false
        isBuffering = false
        com.santiago43rus.rupoop.service.DownloadService.onPlaybackStateChanged(context, false)
        playerState = PlayerState.CLOSED
        syncPlaybackService()
    }

    // ── Play video ──
    fun playVideo(video: SearchResult, list: List<SearchResult>? = null, isPlaylist: Boolean = false, audioOnly: Boolean = isAudioOnlyMode) {
        setAudioOnlyMode(audioOnly)
        val isLocal = video.videoUrl.isNotEmpty() && !video.videoUrl.startsWith("http")
        if (isLocal) {
            val file = java.io.File(video.videoUrl)
            if (!file.exists()) {
                scope.launch {
                    snackbarMessage.emit("Видео не найдено")
                }
                closePlayerOnError()
                return
            }
            playLocalFile(video.videoUrl, video.title, list, isPlaylist)
            return
        }

        videoLoadingJob?.cancel()

        if (isPlaylist && list != null) {
            isPlaylistMode = true
            currentVideoList = list
            currentVideoIndex = list.indexOfFirst { it.videoUrl == video.videoUrl }.takeIf { it >= 0 } ?: 0
        } else {
            if (!isPlaylistMode) {
                if (list == relatedVideos || list == currentVideoList) {
                    val existingIndex = currentVideoList.indexOfFirst { it.videoUrl == video.videoUrl }
                    if (existingIndex != -1 && list == currentVideoList) {
                        currentVideoIndex = existingIndex
                    } else {
                        val newHistory = if (currentVideoIndex >= 0) {
                            currentVideoList.take(currentVideoIndex + 1).toMutableList()
                        } else mutableListOf()
                        newHistory.add(video)
                        currentVideoList = newHistory
                        currentVideoIndex = newHistory.size - 1
                    }
                } else {
                    isPlaylistMode = false
                    currentVideoList = listOf(video)
                    currentVideoIndex = 0
                }
            } else {
                isPlaylistMode = false
                currentVideoList = listOf(video)
                currentVideoIndex = 0
            }
        }

        currentVideo = video
        currentEpisodes = emptyList()
        currentEpisodeIndex = 0
        currentVideoHeaders = emptyMap()

        val rawUrl = video.videoUrl
        val isExternalUrl = UniversalVideoParser.isHttpUrl(rawUrl) && !UniversalVideoParser.isRutubeUrl(rawUrl)
        val id = extractId(rawUrl) ?: rawUrl

        val historyItem = registryManager.registry.watchHistory.find { it.videoId == id }

        registryManager.addWatchHistory(WatchHistoryItem(
            videoId = id,
            timestamp = System.currentTimeMillis(),
            progress = historyItem?.progress ?: 0,
            totalDuration = video.duration?.toLong()?.times(1000) ?: historyItem?.totalDuration ?: 0,
            title = video.title,
            thumbnailUrl = video.thumbnailUrl,
            authorName = video.author?.name,
            authorAvatarUrl = video.author?.avatarUrl,
            authorId = video.author?.id,
            videoUrl = video.videoUrl
        ))
        onRegistryUpdate(registryManager.registry)
        pushToGitHub()

        videoLoadingJob = scope.launch {
            try {
                if (isExternalUrl) {
                    Log.d("RupoopPlayer", "UniversalVideoParser parsing: $rawUrl")
                    val ageConfirmed = settingsManager.ageVerified18Plus
                    val parsed = withContext(Dispatchers.IO) {
                        UniversalVideoParser.parse(rawUrl, ageConfirmed = ageConfirmed)
                    }
                    Log.d("RupoopPlayer", "UniversalVideoParser result: streamUrl=${parsed?.streamUrl}, ageRestricted=${parsed?.isAgeRestricted}, headers=${parsed?.headers}")
                    if (parsed != null && parsed.isAgeRestricted && !ageConfirmed && parsed.streamUrl.isBlank()) {
                        pendingAgeGateVideo = video
                        return@launch
                    }
                    if (parsed != null && parsed.streamUrl.isNotBlank()) {
                        currentEpisodes = parsed.episodes
                        currentEpisodeIndex = 0
                        currentVideoHeaders = parsed.headers
                        val initialTracks = parsed.episodes.firstOrNull()?.audioTracks?.takeIf { it.isNotEmpty() } ?: parsed.audioTracks
                        availableAudioTracks = initialTracks
                        selectedAudioTrackId = initialTracks.firstOrNull()?.id
                        val updatedVideo = video.copy(
                            title = if (video.title == "Загрузка..." || video.title.isBlank()) parsed.title else video.title,
                            thumbnailUrl = video.thumbnailUrl ?: parsed.thumbnailUrl,
                            author = video.author ?: parsed.authorName?.let { Author(name = it, avatarUrl = parsed.authorAvatarUrl) },
                            duration = parsed.durationSeconds?.toInt() ?: video.duration,
                            hits = parsed.viewsCount ?: video.hits
                        )
                        currentVideo = updatedVideo

                        registryManager.addWatchHistory(WatchHistoryItem(
                            videoId = id,
                            timestamp = System.currentTimeMillis(),
                            progress = historyItem?.progress ?: 0,
                            totalDuration = parsed.durationSeconds?.times(1000) ?: historyItem?.totalDuration ?: 0,
                            title = updatedVideo.title,
                            thumbnailUrl = updatedVideo.thumbnailUrl,
                            authorName = updatedVideo.author?.name,
                            authorAvatarUrl = updatedVideo.author?.avatarUrl,
                            authorId = updatedVideo.author?.id,
                            videoUrl = rawUrl
                        ))
                        onRegistryUpdate(registryManager.registry)

                        exoPlayer.stop()
                        exoPlayer.clearMediaItems()

                        val mediaMetadata = androidx.media3.common.MediaMetadata.Builder()
                            .setTitle(updatedVideo.title)
                            .setArtist(updatedVideo.author?.name)
                            .setArtworkUri(updatedVideo.thumbnailUrl?.let { android.net.Uri.parse(it) })
                            .build()

                        val mediaItem = MediaItem.Builder()
                            .setUri(parsed.streamUrl)
                            .setMediaId(id)
                            .setMediaMetadata(mediaMetadata)
                            .build()

                        val dataSourceFactory = DefaultHttpDataSource.Factory()
                            .setUserAgent(parsed.headers["User-Agent"] ?: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                            .setAllowCrossProtocolRedirects(true)
                            .setConnectTimeoutMs(15000)
                            .setReadTimeoutMs(15000)

                        if (parsed.headers.isNotEmpty()) {
                            dataSourceFactory.setDefaultRequestProperties(parsed.headers)
                        }

                        val mediaSource = DefaultMediaSourceFactory(context)
                            .setDataSourceFactory(dataSourceFactory)
                            .createMediaSource(mediaItem)

                        exoPlayer.setMediaSource(mediaSource)
                        armFirstFrameGate()
                        exoPlayer.prepare()

                        syncPlaybackService()

                        val historyProg = historyItem?.progress ?: 0
                        val historyTotal = historyItem?.totalDuration ?: 0
                        if (historyTotal > 0 && (historyProg.toFloat() / historyTotal) >= 0.95f) {
                            exoPlayer.seekTo(0)
                        } else if (historyProg > 0) {
                            exoPlayer.seekTo(historyProg)
                        }

                        playerState = PlayerState.FULL
                        delay(50)
                        loadRelatedVideosFor(updatedVideo)
                    } else {
                        snackbarMessage.emit("Не удалось загрузить видео по ссылке")
                        closePlayerOnError()
                    }
                    return@launch
                }

                // Rutube regular loading
                val rutubeId = UniversalVideoParser.extractRutubeId(rawUrl) ?: id
                val opt = withContext(Dispatchers.IO) { RetrofitClient.api.getVideoOptions(rutubeId) }
                val masterUrl = opt.videoBalancer?.m3u8
                    ?: opt.liveStreams?.hls?.firstOrNull { !it.url.isNullOrEmpty() }?.url
                val url = if (audioOnly && masterUrl != null) {
                    withContext(Dispatchers.IO) { runCatching { HlsVariantPicker.audioOnlyUrl(masterUrl) }.getOrNull() } ?: masterUrl
                } else masterUrl
                if (url != null) {
                    exoPlayer.stop()
                    exoPlayer.clearMediaItems()
                    
                    val mediaMetadata = androidx.media3.common.MediaMetadata.Builder()
                        .setTitle(video.title)
                        .setArtist(video.author?.name)
                        .setArtworkUri(video.thumbnailUrl?.let { android.net.Uri.parse(it) })
                        .build()
                    val mediaItem = MediaItem.Builder()
                        .setUri(url)
                        .setMediaId(rutubeId)
                        .setMediaMetadata(mediaMetadata)
                        .build()
                    exoPlayer.setMediaItem(mediaItem)
                    armFirstFrameGate()
                    exoPlayer.prepare()
                    
                    syncPlaybackService()
                    
                    val historyProg = historyItem?.progress ?: 0
                    val historyTotal = historyItem?.totalDuration ?: 0
                    if (historyTotal > 0 && (historyProg.toFloat() / historyTotal) >= 0.95f) {
                        exoPlayer.seekTo(0)
                    } else if (historyProg > 0) {
                        exoPlayer.seekTo(historyProg)
                    }
                    
                    playerState = PlayerState.FULL
                    delay(50)
                    loadRelatedVideosFor(video)
                } else {
                    snackbarMessage.emit("Видео не найдено")
                    closePlayerOnError()
                }
            } catch (e: Exception) {
                Log.e("Rupoop", "Play error", e)
                snackbarMessage.emit("Видео не найдено")
                closePlayerOnError()
            }
        }
    }

    private suspend fun loadRelatedVideosFor(videoToRecommend: SearchResult) {
        isLoadingRelated = true
        try {
            val searchEngine = PlatformSearchEngineResolver.resolve(videoToRecommend.videoUrl)
            val relatedResults = withContext(Dispatchers.IO) {
                val queries = relatedVideoRecommender.getSearchQueries(videoToRecommend)
                val allResults = mutableListOf<SearchResult>()
                for (q in queries) {
                    try {
                        val res = searchEngine.search(q)
                        allResults.addAll(res)
                        if (allResults.size > 20) break
                    } catch (_: Exception) {}
                }
                allResults.distinctBy { it.videoUrl }
            }
            val filteredRelated = relatedVideoRecommender.recommendRelated(videoToRecommend, relatedResults)
            val finalRelated = filterHiddenAndDisliked(filteredRelated)
            relatedVideos = finalRelated

            if (!isPlaylistMode) {
                currentVideoList = currentVideoList.take(currentVideoIndex + 1) + finalRelated
            }
        } catch (e: Exception) {
            Log.e("Rupoop", "Error loading related videos", e)
        } finally {
            isLoadingRelated = false
        }
    }

    fun playNext() {
        if (!settingsManager.autoPlayNext) {
            return
        }

        if (currentEpisodes.isNotEmpty()) {
            val nextEpIndex = currentEpisodeIndex + 1
            if (nextEpIndex in currentEpisodes.indices) {
                playEpisode(nextEpIndex)
                return
            } else {
                // Все серии текущего сезона закончены или всего 1 сезон
                // Проверяем, есть ли следующий сезон
                val currentEp = currentEpisodes.getOrNull(currentEpisodeIndex)
                val currentSeason = currentEp?.seasonNumber ?: 1
                val seasons = currentEpisodes.mapNotNull { it.seasonNumber }.distinct().sorted()
                val nextSeasonIndex = seasons.indexOf(currentSeason) + 1
                if (nextSeasonIndex in seasons.indices) {
                    val nextSeasonNumber = seasons[nextSeasonIndex]
                    val firstEpOfNextSeason = currentEpisodes.indexOfFirst { it.seasonNumber == nextSeasonNumber }
                    if (firstEpOfNextSeason != -1) {
                        playEpisode(firstEpOfNextSeason)
                        return
                    }
                }
                // Все сезоны и серии закончились для Lordfilm/сериала: останавливаем воспроизведение
                exoPlayer.pause()
                return
            }
        }

        if (isPlaylistMode) {
            if (currentVideoIndex < currentVideoList.size - 1) {
                playVideo(currentVideoList[currentVideoIndex + 1], currentVideoList, true)
            }
        } else {
            if (currentVideoIndex < currentVideoList.size - 1) {
                playVideo(currentVideoList[currentVideoIndex + 1], currentVideoList, false)
            } else if (relatedVideos.isNotEmpty()) {
                playVideo(relatedVideos.first(), relatedVideos, false)
            }
        }
    }

    fun playPrevious() {
        if (currentVideoIndex > 0) {
            playVideo(currentVideoList[currentVideoIndex - 1], currentVideoList, isPlaylistMode)
        }
    }



    fun closePlayer() {
        playerState = PlayerState.CLOSED
        exoPlayer.stop()
        com.santiago43rus.rupoop.service.DownloadService.onPlaybackStateChanged(context, false)
        syncPlaybackService()
        flushToGitHub()
    }

    fun release() {
        exoPlayer.release()
        progressSavingJob?.cancel()
    }

    fun selectAudioTrack(track: com.santiago43rus.rupoop.parser.AudioTrackSource) {
        selectedAudioTrackId = track.id
        val curr = currentVideo ?: return
        videoLoadingJob?.cancel()
        videoLoadingJob = scope.launch {
            var playStreamUrl = track.streamUrl
            var playHeaders = com.santiago43rus.rupoop.parser.UnifiedWebVideoParser.sanitizePlaybackHeaders(playStreamUrl, currentVideoHeaders)

            if (!UniversalVideoParser.isDirectMediaUrl(playStreamUrl) && !playStreamUrl.contains(".m3u8", ignoreCase = true)) {
                val parsed = withContext(Dispatchers.IO) { UniversalVideoParser.parse(playStreamUrl, currentVideoHeaders) }
                if (parsed != null && parsed.streamUrl.isNotBlank()) {
                    playStreamUrl = parsed.streamUrl
                    playHeaders = com.santiago43rus.rupoop.parser.UnifiedWebVideoParser.sanitizePlaybackHeaders(
                        playStreamUrl,
                        parsed.headers.ifEmpty { currentVideoHeaders }
                    )
                }
            }

            val currentPos = exoPlayer.currentPosition
            exoPlayer.stop()
            exoPlayer.clearMediaItems()

            val mediaMetadata = androidx.media3.common.MediaMetadata.Builder()
                .setTitle(curr.title)
                .setArtist(curr.author?.name)
                .setArtworkUri(curr.thumbnailUrl?.let { android.net.Uri.parse(it) })
                .build()

            val mediaItem = MediaItem.Builder()
                .setUri(playStreamUrl)
                .setMediaId(curr.videoUrl)
                .setMediaMetadata(mediaMetadata)
                .build()

            val dataSourceFactory = DefaultHttpDataSource.Factory()
                .setUserAgent(playHeaders["User-Agent"] ?: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000)
                .setReadTimeoutMs(15000)

            if (playHeaders.isNotEmpty()) {
                dataSourceFactory.setDefaultRequestProperties(playHeaders)
            }

            val mediaSource = DefaultMediaSourceFactory(context)
                .setDataSourceFactory(dataSourceFactory)
                .createMediaSource(mediaItem)

            exoPlayer.setMediaSource(mediaSource)
            exoPlayer.prepare()
            if (currentPos > 0) {
                exoPlayer.seekTo(currentPos)
            }
            exoPlayer.play()
        }
    }

    fun playEpisode(index: Int) {
        if (index in currentEpisodes.indices) {
            currentEpisodeIndex = index
            val ep = currentEpisodes[index]
            if (ep.audioTracks.isNotEmpty()) {
                availableAudioTracks = ep.audioTracks
                selectedAudioTrackId = ep.audioTracks.firstOrNull()?.id
            }
            val curr = currentVideo ?: return
            val baseTitle = curr.title.replace(Regex("""\s*\([^\)]*серия[^\)]*\)""", RegexOption.IGNORE_CASE), "")
            val updatedVideo = curr.copy(title = "$baseTitle (${ep.title})")
            currentVideo = updatedVideo

            videoLoadingJob?.cancel()
            videoLoadingJob = scope.launch {
                var playStreamUrl = ep.streamUrl
                var playHeaders = com.santiago43rus.rupoop.parser.UnifiedWebVideoParser.sanitizePlaybackHeaders(playStreamUrl, currentVideoHeaders)

                // If ep.streamUrl is a web page link (e.g. from Lordfilm serial episode page), resolve it via parser
                if (!UniversalVideoParser.isDirectMediaUrl(playStreamUrl) && !playStreamUrl.contains(".m3u8", ignoreCase = true)) {
                    val parsed = withContext(Dispatchers.IO) { UniversalVideoParser.parse(playStreamUrl, currentVideoHeaders) }
                    if (parsed != null && parsed.streamUrl.isNotBlank()) {
                        playStreamUrl = parsed.streamUrl
                        playHeaders = com.santiago43rus.rupoop.parser.UnifiedWebVideoParser.sanitizePlaybackHeaders(
                            playStreamUrl,
                            parsed.headers.ifEmpty { currentVideoHeaders }
                        )
                    }
                }

                exoPlayer.stop()
                exoPlayer.clearMediaItems()

                val mediaMetadata = androidx.media3.common.MediaMetadata.Builder()
                    .setTitle(updatedVideo.title)
                    .setArtist(updatedVideo.author?.name)
                    .setArtworkUri(updatedVideo.thumbnailUrl?.let { android.net.Uri.parse(it) })
                    .build()

                val mediaItem = MediaItem.Builder()
                    .setUri(playStreamUrl)
                    .setMediaId(curr.videoUrl)
                    .setMediaMetadata(mediaMetadata)
                    .build()

                val dataSourceFactory = DefaultHttpDataSource.Factory()
                    .setUserAgent(playHeaders["User-Agent"] ?: "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36")
                    .setAllowCrossProtocolRedirects(true)
                    .setConnectTimeoutMs(15000)
                    .setReadTimeoutMs(15000)

                if (playHeaders.isNotEmpty()) {
                    dataSourceFactory.setDefaultRequestProperties(playHeaders)
                }

                val mediaSource = DefaultMediaSourceFactory(context)
                    .setDataSourceFactory(dataSourceFactory)
                    .createMediaSource(mediaItem)

                exoPlayer.setMediaSource(mediaSource)
                armFirstFrameGate()
                exoPlayer.prepare()
            }
        }
    }
}
