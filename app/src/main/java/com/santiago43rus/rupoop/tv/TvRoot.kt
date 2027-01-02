package com.santiago43rus.rupoop.tv

import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Subscriptions
import androidx.compose.material.icons.filled.Whatshot
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.*
import com.santiago43rus.rupoop.*
import com.santiago43rus.rupoop.data.Author
import com.santiago43rus.rupoop.data.SearchResult
import com.santiago43rus.rupoop.tv.components.TvPlaylistSelectionDialog
import com.santiago43rus.rupoop.tv.components.TvVideoMenuDialog
import com.santiago43rus.rupoop.tv.home.TvHomeScreen
import com.santiago43rus.rupoop.tv.library.TvLibraryScreen
import com.santiago43rus.rupoop.tv.player.TvPlayerScreen
import com.santiago43rus.rupoop.tv.search.TvSearchScreen
import com.santiago43rus.rupoop.tv.settings.TvLoginScreen
import com.santiago43rus.rupoop.tv.settings.TvSettingsScreen
import com.santiago43rus.rupoop.tv.shorts.TvShortsScreen
import com.santiago43rus.rupoop.tv.subscriptions.TvAuthorScreen
import com.santiago43rus.rupoop.tv.subscriptions.TvSubscriptionsScreen
import com.santiago43rus.rupoop.tv.theme.RupoopTvTheme
import com.santiago43rus.rupoop.util.PlayerState

