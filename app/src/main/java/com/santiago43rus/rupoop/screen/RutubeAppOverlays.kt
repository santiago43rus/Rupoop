package com.santiago43rus.rupoop.screen

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.santiago43rus.rupoop.*
import com.santiago43rus.rupoop.components.PlaylistSelectionDialog
import com.santiago43rus.rupoop.network.RetrofitClient
import com.santiago43rus.rupoop.parser.UniversalVideoParser
import com.santiago43rus.rupoop.util.HlsVariantPicker
import com.santiago43rus.rupoop.util.OverlayState
import com.santiago43rus.rupoop.util.extractId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@androidx.media3.common.util.UnstableApi
@Composable
fun RutubeAppOverlays(
    vm: AppViewModel,
    onThemeToggle: (String) -> Unit
) {
    // Overlays with animation
    for (overlay in vm.overlayOrder) {
        AnimatedVisibility(
            visible = overlay == OverlayState.SEARCH && vm.isSearchVisible,
            enter = fadeIn(tween(200)) + slideInVertically(tween(300)) { it / 4 },
            exit = fadeOut(tween(200)) + slideOutVertically(tween(200)) { it / 4 }
        ) {
            SearchOverlay(vm = vm)
        }
        AnimatedVisibility(
            visible = overlay == OverlayState.AUTHOR && vm.isAuthorVisible,
            enter = fadeIn(tween(200)) + slideInVertically(tween(300)) { it / 4 },
            exit = fadeOut(tween(200)) + slideOutVertically(tween(200)) { it / 4 }
        ) {
            AuthorScreen(
                author = vm.selectedAuthor, authorVideos = vm.authorVideos, userRegistry = vm.userRegistry,
                isRefreshing = vm.isRefreshingAuthor, isLoadingMore = vm.isAuthorLoadingMore, hasMoreVideos = vm.hasMoreAuthorVideos,
                onRefresh = { vm.selectedAuthor?.let { vm.loadAuthorVideos(it, false) } },
                onLoadMore = { vm.selectedAuthor?.let { vm.loadAuthorVideos(it, true) } },
                onVideoClick = { video, list, isPlaylist -> vm.playVideo(video, list, isPlaylist) },
                onAuthorClick = { vm.loadAuthorVideos(it, false) },
                onToggleSubscription = { author, fromGist ->
                    val isSubbed = vm.userRegistry.subscriptions.any { it.name.equals(author.name, ignoreCase = true) }
                    if (isSubbed) {
                        vm.unsubscribeAuthor(author, fromGist)
                    } else {
                        vm.toggleSubscription(author)
                    }
                },
                onMoreClick = { video, action -> vm.handleVideoMoreAction(video, action) },
                isGitHubAuthenticated = vm.isAuthenticated,
                currentSort = vm.authorSortOrder,
                onSortChange = { newSort ->
                    vm.authorSortOrder = newSort
                    vm.selectedAuthor?.let { vm.loadAuthorVideos(it, false) }
                },
                authorPlaylists = vm.authorPlaylists,
                isLoadingAuthorPlaylists = vm.isLoadingAuthorPlaylists,
                selectedChannelPlaylist = vm.selectedChannelPlaylist,
                channelPlaylistVideos = vm.channelPlaylistVideos,
                isLoadingChannelPlaylistVideos = vm.isLoadingChannelPlaylistVideos,
                isLoadingMoreChannelPlaylistVideos = vm.isLoadingMoreChannelPlaylistVideos,
                hasMoreChannelPlaylistVideos = vm.hasMoreChannelPlaylistVideos,
                savingChannelPlaylistId = vm.savingChannelPlaylistId,
                onOpenChannelPlaylist = { vm.openChannelPlaylist(it) },
                onCloseChannelPlaylist = { vm.closeChannelPlaylist() },
                onLoadMoreChannelPlaylistVideos = { vm.loadMoreChannelPlaylistVideos() },
                onSaveChannelPlaylist = { vm.saveChannelPlaylist(it) }
            )
        }
    }

    // Settings overlay
    AnimatedVisibility(
        visible = vm.isSettingsVisible,
        enter = fadeIn(tween(200)) + slideInVertically(tween(300)) { it / 4 },
        exit = fadeOut(tween(200)) + slideOutVertically(tween(200)) { it / 4 }
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            SettingsScreen(
                vm = vm,
                onThemeToggle = onThemeToggle,
                onShowHiddenVideos = { vm.isHiddenVideosVisible = true }
            )
        }
    }

    // Hidden and Disliked overlay
    AnimatedVisibility(
        visible = vm.isHiddenVideosVisible,
        enter = fadeIn(tween(200)) + slideInVertically(tween(300)) { it / 4 },
        exit = fadeOut(tween(200)) + slideOutVertically(tween(200)) { it / 4 }
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            HiddenVideosScreen(
                registryManager = vm.registryManager,
                onRegistryUpdate = { registry, fromGist -> vm.onRegistryUpdate(registry, fromGist) },
                isGitHubAuthenticated = vm.isAuthenticated,
                onDismiss = { vm.isHiddenVideosVisible = false }
            )
        }
    }

    // Playlist dialog
    vm.showPlaylistDialog?.let { video ->
        PlaylistSelectionDialog(
            playlists = vm.userRegistry.playlists,
            onDismiss = { vm.showPlaylistDialog = null },
            onPlaylistSelected = { name -> vm.addToPlaylist(name, video) },
            onCreateNew = { name -> vm.createPlaylistAndAdd(name, video) }
        )
    }

    // Download quality & audio track picker dialog
    vm.showDownloadDialog?.let { video ->
        var isLoadingOptions by remember(video.videoUrl) { mutableStateOf(true) }
        var resolvedStreamUrl by remember(video.videoUrl) { mutableStateOf<String?>(null) }
        var resolvedHeaders by remember(video.videoUrl) { mutableStateOf<Map<String, String>>(emptyMap()) }
        var availableHeights by remember(video.videoUrl) { mutableStateOf(listOf(1080, 720, 480, 360)) }
        var availableAudio by remember(video.videoUrl) { mutableStateOf<List<HlsVariantPicker.HlsAudioOption>>(emptyList()) }
        var selectedQuality by remember(video.videoUrl) { mutableStateOf(vm.settingsManager.downloadQuality.ifBlank { "1080" }) }
        var selectedAudioTrack by remember(video.videoUrl) { mutableStateOf<HlsVariantPicker.HlsAudioOption?>(null) }

        LaunchedEffect(video.videoUrl) {
            val rawUrl = video.videoUrl
            val isExternal = UniversalVideoParser.isHttpUrl(rawUrl) && !UniversalVideoParser.isRutubeUrl(rawUrl)
            withContext(Dispatchers.IO) {
                try {
                    val parsed = if (isExternal) {
                        UniversalVideoParser.parse(rawUrl, ageConfirmed = vm.settingsManager.ageVerified18Plus)
                    } else null
                    val stream = parsed?.streamUrl ?: run {
                        val id = UniversalVideoParser.extractRutubeId(rawUrl) ?: extractId(rawUrl)
                        if (!id.isNullOrBlank()) RetrofitClient.api.getVideoOptions(id).videoBalancer?.m3u8 else null
                    }
                    if (!stream.isNullOrBlank()) {
                        resolvedStreamUrl = stream
                        resolvedHeaders = parsed?.headers ?: emptyMap()
                        val heights = HlsVariantPicker.listVideoHeights(stream)
                        if (heights.isNotEmpty()) {
                            availableHeights = heights
                            if (selectedQuality.toIntOrNull() !in heights) {
                                selectedQuality = heights.first().toString()
                            }
                        }
                        availableAudio = HlsVariantPicker.listAudioRenditions(stream)
                        if (selectedAudioTrack == null && availableAudio.isNotEmpty()) {
                            selectedAudioTrack = availableAudio.firstOrNull {
                                it.language?.startsWith("ru", ignoreCase = true) == true
                            } ?: availableAudio.first()
                        }
                    }
                } catch (_: Exception) {
                } finally {
                    isLoadingOptions = false
                }
            }
        }

        AlertDialog(
            onDismissRequest = { vm.showDownloadDialog = null },
            title = { Text("Скачать видео") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (isLoadingOptions) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Text("Определение доступных качеств…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Text("Качество видео:", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        availableHeights.take(4).forEach { h ->
                            val qStr = h.toString()
                            FilterChip(
                                selected = selectedQuality == qStr,
                                onClick = { selectedQuality = qStr },
                                label = { Text("${h}p") }
                            )
                        }
                    }
                    if (availableAudio.size > 1) {
                        Text("Аудиодорожка:", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                        availableAudio.forEach { audioOpt ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { selectedAudioTrack = audioOpt }
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = selectedAudioTrack?.url == audioOpt.url,
                                    onClick = { selectedAudioTrack = audioOpt }
                                )
                                Text(audioOpt.label, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.startDownload(
                            video = video,
                            isAudio = false,
                            qualityOverride = selectedQuality,
                            streamUrlOverride = resolvedStreamUrl,
                            headersOverride = resolvedHeaders
                        )
                        vm.showDownloadDialog = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(50)
                ) {
                    Text("Видео ${selectedQuality}p", fontWeight = FontWeight.Medium)
                }
            },
            dismissButton = {
                Button(
                    onClick = {
                        vm.startDownload(
                            video = video,
                            isAudio = true,
                            qualityOverride = selectedQuality,
                            streamUrlOverride = selectedAudioTrack?.url ?: resolvedStreamUrl,
                            headersOverride = resolvedHeaders
                        )
                        vm.showDownloadDialog = null
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(50)
                ) {
                    Text("Аудио (M4A)", fontWeight = FontWeight.Medium)
                }
            }
        )
    }

    // Age restriction (18+) confirmation dialog
    vm.pendingAgeGateVideo?.let {
        AlertDialog(
            onDismissRequest = { vm.dismissAgeGate() },
            title = { Text("Контент 18+ (Для взрослых)") },
            text = {
                Text("Это видео имеет возрастное ограничение (18+). Подтвердите, что вам исполнилось 18 лет, чтобы продолжить просмотр.")
            },
            confirmButton = {
                Button(
                    onClick = { vm.confirmAgeGateAndPlay() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(50)
                ) {
                    Text("Мне есть 18", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { vm.dismissAgeGate() }) {
                    Text("Отмена")
                }
            }
        )
    }

    // Telegram Channel update notification dialog
    if (vm.showTelegramChannelDialog) {
        val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
        AlertDialog(
            onDismissRequest = { vm.showTelegramChannelDialog = false },
            title = {
                Text(
                    text = "Telegram-канал Rupoop",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Подписывайтесь на наш официальный Telegram-канал @rupoopapp!\n\nТам быстрее всего выходят свежие беты, хотфиксы, ответы на вопросы и оперативная обратная связь по работе приложения на ваших устройствах."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        vm.showTelegramChannelDialog = false
                        try {
                            uriHandler.openUri("https://t.me/rupoopapp")
                        } catch (_: Exception) {}
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(50)
                ) {
                    Text("Перейти в канал", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { vm.showTelegramChannelDialog = false }
                ) {
                    Text("Позже")
                }
            }
        )
    }
}
