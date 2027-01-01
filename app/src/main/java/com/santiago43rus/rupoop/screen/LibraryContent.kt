package com.santiago43rus.rupoop.screen

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.santiago43rus.rupoop.AppViewModel
import com.santiago43rus.rupoop.*
import com.santiago43rus.rupoop.components.*
import com.santiago43rus.rupoop.data.*
import com.santiago43rus.rupoop.service.DownloadService
import com.santiago43rus.rupoop.util.LibrarySubScreen
import com.santiago43rus.rupoop.util.extractId
import java.io.File

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun LibraryContent(vm: AppViewModel, listState: LazyListState) {
    var pendingDeleteAction by remember { mutableStateOf<((deleteFromGist: Boolean) -> Unit)?>(null) }
    var deleteDialogTitle by remember { mutableStateOf("") }
    var deleteDialogMessage by remember { mutableStateOf("") }
    var deleteDialogShowGist by remember { mutableStateOf(false) }

    var pendingDeleteVideoId by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val deleteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            pendingDeleteVideoId?.let { videoId ->
                vm.downloadTracker.removeDownload(videoId)
            }
        }
        pendingDeleteVideoId = null
    }

    when (vm.currentLibSub) {
        LibrarySubScreen.NONE -> {
            LibraryScreen(
                vm.userRegistry,
                onVideoClick = { item ->
                    vm.playVideo(
                        SearchResult(videoUrl = item.videoUrl, title = item.title ?: "", thumbnailUrl = item.thumbnailUrl, author = Author(id = item.authorId, name = item.authorName ?: "", avatarUrl = item.authorAvatarUrl)),
                        null
                    )
                },
                onAuthorClick = { vm.loadAuthorVideos(it, false) },
                onMoreClick = { item, action ->
                    val video = SearchResult(videoUrl = item.videoUrl, title = item.title ?: "", thumbnailUrl = item.thumbnailUrl, author = Author(id = item.authorId, name = item.authorName ?: "", avatarUrl = item.authorAvatarUrl))
                    when (action) {
                        "remove" -> {
                            deleteDialogTitle = "Удалить из истории"
                            deleteDialogMessage = "Вы уверены, что хотите удалить это видео из истории просмотров?"
                            deleteDialogShowGist = vm.isAuthenticated
                            pendingDeleteAction = { fromGist -> vm.removeFromHistory(item.videoId, fromGist) }
                        }
                        "share" -> vm.shareVideo(video)
                        "download" -> vm.showDownloadDialog = video
                        "later" -> vm.toggleWatchLater(video)
                        "playlist" -> vm.showPlaylistDialog = video
                    }
                },
                onActionClick = { action ->
                    when (action) {
                        "liked" -> vm.currentLibSub = LibrarySubScreen.LIKED
                        "later" -> vm.currentLibSub = LibrarySubScreen.WATCH_LATER
                        "playlists" -> vm.currentLibSub = LibrarySubScreen.PLAYLISTS
                        "history" -> vm.currentLibSub = LibrarySubScreen.HISTORY
                        "downloads" -> vm.currentLibSub = LibrarySubScreen.DOWNLOADS
                    }
                },
                listState = listState
            )
        }
        LibrarySubScreen.HISTORY -> {
            val config = LocalConfiguration.current
            val columns = when {
                config.screenWidthDp >= 900 -> 3
                config.screenWidthDp >= 600 -> 2
                else -> 1
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = if (columns == 1) androidx.compose.foundation.layout.PaddingValues(bottom = 16.dp) else androidx.compose.foundation.layout.PaddingValues(12.dp),
                horizontalArrangement = if (columns == 1) androidx.compose.foundation.layout.Arrangement.spacedBy(0.dp) else androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
                verticalArrangement = if (columns == 1) androidx.compose.foundation.layout.Arrangement.spacedBy(0.dp) else androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)
            ) {
                items(vm.userRegistry.watchHistory) { item ->
                    val video = SearchResult(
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
                    VideoCardItem(
                        video = video, history = item,
                        onClick = { vm.playVideo(video, null, false) },
                        onAuthorClick = { vm.loadAuthorVideos(it, false) },
                        onMoreClick = { action ->
                            when (action) {
                                "remove" -> {
                                    deleteDialogTitle = "Удалить из истории"
                                    deleteDialogMessage = "Вы уверены, что хотите удалить это видео из истории просмотров?"
                                    deleteDialogShowGist = vm.isAuthenticated
                                    pendingDeleteAction = { fromGist -> vm.removeFromHistory(item.videoId, fromGist) }
                                }
                            }
                        },
                        isEditMode = true,
                        isEditOnlyMode = true
                    )
                }
            }
        }
        LibrarySubScreen.LIKED -> VideoListScreen(vm.userRegistry.likedVideos, { v -> vm.playVideo(v, vm.userRegistry.likedVideos, true) }, { vm.loadAuthorVideos(it, false) }, { vm.shareVideo(it) }, { video ->
            deleteDialogTitle = "Удалить из понравившихся"
            deleteDialogMessage = "Вы уверены, что хотите удалить это видео из списка понравившихся?"
            deleteDialogShowGist = vm.isAuthenticated
            pendingDeleteAction = { fromGist -> vm.removeFromLiked(video, fromGist) }
        }, { vm.showDownloadDialog = it })
        LibrarySubScreen.WATCH_LATER -> VideoListScreen(vm.userRegistry.watchLater, { v -> vm.playVideo(v, vm.userRegistry.watchLater, true) }, { vm.loadAuthorVideos(it, false) }, { vm.shareVideo(it) }, { video ->
            deleteDialogTitle = "Удалить из \"Смотреть позже\""
            deleteDialogMessage = "Вы уверены, что хотите удалить это видео из списка \"Смотреть позже\"?"
            deleteDialogShowGist = vm.isAuthenticated
            pendingDeleteAction = { fromGist -> vm.removeFromWatchLater(video, fromGist) }
        }, { vm.showDownloadDialog = it })
        LibrarySubScreen.PLAYLISTS -> {
            var renamingPlaylist by remember { mutableStateOf<Playlist?>(null) }

            if (vm.userRegistry.playlists.isEmpty()) {
                EmptyPlaceholderView(
                    modifier = Modifier.fillMaxSize(),
                    title = "Плейлистов пока нет",
                    message = "Добавляйте видео или сохраняйте плейлисты с каналов"
                )
            } else {
                LazyColumn(Modifier.fillMaxSize()) {
                    items(vm.userRegistry.playlists, key = { it.id }) { playlist ->
                        PlaylistLibraryRow(
                            playlist = playlist,
                            onClick = {
                                vm.selectedPlaylist = playlist
                                vm.currentLibSub = LibrarySubScreen.PLAYLIST_DETAIL
                            },
                            onRename = { renamingPlaylist = playlist },
                            onShare = { vm.sharePlaylist(playlist) },
                            onDelete = {
                                deleteDialogTitle = "Удалить плейлист"
                                deleteDialogMessage = "Вы уверены, что хотите удалить плейлист \"${playlist.name}\"?"
                                deleteDialogShowGist = vm.isAuthenticated
                                pendingDeleteAction = { fromGist -> vm.deletePlaylist(playlist.id, fromGist) }
                            }
                        )
                    }
                }
            }

            renamingPlaylist?.let { target ->
                RenamePlaylistDialog(
                    currentName = target.name,
                    onDismiss = { renamingPlaylist = null },
                    onConfirm = { newName ->
                        vm.renamePlaylist(target.id, newName)
                        renamingPlaylist = null
                    }
                )
            }
        }
        LibrarySubScreen.PLAYLIST_DETAIL -> {
            val activePlaylist = vm.userRegistry.playlists.find { it.id == vm.selectedPlaylist?.id } ?: vm.selectedPlaylist
            PlaylistDetailScreen(
                videos = activePlaylist?.videos ?: emptyList(),
                onVideoClick = { v -> vm.playVideo(v, activePlaylist?.videos, true) },
                onAuthorClick = { vm.loadAuthorVideos(it, false) },
                onRemove = { video ->
                    deleteDialogTitle = "Удалить из плейлиста"
                    deleteDialogMessage = "Вы уверены, что хотите удалить это видео из плейлиста?"
                    deleteDialogShowGist = vm.isAuthenticated
                    pendingDeleteAction = { fromGist -> activePlaylist?.let { vm.removeFromPlaylist(it.id, video.videoUrl, fromGist) } }
                },
                onSort = { mode ->
                    activePlaylist?.let { vm.sortPlaylist(it.id, mode) }
                },
                onMoveVideo = { fromIdx, toIdx ->
                    activePlaylist?.let { vm.movePlaylistVideo(it.id, fromIdx, toIdx) }
                }
            )
        }
        LibrarySubScreen.DOWNLOADS -> {
            val downloads by vm.downloadTracker.downloads.collectAsState()
            LaunchedEffect(Unit) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    vm.downloadTracker.indexSavedFiles()
                }
            }
            DownloadsScreen(
                downloads = downloads,
                onPause = { videoId ->
                    val intent = Intent(vm.getApplication(), DownloadService::class.java).apply {
                        action = "PAUSE"
                        putExtra("VIDEO_ID", videoId)
                    }
                    vm.getApplication<Application>().startService(intent)
                },
                onResume = { videoId ->
                    val intent = Intent(vm.getApplication(), DownloadService::class.java).apply {
                        action = "RESUME"
                        putExtra("VIDEO_ID", videoId)
                    }
                    vm.getApplication<Application>().startService(intent)
                },
                onCancel = { videoId ->
                    val intent = Intent(vm.getApplication(), DownloadService::class.java).apply {
                        action = "CANCEL"
                        putExtra("VIDEO_ID", videoId)
                    }
                    vm.getApplication<Application>().startService(intent)
                },
                onDelete = { videoId ->
                    deleteDialogTitle = "Удалить загрузку"
                    deleteDialogMessage = "Вы уверены, что хотите удалить этот файл с устройства?"
                    deleteDialogShowGist = false
                    pendingDeleteAction = { _ ->
                        val item = downloads.find { it.videoId == videoId }
                        val isActiveOrPaused = item?.status == DownloadStatus.DOWNLOADING || item?.status == DownloadStatus.PAUSED

                        if (isActiveOrPaused) {
                            val intent = Intent(vm.getApplication(), DownloadService::class.java).apply {
                                action = "CANCEL"
                                putExtra("VIDEO_ID", videoId)
                            }
                            vm.getApplication<Application>().startService(intent)
                            vm.downloadTracker.removeDownload(videoId)
                        } else {
                            val path = item?.filePath
                            if (path.isNullOrBlank()) {
                                vm.downloadTracker.removeDownload(videoId)
                            } else {
                                val file = File(path)
                                if (!file.exists()) {
                                    vm.downloadTracker.removeDownload(videoId)
                                } else {
                                    var deleted = false
                                    try {
                                        if (file.delete()) {
                                            deleted = true
                                        }
                                    } catch (_: Exception) {}

                                    if (deleted) {
                                        vm.downloadTracker.removeDownload(videoId)
                                    } else {
                                        val uri = vm.downloadTracker.getUriFromFilePath(context, path)
                                        if (uri != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                            val pi = MediaStore.createDeleteRequest(context.contentResolver, listOf(uri))
                                            pendingDeleteVideoId = videoId
                                            deleteLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(pi.intentSender).build())
                                        } else {
                                            vm.downloadTracker.deleteFile(path)
                                            vm.downloadTracker.removeDownload(videoId)
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                onRetry = { videoId ->
                    val item = downloads.find { it.videoId == videoId }
                    if (item != null) {
                        val hasPartialFile = item.filePath?.let { File(it).let { f -> f.exists() && f.length() > 0L } } == true
                        if (hasPartialFile || item.downloadedSegments > 0) {
                            val intent = Intent(vm.getApplication(), DownloadService::class.java).apply {
                                action = "RESUME"
                                putExtra("VIDEO_ID", videoId)
                            }
                            vm.getApplication<Application>().startService(intent)
                        } else {
                            val realId = videoId.substringBefore("___")
                            val retryUrl = item.sourceUrl?.takeIf { it.isNotBlank() } ?: "https://rutube.ru/video/$realId/"
                            val video = SearchResult(videoUrl = retryUrl, title = item.title, thumbnailUrl = item.thumbnailUrl)
                            val isAudio = item.filePath?.endsWith(".mp3") == true || item.filePath?.endsWith(".m4a") == true
                            vm.startDownload(video, isAudio, qualityOverride = item.quality.ifBlank { null }, headersOverride = item.headers)
                        }
                    }
                },
                onPlay = { item ->
                    item.filePath?.let { path ->
                        val file = File(path)
                        if (file.exists()) {
                            val list = downloads.map { SearchResult(videoUrl = it.filePath ?: "", title = it.title, thumbnailUrl = it.thumbnailUrl) }
                            vm.playLocalFile(path, item.title, list, true)
                        }
                    }
                },
                onPermissionGranted = {
                    vm.downloadTracker.indexSavedFiles()
                }
            )
        }
    }

    if (pendingDeleteAction != null) {
        DeleteConfirmationDialog(
            title = deleteDialogTitle,
            message = deleteDialogMessage,
            showGistCheckbox = deleteDialogShowGist,
            onConfirm = { deleteFromGist ->
                pendingDeleteAction?.invoke(deleteFromGist)
                pendingDeleteAction = null
            },
            onDismiss = {
                pendingDeleteAction = null
            }
        )
    }
}