enum class TvNavSection(val title: String, val icon: ImageVector) {
    HOME("Главная", Icons.Default.Home),
    SHORTS("Шортс", Icons.Default.Whatshot),
    LIVE("Стримы", Icons.Default.LiveTv),
    SUBSCRIPTIONS("Подписки", Icons.Default.Subscriptions),
    SEARCH("Поиск", Icons.Default.Search),
    LIBRARY("Библиотека", Icons.AutoMirrored.Filled.LibraryBooks),
    SETTINGS("Настройки", Icons.Default.Settings)
}

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvRoot(
    vm: AppViewModel,
    onThemeToggle: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var selectedSection by remember { mutableStateOf(TvNavSection.HOME) }
    var libraryInitialTab by remember { mutableIntStateOf(0) }
    var viewingAuthor by remember { mutableStateOf<Author?>(null) }
    var returnToPlayerFromAuthor by remember { mutableStateOf(false) }
    var isLoginScreenOpen by remember { mutableStateOf(false) }
    var activeMenuVideo by remember { mutableStateOf<SearchResult?>(null) }
    var currentPlaybackQuality by remember { mutableStateOf("Авто") }

    val snackbarHostState = remember { SnackbarHostState() }

    // Сбор системных сообщений snackbarMessage на ТВ
    LaunchedEffect(Unit) {
        vm.snackbarMessage.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    // Обработка кнопки Back: если не на Главной, переключаемся на Главную, иначе выход
    val canHandleBack = selectedSection != TvNavSection.HOME || viewingAuthor != null || isLoginScreenOpen || vm.playerState == PlayerState.FULL
    BackHandler(enabled = canHandleBack) {
        if (viewingAuthor != null) {
            viewingAuthor = null
            if (returnToPlayerFromAuthor) {
                returnToPlayerFromAuthor = false
                vm.playerState = PlayerState.FULL
            }
        } else if (vm.playerState == PlayerState.FULL) {
            vm.closePlayer()
        } else if (isLoginScreenOpen) {
            isLoginScreenOpen = false
        } else if (selectedSection != TvNavSection.HOME) {
            if (selectedSection == TvNavSection.SEARCH) {
                vm.updateSearchQuery("")
            }
            selectedSection = TvNavSection.HOME
        }
    }

    RupoopTvTheme(themeMode = vm.settingsManager.themeMode) {
        val colorScheme = MaterialTheme.colorScheme

        Box(
            modifier = modifier
                .fillMaxSize()
                .background(colorScheme.background)
        ) {
            // Полноэкранный плеер
            if (vm.playerState == PlayerState.FULL && viewingAuthor == null) {
                TvPlayerScreen(
                    currentVideo = vm.currentVideo,
                    exoPlayer = vm.exoPlayer,
                    isPlaying = vm.isPlaying,
                    isBuffering = vm.isBuffering,
                    registry = vm.userRegistry,
                    relatedVideos = vm.relatedVideos,
                    episodes = vm.currentEpisodes,
                    currentEpisodeIndex = vm.currentEpisodeIndex,
                    audioTracks = vm.availableAudioTracks,
                    selectedAudioTrackId = vm.selectedAudioTrackId,
                    currentQuality = currentPlaybackQuality,
                    seekStepDurationSeconds = vm.settingsManager.doubleTapSeekDuration,
                    onQualitySelected = { quality ->
                        currentPlaybackQuality = quality
                    },
                    onPlayPause = {
                        if (vm.isPlaying) {
                            vm.exoPlayer.pause()
                        } else {
                            vm.exoPlayer.play()
                        }
                    },
                    onSeekRelative = { offsetMs ->
                        val duration = vm.exoPlayer.duration.coerceAtLeast(0L)
                        val targetPos = (vm.exoPlayer.currentPosition + offsetMs).coerceIn(0L, duration)
                        vm.exoPlayer.seekTo(targetPos)
                    },
                    onClosePlayer = {
                        vm.closePlayer()
                    },
                    onPlayNext = {
                        vm.playNext()
                    },
                    onPlayPrevious = {
                        vm.playPrevious()
                    },
                    onEpisodeSelect = { index ->
                        vm.playEpisode(index)
                    },
                    onAudioTrackSelect = { track ->
                        vm.selectAudioTrack(track)
                    },
                    onLike = { video ->
                        vm.toggleLike(video)
                    },
                    onDislike = { video ->
                        vm.toggleDislike(video)
                    },
                    onWatchLater = { video ->
                        vm.toggleWatchLater(video)
                    },
                    onAddToPlaylist = { video ->
                        vm.showPlaylistDialog = video
                    },
                    onAuthorClick = { author ->
                        returnToPlayerFromAuthor = true
                        vm.exoPlayer.pause()
                        viewingAuthor = author
                        vm.loadAuthorVideos(author, false)
                    },
                    onToggleSubscription = { author ->
                        vm.toggleSubscription(author)
                    },
                    onRelatedVideoClick = { video ->
                        vm.playVideo(video, vm.relatedVideos)
                    },
                    onVideoMenuClick = { video ->
                        activeMenuVideo = video
                    }
                )
            } else if (viewingAuthor != null) {
                // Экран канала автора (если открыт)
                val author = viewingAuthor!!
                val isSubscribed = vm.userRegistry.subscriptions.any { it.name == author.name }
                TvAuthorScreen(
                    author = author,
                    authorVideos = vm.authorVideos,
                    isSubscribed = isSubscribed,
                    watchHistory = vm.userRegistry.watchHistory,
                    onToggleSubscription = { vm.toggleSubscription(it) },
                    onVideoSelected = { video, list ->
                        returnToPlayerFromAuthor = false
                        viewingAuthor = null
                        vm.playVideo(video, list)
                        vm.playerState = PlayerState.FULL
                    },
                    onVideoMenuClick = { video ->
                        activeMenuVideo = video
                    },
                    onLoadMore = { vm.loadAuthorVideos(author, true) },
                    onBack = {
                        viewingAuthor = null
                        if (returnToPlayerFromAuthor) {
                            returnToPlayerFromAuthor = false
                            vm.playerState = PlayerState.FULL
                        }
                    }
                )
            } else if (isLoginScreenOpen) {
                // Экран авторизации GitHub Device Flow
                TvLoginScreen(
                    onAuthSuccess = { token ->
                        vm.onAuthSuccess(token)
                        isLoginScreenOpen = false
                    },
                    onBack = { isLoginScreenOpen = false }
                )
            } else {
                // Основной интерфейс разделов с рейлом
                LaunchedEffect(Unit) {
                    if (vm.homeVideos.isEmpty()) vm.loadHome(false)
                    if (vm.shortsVideos.isEmpty()) vm.loadShorts(false)
                    if (vm.liveVideos.isEmpty()) vm.loadLiveStreams(false)
                    if (vm.subscriptionVideos.isEmpty() && vm.userRegistry.subscriptions.isNotEmpty()) {
                        vm.loadSubscriptions(false)
                    }
                }

                Row(modifier = Modifier.fillMaxSize()) {
                    // Левый навигационный рейл
                    Column(
                        modifier = Modifier
                            .width(116.dp)
                            .fillMaxHeight()
                            .background(colorScheme.surface)
                            .padding(vertical = 24.dp, horizontal = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        TvNavSection.entries.forEach { section ->
                            val isSelected = selectedSection == section
                            Surface(
                                onClick = { selectedSection = section },
                                shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(12.dp)),
                                colors = ClickableSurfaceDefaults.colors(
                                    containerColor = if (isSelected) colorScheme.onSurface else colorScheme.surface,
                                    contentColor = if (isSelected) colorScheme.surface else colorScheme.onSurfaceVariant,
                                    focusedContainerColor = if (isSelected) androidx.compose.ui.graphics.Color(0xFF333333) else com.santiago43rus.rupoop.theme.RupoopRed,
                                    focusedContentColor = androidx.compose.ui.graphics.Color.White
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(68.dp)
                            ) {
                                Column(
                                    modifier = Modifier.fillMaxSize(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Icon(
                                        imageVector = section.icon,
                                        contentDescription = section.title,
                                        modifier = Modifier.size(24.dp)
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = section.title,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        fontWeight = if (isSelected) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }

                    // Область контента (занимает всё оставшееся пространство с weight 1f)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    ) {
                        Crossfade(targetState = selectedSection, label = "TvNavTransition") { section ->
                            when (section) {
                                TvNavSection.HOME -> {
                                    TvHomeScreen(
                                        homeVideos = vm.homeVideos,
                                        watchHistory = vm.userRegistry.watchHistory,
                                        isLoadingMore = vm.isHomeLoadingMore,
                                        onVideoSelected = { video, list ->
                                            vm.playVideo(video, list)
                                            vm.playerState = PlayerState.FULL
                                        },
                                        onVideoMenuClick = { video ->
                                            activeMenuVideo = video
                                        },
                                        onLoadMoreHome = { vm.loadHome(true) }
                                    )
                                }
                                TvNavSection.SHORTS -> {
                                    TvShortsScreen(
                                        shortsVideos = vm.shortsVideos,
                                        isLoadingMore = vm.isShortsLoadingMore,
                                        onVideoSelected = { video, list ->
                                            vm.openShortsPlayer(video, list)
                                        },
                                        onVideoMenuClick = { video ->
                                            activeMenuVideo = video
                                        },
                                        onLoadMore = { vm.loadShorts(true) }
                                    )
                                }
                                TvNavSection.LIVE -> {
                                    TvHomeScreen(
                                        homeVideos = vm.liveVideos,
                                        watchHistory = vm.userRegistry.watchHistory,
                                        isLoadingMore = vm.isLiveLoadingMore,
                                        onVideoSelected = { video, list ->
                                            vm.playVideo(video, list)
                                            vm.playerState = PlayerState.FULL
                                        },
                                        onVideoMenuClick = { video ->
                                            activeMenuVideo = video
                                        },
                                        onLoadMoreHome = { vm.loadLiveStreams(true) }
                                    )
                                }
                                TvNavSection.SUBSCRIPTIONS -> {
                                    TvSubscriptionsScreen(
                                        userRegistry = vm.userRegistry,
                                        subscriptionVideos = vm.subscriptionVideos,
                                        onVideoSelected = { video, list ->
                                            vm.playVideo(video, list)
                                            vm.playerState = PlayerState.FULL
                                        },
                                        onVideoMenuClick = { video ->
                                            activeMenuVideo = video
                                        },
                                        onAuthorSelected = { author ->
                                            viewingAuthor = author
                                            vm.loadAuthorVideos(author, false)
                                        },
                                        onLoadMore = { vm.loadSubscriptions(true) }
                                    )
                                }
                                TvNavSection.SEARCH -> {
                                    TvSearchScreen(
                                        searchQuery = vm.searchQuery,
                                        selectedSearchSource = vm.selectedSearchSource,
                                        searchResults = vm.searchResults,
                                        searchSuggestions = vm.searchSuggestions,
                                        searchHistory = vm.userRegistry.searchHistory,
                                        watchHistory = vm.userRegistry.watchHistory,
                                        isSearching = vm.isSearching,
                                        onSearchQueryChange = { vm.updateSearchQuery(it) },
                                        onSearchSourceSelect = { vm.selectSearchSource(it) },
                                        onPerformSearch = { vm.performSearch(it) },
                                        selectedSortOption = vm.selectedSearchSortOption,
                                        onSortOptionSelect = { vm.selectSearchSortOption(it) },
                                        selectedDurationFilter = vm.selectedSearchDurationFilter,
                                        onDurationFilterSelect = { vm.selectSearchDurationFilter(it) },
                                        selectedStreamFilter = vm.selectedSearchStreamFilter,
                                        onStreamFilterSelect = { vm.selectSearchStreamFilter(it) },
                                        searchChannels = vm.searchChannels,
                                        onAuthorSelected = { author ->
                                            viewingAuthor = author
                                            vm.loadAuthorVideos(author, false)
                                        },
                                        onRemoveSearchQuery = { query -> vm.removeSearchQuery(query) },
                                        onClearSearchHistory = { vm.clearSearchHistory() },
                                        onCloseSearch = {
                                            vm.clearCurrentSearchStack()
                                            selectedSection = TvNavSection.HOME
                                        },
                                        onVideoSelected = { video, list ->
                                            vm.playVideo(video, list)
                                            vm.playerState = PlayerState.FULL
                                        },
                                        onVideoMenuClick = { video ->
                                            activeMenuVideo = video
                                        }
                                    )
                                }
                                TvNavSection.LIBRARY -> {
                                    val historyVideos = remember(vm.userRegistry.watchHistory) {
                                        vm.userRegistry.watchHistory.map { item ->
                                            SearchResult(
                                                videoUrl = item.videoUrl,
                                                title = item.title ?: "",
                                                thumbnailUrl = item.thumbnailUrl,
                                                author = Author(
                                                    id = item.authorId,
                                                    name = item.authorName ?: "",
                                                    avatarUrl = item.authorAvatarUrl
                                                ),
                                                duration = (item.totalDuration / 1000).toInt()
                                            )
                                        }
                                    }
                                    TvLibraryScreen(
                                        historyVideos = historyVideos,
                                        likedVideos = vm.userRegistry.likedVideos,
                                        watchLaterVideos = vm.userRegistry.watchLater,
                                        playlists = vm.userRegistry.playlists,
                                        hiddenVideos = (vm.userRegistry.hiddenVideosList + vm.userRegistry.dislikedVideosList).distinctBy { it.videoUrl },
                                        watchHistory = vm.userRegistry.watchHistory,
                                        initialTab = libraryInitialTab,
                                        onVideoSelected = { video, list ->
                                            vm.playVideo(video, list)
                                            vm.playerState = PlayerState.FULL
                                        },
                                        onVideoMenuClick = { video ->
                                            activeMenuVideo = video
                                        },
                                        onRemoveFromHistory = { vm.removeFromHistory(it.videoUrl) },
                                        onRemoveFromWatchLater = { vm.toggleWatchLater(it) },
                                        onRestoreHiddenVideo = { vm.restoreHiddenVideo(it.videoUrl, it.title) },
                                        onDeletePlaylist = { vm.deletePlaylist(it.id) }
                                    )
                                }
                                TvNavSection.SETTINGS -> {
                                    TvSettingsScreen(
                                        vm = vm,
                                        donateUrl = BuildConfig.DONATE_URL,
                                        versionName = BuildConfig.VERSION_NAME,
                                        versionCode = BuildConfig.VERSION_CODE,
                                        onThemeToggle = onThemeToggle,
                                        onOpenHiddenVideos = {
                                            libraryInitialTab = 4 // Вкладка «Скрытые»
                                            selectedSection = TvNavSection.LIBRARY
                                        },
                                        onOpenLogin = { isLoginScreenOpen = true }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Контекстное меню ⋮ на карточке видео (отображается ПОВЕРХ ВСЕГО)
            activeMenuVideo?.let { video ->
                val videoId = com.santiago43rus.rupoop.util.extractId(video.videoUrl)
                val isInHistory = vm.userRegistry.watchHistory.any { com.santiago43rus.rupoop.util.extractId(it.videoUrl) == videoId || it.videoId == videoId }
                val isInWatchLater = vm.userRegistry.watchLater.any { com.santiago43rus.rupoop.util.extractId(it.videoUrl) == videoId }
                val isInLiked = vm.userRegistry.likedVideos.any { com.santiago43rus.rupoop.util.extractId(it.videoUrl) == videoId }
                TvVideoMenuDialog(
                    video = video,
                    isInHistory = isInHistory,
                    isInWatchLater = isInWatchLater,
                    isInLiked = isInLiked,
                    onAction = { action ->
                        if (action == "open_channel") {
                            video.author?.let { author ->
                                returnToPlayerFromAuthor = vm.playerState == PlayerState.FULL
                                if (returnToPlayerFromAuthor) vm.exoPlayer.pause()
                                viewingAuthor = author
                                vm.loadAuthorVideos(author, false)
                            }
                        } else {
                            vm.handleVideoMoreAction(video, action)
                        }
                    },
                    onDismiss = { activeMenuVideo = null }
                )
            }

            // Полноэкранный вертикальный свайп-плеер Shorts поверх контента
            if (vm.isShortsPlayerOpen) {
                com.santiago43rus.rupoop.screen.ShortsPlayerOverlay(
                    vm = vm,
                    onAuthorOpen = { author ->
                        viewingAuthor = author
                        vm.loadAuthorVideos(author, false)
                    }
                )
            }

            // Диалог выбора плейлиста на ТВ (отображается ПОВЕРХ ВСЕГО)
            vm.showPlaylistDialog?.let { video ->
                TvPlaylistSelectionDialog(
                    playlists = vm.userRegistry.playlists,
                    onPlaylistSelected = { playlistName ->
                        vm.addToPlaylist(playlistName, video)
                        vm.showPlaylistDialog = null
                    },
                    onCreateNew = { name ->
                        vm.createPlaylistAndAdd(name, video)
                        vm.showPlaylistDialog = null
                    },
                    onDismiss = { vm.showPlaylistDialog = null }
                )
            }

            // Диалог подтверждения 18+ на ТВ
            vm.pendingAgeGateVideo?.let {
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { vm.dismissAgeGate() },
                    title = { androidx.compose.material3.Text("Контент 18+ (Для взрослых)") },
                    text = {
                        androidx.compose.material3.Text("Это видео имеет возрастное ограничение (18+). Подтвердите, что вам исполнилось 18 лет, чтобы продолжить просмотр.")
                    },
                    confirmButton = {
                        Button(onClick = { vm.confirmAgeGateAndPlay() }) {
                            Text("Мне есть 18")
                        }
                    },
                    dismissButton = {
                        Button(onClick = { vm.dismissAgeGate() }) {
                            Text("Отмена")
                        }
                    }
                )
            }

            // Хост уведомлений
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(32.dp)
            )
        }
    }
}
