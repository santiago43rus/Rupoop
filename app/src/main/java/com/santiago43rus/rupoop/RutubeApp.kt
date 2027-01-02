package com.santiago43rus.rupoop

import android.Manifest
import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.view.OrientationEventListener
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.santiago43rus.rupoop.components.AppTopBar
import com.santiago43rus.rupoop.components.ContentSelectionDialog
import com.santiago43rus.rupoop.screen.*
import com.santiago43rus.rupoop.util.*
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import net.openid.appauth.AuthorizationResponse

@androidx.media3.common.util.UnstableApi
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RutubeApp(
    vm: AppViewModel,
    onThemeToggle: (String) -> Unit,
    deepLinkVideoUrl: String?,
    onDeepLinkConsumed: () -> Unit
) {
    val config = LocalConfiguration.current
    val tablet = TabletLayout.forWindow(config.smallestScreenWidthDp, config.screenWidthDp)
    CompositionLocalProvider(LocalTabletLayout provides tablet) {
        RutubeContent(vm, onThemeToggle, deepLinkVideoUrl, onDeepLinkConsumed)
    }
}

@androidx.media3.common.util.UnstableApi
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RutubeContent(
    vm: AppViewModel,
    onThemeToggle: (String) -> Unit,
    deepLinkVideoUrl: String?,
    onDeepLinkConsumed: () -> Unit
) {
    val config = LocalConfiguration.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(Unit) {
        var snackbarJob: kotlinx.coroutines.Job? = null
        vm.snackbarMessage.collect { message ->
            snackbarJob?.cancel()
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarJob = scope.launch {
                snackbarHostState.showSnackbar(message)
            }
        }
    }

    val authLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val response = AuthorizationResponse.fromIntent(result.data!!)
            response?.let { vm.processAuthResponse(it) }
        }
    }
    
    val context = LocalContext.current
    val isTablet = config.smallestScreenWidthDp >= 600
    val tablet = LocalTabletLayout.current
    val liveState = if (tablet != null) androidx.compose.foundation.lazy.grid.rememberLazyGridState() else null

    var isAutoRotateEnabled by remember { mutableStateOf(isAutoRotationEnabled(context)) }
    DisposableEffect(context) {
        val observer = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                isAutoRotateEnabled = isAutoRotationEnabled(context)
            }
        }
        try {
            context.contentResolver.registerContentObserver(
                android.provider.Settings.System.getUriFor(android.provider.Settings.System.ACCELEROMETER_ROTATION),
                false,
                observer
            )
        } catch (_: Exception) {}
        onDispose {
            try {
                context.contentResolver.unregisterContentObserver(observer)
            } catch (_: Exception) {}
        }
    }

    DisposableEffect(context, isTablet, isAutoRotateEnabled) {
        val listener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN || isTablet) return
                if (!isAutoRotateEnabled) return
                val isLandscapeOrientation = orientation in 60..120 || orientation in 240..300
                val isPortraitOrientation = orientation in 0..30 || orientation in 330..359

                if (isLandscapeOrientation) {
                    if (vm.playerState == PlayerState.FULL && !vm.isFullscreenVideo && !vm.isPortraitLocked) {
                        vm.toggleFullscreen(true, false)
                    }
                } else if (isPortraitOrientation) {
                    if (vm.isFullscreenVideo && !vm.isFullscreenTriggeredManually) {
                        vm.toggleFullscreen(false, false)
                    }
                }
            }
        }
        if (listener.canDetectOrientation()) {
            listener.enable()
        }
        onDispose {
            listener.disable()
        }
    }

    LaunchedEffect(vm.isFullscreenVideo, vm.isFullscreenTriggeredManually, vm.playerState, vm.isPortraitLocked, isTablet, isAutoRotateEnabled) {
        if (vm.isFullscreenVideo) {
            if (vm.isFullscreenTriggeredManually && !isTablet) {
                setScreenOrientation(context, ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
            } else if (isAutoRotateEnabled) {
                setScreenOrientation(context, ActivityInfo.SCREEN_ORIENTATION_SENSOR)
            } else {
                setScreenOrientation(context, ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
            }
            context.findActivity()?.let { hideSystemBars(it) }
        } else if (vm.isPortraitLocked && vm.playerState == PlayerState.FULL) {
            setScreenOrientation(context, ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT)
            context.findActivity()?.let { showSystemBars(it) }
        } else {
            if (isAutoRotateEnabled) {
                setScreenOrientation(context, ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED)
            } else {
                setScreenOrientation(context, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
            }
            context.findActivity()?.let { showSystemBars(it) }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ -> }

    val homeListState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val shortsListState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val subsListState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    val libListState = rememberLazyListState()

    val searchState = rememberTextFieldState(vm.searchQuery)

    // Sync searchState typing changes to ViewModel
    LaunchedEffect(searchState) {
        snapshotFlow { searchState.text.toString() }.collect { newText ->
            if (newText != vm.searchQuery) {
                vm.updateSearchQuery(newText)
            }
        }
    }

    // Sync external searchQuery changes to searchState
    LaunchedEffect(vm.searchQuery) {
        if (searchState.text.toString() != vm.searchQuery) {
            searchState.edit { replace(0, length, vm.searchQuery) }
        }
    }

    LaunchedEffect(searchState.text) {
        val newText = searchState.text.toString()
        if (newText != vm.searchQuery) {
            vm.updateSearchQuery(newText)
            vm.isSearchExpanded = true
        }
    }

    LaunchedEffect(vm.isPlaying, vm.currentVideo) {
        if (vm.isPlaying && vm.currentVideo != null) vm.startProgressSaving()
        else vm.stopProgressSaving()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && !vm.isBackgroundPlaybackEnabled) {
                vm.exoPlayer.pause()
                vm.isPlaying = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) permissions.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        val toRequest = permissions.filter {
            !com.santiago43rus.rupoop.util.PermissionUtils.isGranted(context, it) &&
                !com.santiago43rus.rupoop.util.PermissionUtils.wasAsked(context, it)
        }
        if (toRequest.isNotEmpty()) {
            toRequest.forEach { com.santiago43rus.rupoop.util.PermissionUtils.markAsked(context, it) }
            permissionLauncher.launch(toRequest.toTypedArray())
        }
    }

    LaunchedEffect(deepLinkVideoUrl) {
        if (deepLinkVideoUrl != null) {
            vm.handleDeepLink(deepLinkVideoUrl)
            onDeepLinkConsumed()
        }
    }

    LaunchedEffect(Unit) {
        vm.initializeApp()
        val currentVersion = BuildConfig.VERSION_CODE
        if (vm.settingsManager.lastNotifiedVersionCode < currentVersion) {
            vm.showTelegramChannelDialog = true
            vm.settingsManager.lastNotifiedVersionCode = currentVersion
        }
    }
    LaunchedEffect(vm.currentNav) {
        if (vm.currentNav == NavItem.SHORTS && vm.shortsVideos.isEmpty()) vm.loadShorts(false)
        if (vm.currentNav == NavItem.LIVE && vm.liveVideos.isEmpty()) vm.loadLiveStreams(false)
        if (vm.currentNav == NavItem.SUBSCRIPTIONS) vm.loadSubscriptions(false)
        if (vm.currentNav == NavItem.HOME && vm.homeVideos.isEmpty()) vm.loadHome(false)
    }

    BackHandler(
        enabled = vm.playerState != PlayerState.CLOSED || vm.isSearchExpanded || vm.isSearchVisible || vm.isAuthorVisible || vm.isSettingsVisible || vm.currentLibSub != LibrarySubScreen.NONE || vm.currentNav != NavItem.HOME
    ) {
        focusManager.clearFocus()
        vm.handleBack()
    }

    if (vm.showOnboarding) {
        ContentSelectionDialog(settingsManager = vm.settingsManager, registryManager = vm.registryManager, onDismiss = { vm.dismissOnboarding() })
    }

    if (vm.showOpenUrlDialog) {
        com.santiago43rus.rupoop.components.OpenUrlDialog(
            onDismiss = { vm.showOpenUrlDialog = false },
            onPlayUrl = { url ->
                vm.playVideo(com.santiago43rus.rupoop.data.SearchResult(videoUrl = url, title = "Загрузка..."))
            }
        )
    }

    if (vm.isInPipMode) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
            RutubePlayerContainer(vm = vm, padding = PaddingValues(0.dp))
        }
        return
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val sharedUiProgress = when (vm.playerState) {
            PlayerState.CLOSED, PlayerState.MINI -> 1f
            PlayerState.FULL -> vm.playerTransitionProgress.coerceIn(0f, 1f)
        }
        val isActuallyFullscreen = vm.isFullscreenVideo && (config.orientation == Configuration.ORIENTATION_LANDSCAPE || isTablet)

        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                if (tablet != null) {
                    Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
                } else RutubeBottomBar(
                    currentNav = vm.currentNav,
                    onNavChange = { vm.currentNav = it },
                    isSettingsVisible = vm.isSettingsVisible,
                    isSearchExpanded = vm.isSearchExpanded,
                    isSearchVisible = vm.isSearchVisible,
                    isAuthorVisible = vm.isAuthorVisible,
                    currentLibSub = vm.currentLibSub,
                    onResetOverlays = {
                        vm.isSettingsVisible = false
                        vm.isSearchExpanded = false
                        vm.clearCurrentSearchStack()
                        vm.isAuthorVisible = false
                        if (vm.currentNav == NavItem.LIBRARY) vm.currentLibSub = LibrarySubScreen.NONE
                    },
                    onScrollHome = { scope.launch { homeListState.animateScrollToItem(0) } },
                    onScrollShorts = { scope.launch { shortsListState.animateScrollToItem(0) } },
                    onScrollSubs = { scope.launch { subsListState.animateScrollToItem(0) } },
                    onScrollLib = { scope.launch { libListState.animateScrollToItem(0) } },
                    progress = sharedUiProgress,
                    isFullscreenVideo = isActuallyFullscreen
                )
            }
        ) { padding ->
            Box(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                if (tablet != null && !isActuallyFullscreen && sharedUiProgress > 0f) {
                    TabletRail(
                        current = vm.currentNav,
                        settings = vm.isSettingsVisible,
                        onSettings = {
                            focusManager.clearFocus()
                            vm.isSearchExpanded = false
                            vm.isHiddenVideosVisible = false
                            vm.isSettingsVisible = true
                        },
                        onSelect = { tab ->
                            focusManager.clearFocus()
                            val closingSettings = vm.isSettingsVisible
                            vm.isHiddenVideosVisible = false
                            vm.isSettingsVisible = false
                            if (vm.currentNav != tab) {
                                vm.currentNav = tab
                            } else if (!closingSettings) {
                                if (vm.isSearchExpanded || vm.isSearchVisible || vm.isAuthorVisible ||
                                    vm.currentLibSub != LibrarySubScreen.NONE
                                ) {
                                    vm.clearCurrentSearchStack()
                                    vm.isAuthorVisible = false
                                    vm.currentLibSub = LibrarySubScreen.NONE
                                } else scope.launch {
                                    when (tab) {
                                        NavItem.SHORTS -> shortsListState.animateScrollToItem(0)
                                        NavItem.HOME -> homeListState.animateScrollToItem(0)
                                        NavItem.LIVE -> liveState?.animateScrollToItem(0)
                                        NavItem.SUBSCRIPTIONS -> subsListState.animateScrollToItem(0)
                                        NavItem.LIBRARY -> libListState.animateScrollToItem(0)
                                    }
                                }
                            }
                        }
                    )
                }
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (tablet != null) Modifier.padding(start = TabletLayout.RAIL.dp) else Modifier)
                        .padding(bottom = if ((vm.playerState == PlayerState.FULL && isActuallyFullscreen) || vm.isSearchExpanded) 0.dp else padding.calculateBottomPadding())
                ) {
                    if (!isActuallyFullscreen && !vm.isHiddenVideosVisible) {
                        AppTopBar(vm = vm, searchState = searchState, focusManager = focusManager, authLauncher = authLauncher, onSearch = {
                            scope.launch { homeListState.scrollToItem(0) }
                        })
                    }
                    Box(modifier = Modifier.weight(1f).fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                        AnimatedContent(
                            targetState = vm.currentNav,
                            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(200)) },
                            label = "nav_animation"
                        ) { targetNav ->
                            when (targetNav) {
                                NavItem.HOME -> {
                                    MainFeedScreen(
                                        videos = vm.homeVideos, userRegistry = vm.userRegistry,
                                        isRefreshing = vm.isRefreshingHome, isLoadingMore = vm.isHomeLoadingMore,
                                        onRefresh = { vm.loadHome(false) }, onLoadMore = { vm.loadHome(true) },
                                        onVideoClick = { video, list -> vm.playVideo(video, list) },
                                        onAuthorClick = { vm.loadAuthorVideos(it, false) },
                                        onMoreClick = { video, action -> vm.handleVideoMoreAction(video, action) },
                                        listState = homeListState
                                    )
                                }
                                NavItem.SHORTS -> {
                                    ShortsFeedScreen(
                                        videos = vm.shortsVideos,
                                        isRefreshing = vm.isRefreshingShorts,
                                        isLoadingMore = vm.isShortsLoadingMore,
                                        onRefresh = { vm.loadShorts(false) },
                                        onLoadMore = { vm.loadShorts(true) },
                                        onVideoClick = { video, list -> vm.openShortsPlayer(video, list) },
                                        onAuthorClick = { vm.loadAuthorVideos(it, false) },
                                        onMoreClick = { video, action -> vm.handleVideoMoreAction(video, action) },
                                        listState = shortsListState
                                    )
                                }
                                NavItem.LIVE -> {
                                    MainFeedScreen(
                                        videos = vm.liveVideos, userRegistry = vm.userRegistry,
                                        listState = liveState ?: androidx.compose.foundation.lazy.grid.rememberLazyGridState(),
                                        isRefreshing = vm.isRefreshingLive, isLoadingMore = vm.isLiveLoadingMore,
                                        onRefresh = { vm.loadLiveStreams(false) }, onLoadMore = { vm.loadLiveStreams(true) },
                                        onVideoClick = { video, list -> vm.playVideo(video, list) },
                                        onAuthorClick = { vm.loadAuthorVideos(it, false) },
                                        onMoreClick = { video, action -> vm.handleVideoMoreAction(video, action) }
                                    )
                                }
                                NavItem.SUBSCRIPTIONS -> {
                                    SubscriptionsScreen(
                                        userRegistry = vm.userRegistry, subscriptionVideos = vm.subscriptionVideos,
                                        isRefreshing = vm.isRefreshingSubs, isLoadingMore = vm.isSubsLoadingMore, hasMoreVideos = vm.hasMoreSubsVideos,
                                        onRefresh = { vm.loadSubscriptions(false) }, onLoadMore = { vm.loadSubscriptions(true) },
                                        onVideoClick = { video, list -> vm.playVideo(video, list) },
                                        onAuthorClick = { vm.loadAuthorVideos(it, false) },
                                        onMoreClick = { video, action -> vm.handleVideoMoreAction(video, action) },
                                        listState = subsListState
                                    )
                                }
                                NavItem.LIBRARY -> LibraryContent(vm = vm, listState = libListState)
                            }
                        }

                        RutubeAppOverlays(
                            vm = vm,
                            onThemeToggle = onThemeToggle
                        )

                        SearchSuggestionsOverlay(
                            isSearchExpanded = vm.isSearchExpanded,
                            searchQuery = vm.searchQuery,
                            onSearchQueryChange = { vm.searchQuery = it },
                            searchSuggestions = vm.searchSuggestions,
                            searchHistory = vm.userRegistry.searchHistory,
                            onPerformSearch = {
                                focusManager.clearFocus()
                                vm.performSearch(it)
                                scope.launch { homeListState.scrollToItem(0) }
                            },
                            onRemoveSearchQuery = { query, fromGist -> vm.removeSearchQuery(query, fromGist) },
                            isGitHubAuthenticated = vm.isAuthenticated
                        )
                    }
                }

                RutubePlayerContainer(
                    vm = vm,
                    padding = padding
                )
            }
        }

        if (vm.isShortsPlayerOpen) {
            ShortsPlayerOverlay(
                vm = vm,
                onAuthorOpen = { author -> vm.loadAuthorVideos(author, false) }
            )
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    bottom = if (vm.isShortsPlayerOpen) 16.dp
                    else if (isActuallyFullscreen) 24.dp
                    else if (vm.playerState == PlayerState.FULL) 24.dp
                    else if (vm.playerState == PlayerState.MINI) 134.dp
                    else 74.dp
                )
                .padding(horizontal = if (isActuallyFullscreen) 24.dp else 16.dp)
                .then(if (!isActuallyFullscreen) Modifier.navigationBarsPadding() else Modifier),
            contentAlignment = if (isActuallyFullscreen) Alignment.BottomStart else Alignment.BottomCenter
        ) {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    modifier = Modifier.widthIn(max = 400.dp),
                    shape = RoundedCornerShape(12.dp),
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    actionColor = MaterialTheme.colorScheme.primary,
                    actionContentColor = MaterialTheme.colorScheme.primary,
                    dismissActionContentColor = MaterialTheme.colorScheme.onSurface,
                    snackbarData = data
                )
            }
        }
    }
}



