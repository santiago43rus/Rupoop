package com.santiago43rus.rupoop.screen

import android.content.res.Configuration
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.santiago43rus.rupoop.AppViewModel
import com.santiago43rus.rupoop.*
import com.santiago43rus.rupoop.data.Author
import com.santiago43rus.rupoop.data.SearchResult
import com.santiago43rus.rupoop.data.WatchHistoryItem
import com.santiago43rus.rupoop.network.RetrofitClient
import com.santiago43rus.rupoop.network.SearchHttpClient
import com.santiago43rus.rupoop.parser.UniversalVideoParser
import com.santiago43rus.rupoop.util.extractId
import com.santiago43rus.rupoop.util.formatViewCount
import com.santiago43rus.rupoop.util.isTv
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Duration.Companion.milliseconds

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
fun ShortsPlayerOverlay(
    vm: AppViewModel,
    onAuthorOpen: (Author) -> Unit,
    modifier: Modifier = Modifier
) {
    val queue = vm.shortsPlayerQueue
    if (!vm.isShortsPlayerOpen || queue.isEmpty()) return

    val context = LocalContext.current
    val config = LocalConfiguration.current
    val scope = rememberCoroutineScope()
    val isWideScreen = config.screenWidthDp >= 600 ||
        config.orientation == Configuration.ORIENTATION_LANDSCAPE ||
        context.isTv()
    val isTvDevice = remember(context) { context.isTv() }

    val initialPage = vm.shortsPlayerInitialIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(
        initialPage = initialPage,
        pageCount = { vm.shortsPlayerQueue.size }
    )

    // Общий ExoPlayer для всех страниц Shorts — ноль утечек декодеров
    val shortsPlayer = remember(context) {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent(SearchHttpClient.DESKTOP_USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(15000)
        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
            .apply {
                repeatMode = Player.REPEAT_MODE_ONE
                playWhenReady = true
            }
    }

    var isMuted by remember { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var isFirstFrameRendered by remember { mutableStateOf(false) }
    var hasLoadError by remember { mutableStateOf(false) }
    var showPauseIndicator by remember { mutableStateOf(false) }
    var progressFraction by remember { mutableFloatStateOf(0f) }
    var retryToken by remember { mutableIntStateOf(0) }

    val resolvedUrlCache = remember { mutableStateMapOf<String, String>() }
    val focusRequester = remember { FocusRequester() }

    // Синхронизация громкости
    LaunchedEffect(isMuted, shortsPlayer) {
        shortsPlayer.volume = if (isMuted) 0f else 1f
    }

    // Слушатель состояния ExoPlayer
    DisposableEffect(shortsPlayer) {
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                isFirstFrameRendered = true
                isBuffering = false
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    hasLoadError = false
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onPlayerError(error: PlaybackException) {
                Log.w("RupoopShorts", "Playback error: ${error.message}")
                isBuffering = false
                hasLoadError = true
            }
        }
        shortsPlayer.addListener(listener)
        onDispose {
            shortsPlayer.removeListener(listener)
            shortsPlayer.release()
        }
    }

    // Пауза при сворачивании приложения
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, shortsPlayer) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                shortsPlayer.pause()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Захват фокуса для D-Pad на ТВ
    LaunchedEffect(isTvDevice) {
        if (isTvDevice) {
            runCatching { focusRequester.requestFocus() }
        }
    }

    // Обновление прогресс-бара текущего ролика
    LaunchedEffect(shortsPlayer, pagerState.settledPage) {
        while (true) {
            val dur = shortsPlayer.duration
            val pos = shortsPlayer.currentPosition
            progressFraction = if (dur > 0L) (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f) else 0f
            delay(120.milliseconds)
        }
    }

    // Функция разрешения потока Rutube Shorts с кэшированием
    suspend fun resolveStreamUrl(video: SearchResult): String? {
        resolvedUrlCache[video.videoUrl]?.let { return it }
        return try {
            val id = UniversalVideoParser.extractRutubeId(video.videoUrl) ?: extractId(video.videoUrl)
            if (id.isNullOrBlank()) return null
            val opt = withContext(Dispatchers.IO) { RetrofitClient.api.getVideoOptions(id) }
            val stream = opt.videoBalancer?.m3u8
                ?: opt.liveStreams?.hls?.firstOrNull { !it.url.isNullOrEmpty() }?.url
            if (!stream.isNullOrBlank()) {
                resolvedUrlCache[video.videoUrl] = stream
            }
            stream
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("RupoopShorts", "Failed to resolve stream for ${video.videoUrl}", e)
            null
        }
    }

    // Запуск ролика при переключении страницы + префетч следующего + догрузка рекомендаций
    val activeVideo = vm.shortsPlayerQueue.getOrNull(pagerState.settledPage)
    LaunchedEffect(activeVideo?.videoUrl, retryToken) {
        val current = activeVideo ?: return@LaunchedEffect
        isFirstFrameRendered = false
        isBuffering = true
        hasLoadError = false
        progressFraction = 0f
        shortsPlayer.stop()
        shortsPlayer.clearMediaItems()

        // Догружаем рекомендации Rutube за 3 ролика до конца
        val currentIndex = pagerState.settledPage
        val currentId = UniversalVideoParser.extractRutubeId(current.videoUrl) ?: extractId(current.videoUrl)
        if (currentIndex >= vm.shortsPlayerQueue.size - 3) {
            vm.loadMoreShortsForPlayer(currentId)
        }

        val streamUrl = resolveStreamUrl(current)
        if (streamUrl.isNullOrBlank()) {
            isBuffering = false
            hasLoadError = true
            return@LaunchedEffect
        }

        // Добавляем в историю просмотров
        if (!currentId.isNullOrBlank()) {
            vm.registryManager.addWatchHistory(
                WatchHistoryItem(
                    videoId = currentId,
                    timestamp = System.currentTimeMillis(),
                    progress = 0,
                    totalDuration = (current.duration ?: 0) * 1000L,
                    title = current.title,
                    thumbnailUrl = current.thumbnailUrl,
                    authorName = current.author?.name,
                    authorAvatarUrl = current.author?.avatarUrl,
                    authorId = current.author?.id,
                    videoUrl = current.videoUrl
                )
            )
            vm.onRegistryUpdate(vm.registryManager.registry)
        }

        val mediaItem = MediaItem.Builder()
            .setUri(streamUrl)
            .setMediaId(currentId ?: current.videoUrl)
            .build()
        shortsPlayer.setMediaItem(mediaItem)
        shortsPlayer.playWhenReady = true
        shortsPlayer.prepare()

        // Префетчим URL следующего шортса
        val nextVideo = vm.shortsPlayerQueue.getOrNull(currentIndex + 1)
        if (nextVideo != null && !resolvedUrlCache.containsKey(nextVideo.videoUrl)) {
            launch(Dispatchers.IO) {
                resolveStreamUrl(nextVideo)
            }
        }
    }

    // Скрываем мигающую иконку Play/Pause через 700мс
    LaunchedEffect(showPauseIndicator) {
        if (showPauseIndicator) {
            delay(700.milliseconds)
            showPauseIndicator = false
        }
    }

    BackHandler(enabled = true) {
        vm.closeShortsPlayer()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focusRequester)
            .focusable()
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionDown -> {
                        val next = (pagerState.currentPage + 1).coerceAtMost(vm.shortsPlayerQueue.lastIndex)
                        if (next != pagerState.currentPage) {
                            scope.launch { pagerState.animateScrollToPage(next) }
                        }
                        true
                    }
                    Key.DirectionUp -> {
                        val prev = (pagerState.currentPage - 1).coerceAtLeast(0)
                        if (prev != pagerState.currentPage) {
                            scope.launch { pagerState.animateScrollToPage(prev) }
                        }
                        true
                    }
                    Key.DirectionCenter, Key.Enter, Key.Spacebar, Key.MediaPlayPause -> {
                        if (shortsPlayer.isPlaying) shortsPlayer.pause() else shortsPlayer.play()
                        showPauseIndicator = true
                        true
                    }
                    Key.Back, Key.Escape -> {
                        vm.closeShortsPlayer()
                        true
                    }
                    else -> false
                }
            }
    ) {
        VerticalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            val video = vm.shortsPlayerQueue.getOrNull(page) ?: return@VerticalPager
            val isSettled = page == pagerState.settledPage
            var isTitleExpanded by remember(video.videoUrl) { mutableStateOf(false) }

            val videoAlpha by animateFloatAsState(
                targetValue = if (isSettled && isFirstFrameRendered) 1f else 0f,
                animationSpec = tween(durationMillis = 180),
                label = "shorts_video_alpha"
            )

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        if (isSettled) {
                            if (hasLoadError) {
                                retryToken++
                            } else {
                                if (shortsPlayer.isPlaying) shortsPlayer.pause() else shortsPlayer.play()
                                showPauseIndicator = true
                            }
                        }
                    }
            ) {
                // Превью всегда под видео — без чёрных кадров при свайпе
                AsyncImage(
                    model = video.thumbnailUrl,
                    contentDescription = video.title,
                    modifier = if (isWideScreen) {
                        Modifier
                            .fillMaxHeight()
                            .aspectRatio(9f / 16f)
                            .align(Alignment.Center)
                    } else {
                        Modifier.fillMaxSize()
                    },
                    contentScale = ContentScale.Crop
                )

                // Видеоповерхность на текущей странице
                if (isSettled) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                useController = false
                                controllerAutoShow = false
                                controllerHideOnTouch = false
                                controllerShowTimeoutMs = 0
                                setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                                setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                                hideController()
                                resizeMode = if (isWideScreen) {
                                    AspectRatioFrameLayout.RESIZE_MODE_FIT
                                } else {
                                    AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                                }
                                keepScreenOn = true
                                player = shortsPlayer
                            }
                        },
                        update = { view ->
                            view.useController = false
                            view.controllerAutoShow = false
                            view.hideController()
                            view.resizeMode = if (isWideScreen) {
                                AspectRatioFrameLayout.RESIZE_MODE_FIT
                            } else {
                                AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                            }
                            if (view.player != shortsPlayer) {
                                view.player = shortsPlayer
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .alpha(videoAlpha)
                    )
                }

                // Градиенты для читаемости текста и кнопок
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colorStops = arrayOf(
                                    0.0f to Color.Black.copy(alpha = 0.45f),
                                    0.18f to Color.Transparent,
                                    0.58f to Color.Transparent,
                                    1.0f to Color.Black.copy(alpha = 0.85f)
                                )
                            )
                        )
                )

                // Буферизация / ошибка загрузки
                if (isSettled && isBuffering && !hasLoadError) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(44.dp),
                        color = Color.White,
                        strokeWidth = 3.dp
                    )
                } else if (isSettled && hasLoadError) {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ErrorOutline,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(42.dp)
                        )
                        Text(
                            text = "Не удалось загрузить ролик",
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Button(
                            onClick = { retryToken++ },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color.Black
                            )
                        ) {
                            Text("Повторить")
                        }
                    }
                }

                // Кратковременный индикатор паузы/воспроизведения по центру
                if (isSettled) {
                    AnimatedVisibility(
                        visible = showPauseIndicator || (!isPlaying && !isBuffering && !hasLoadError && isFirstFrameRendered),
                        enter = fadeIn(tween(150)),
                        exit = fadeOut(tween(250)),
                        modifier = Modifier.align(Alignment.Center)
                    ) {
                        Surface(
                            color = Color.Black.copy(alpha = 0.55f),
                            shape = CircleShape,
                            modifier = Modifier.size(72.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(40.dp)
                                )
                            }
                        }
                    }
                }

                // Правый вертикальный столбик действий
                val videoId = remember(video.videoUrl) { extractId(video.videoUrl) ?: video.videoUrl }
                val isLiked = vm.userRegistry.likedVideos.any {
                    it.videoUrl == video.videoUrl || (extractId(it.videoUrl) == videoId)
                }
                val isLordfilm = video.videoUrl.lowercase().let {
                    it.contains("lordfilm") || it.contains("lordserials")
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .navigationBarsPadding()
                        .padding(end = 12.dp, bottom = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    ShortsActionButton(
                        icon = if (isLiked) Icons.Default.ThumbUp else Icons.Outlined.ThumbUp,
                        label = if (isLiked) "Нравится" else "Лайк",
                        tint = if (isLiked) Color(0xFFFF4D4F) else Color.White,
                        onClick = { vm.toggleLike(video) }
                    )
                    ShortsActionButton(
                        icon = Icons.Default.VisibilityOff,
                        label = "Скрыть",
                        onClick = {
                            vm.handleVideoMoreAction(video, "not_interested")
                            val targetPage = if (pagerState.currentPage < vm.shortsPlayerQueue.lastIndex) {
                                pagerState.currentPage + 1
                            } else {
                                (pagerState.currentPage - 1).coerceAtLeast(0)
                            }
                            scope.launch {
                                vm.removeShortFromPlayerQueue(video.videoUrl)
                                if (vm.shortsPlayerQueue.isEmpty()) {
                                    vm.closeShortsPlayer()
                                } else {
                                    val safeTarget = targetPage.coerceIn(0, vm.shortsPlayerQueue.lastIndex)
                                    pagerState.scrollToPage(safeTarget)
                                }
                            }
                        }
                    )
                    ShortsActionButton(
                        icon = Icons.AutoMirrored.Filled.PlaylistAdd,
                        label = "В список",
                        onClick = { vm.showPlaylistDialog = video }
                    )
                    if (!isLordfilm && !isTvDevice) {
                        ShortsActionButton(
                            icon = Icons.Outlined.Download,
                            label = "Скачать",
                            onClick = { vm.requestDownload(video) }
                        )
                    }
                    ShortsActionButton(
                        icon = Icons.Default.Share,
                        label = "Поделиться",
                        onClick = { vm.shareVideo(video) }
                    )
                }

                // Нижний левый блок: автор, подписка, описание, просмотры
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .navigationBarsPadding()
                        .padding(start = 14.dp, end = 84.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val author = video.author
                    if (author != null) {
                        val isSubbed = vm.userRegistry.subscriptions.any {
                            it.name.equals(author.name, ignoreCase = true)
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .clip(RoundedCornerShape(50))
                                    .clickable {
                                        shortsPlayer.pause()
                                        vm.closeShortsPlayer()
                                        onAuthorOpen(author.copy(platform = author.platform ?: "RUTUBE"))
                                    }
                                    .padding(end = 4.dp)
                            ) {
                                AsyncImage(
                                    model = author.avatarUrl?.takeIf { it.isNotBlank() }
                                        ?: "https://rutube.ru/static/img/default-avatar.png",
                                    contentDescription = author.name,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(Color.Gray),
                                    contentScale = ContentScale.Crop
                                )
                                Text(
                                    text = author.name,
                                    color = Color.White,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Surface(
                                onClick = { vm.toggleSubscription(author.copy(platform = author.platform ?: "RUTUBE")) },
                                shape = RoundedCornerShape(50),
                                color = if (isSubbed) Color.White.copy(alpha = 0.2f) else Color.White,
                                border = if (isSubbed) BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)) else null
                            ) {
                                Text(
                                    text = if (isSubbed) "Вы подписаны" else "Подписаться",
                                    color = if (isSubbed) Color.White else Color.Black,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }

                    Text(
                        text = video.title,
                        color = Color.White,
                        fontSize = 14.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = if (isTitleExpanded) 8 else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable { isTitleExpanded = !isTitleExpanded }
                    )

                    video.hits?.let { hits ->
                        Text(
                            text = formatViewCount(hits),
                            color = Color.White.copy(alpha = 0.8f),
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        // Верхняя панель: Назад, заголовок, звук
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .align(Alignment.TopCenter),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { vm.closeShortsPlayer() },
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.35f))
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Назад",
                    tint = Color.White
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = "Шортс",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = { isMuted = !isMuted },
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.35f))
            ) {
                Icon(
                    imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = if (isMuted) "Включить звук" else "Выключить звук",
                    tint = Color.White
                )
            }
        }

        // Тонкий прогресс-бар в самом низу
        LinearProgressIndicator(
            progress = { progressFraction },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .fillMaxWidth()
                .height(2.5.dp),
            color = Color.White,
            trackColor = Color.White.copy(alpha = 0.25f)
        )
    }
}

@Composable
private fun ShortsActionButton(
    icon: ImageVector,
    label: String,
    tint: Color = Color.White,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable { onClick() }
            .padding(horizontal = 4.dp, vertical = 2.dp)
    ) {
        Surface(
            color = Color.Black.copy(alpha = 0.35f),
            shape = CircleShape,
            modifier = Modifier.size(44.dp)
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = label,
                    tint = tint,
                    modifier = Modifier.size(24.dp)
                )
            }
        }
        Spacer(Modifier.height(3.dp))
        Text(
            text = label,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}
