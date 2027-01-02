package com.santiago43rus.rupoop.components

import androidx.compose.foundation.background
import com.santiago43rus.rupoop.screen.LocalTabletLayout
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.santiago43rus.rupoop.data.*
import com.santiago43rus.rupoop.util.formatDuration

@Composable
fun LibraryScreen(
    registry: UserRegistry,
    onVideoClick: (WatchHistoryItem) -> Unit,
    onAuthorClick: (Author) -> Unit,
    onMoreClick: (WatchHistoryItem, String) -> Unit,
    onActionClick: (String) -> Unit,
    listState: LazyListState = rememberLazyListState()
) {
    val tablet = LocalTabletLayout.current != null
    val listModifier = if (tablet) Modifier.fillMaxSize().wrapContentWidth().widthIn(max = 1080.dp)
                       else Modifier
    LazyColumn(listModifier.fillMaxSize(), state = listState) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LibraryHeader(Icons.Default.History, "История")
                Spacer(Modifier.weight(1f))
                Text("Все", color = Color.Red, modifier = Modifier.clickable { onActionClick("history") })
            }
            LazyRow(
                Modifier.fillMaxWidth().height(if (tablet) 212.dp else 160.dp),
                contentPadding = PaddingValues(horizontal = 12.dp)
            ) {
                items(registry.watchHistory.take(10)) { item ->
                    var showMenu by remember { mutableStateOf(false) }

                    val localThumbnailBitmap = remember(item.videoUrl) {
                        mutableStateOf<android.graphics.Bitmap?>(null)
                    }
                    LaunchedEffect(item.videoUrl) {
                        val isLocal = item.videoUrl.isNotEmpty() && !item.videoUrl.startsWith("http")
                        if (isLocal && item.thumbnailUrl == null && item.videoUrl.endsWith(".mp4")) {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                val retriever = android.media.MediaMetadataRetriever()
                                try {
                                    retriever.setDataSource(item.videoUrl)
                                    val bmp = retriever.getFrameAtTime(0, android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                                    localThumbnailBitmap.value = bmp
                                } catch (_: Exception) {
                                } finally {
                                    try { retriever.release() } catch (_: Exception) {}
                                }
                            }
                        }
                    }

                    Column(Modifier.width(if (tablet) 248.dp else 160.dp).padding(end = 8.dp)) {
                        Box(Modifier.fillMaxWidth().height(if (tablet) 135.dp else 90.dp).clickable { onVideoClick(item) }) {
                            AsyncImage(
                                model = item.thumbnailUrl ?: localThumbnailBitmap.value ?: item.videoUrl, contentDescription = null,
                                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                                contentScale = ContentScale.Crop
                            )
                            if (item.totalDuration > 0) {
                                LinearProgressIndicator(
                                    progress = { item.progress.toFloat() / item.totalDuration },
                                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp).padding(horizontal = 4.dp),
                                    color = Color.Red, trackColor = Color.Gray.copy(alpha = 0.5f)
                                )
                                Surface(
                                    color = Color.Black.copy(alpha = 0.8f), shape = RoundedCornerShape(4.dp),
                                    modifier = Modifier.align(Alignment.BottomEnd).padding(bottom = 4.dp, end = 4.dp)
                                ) {
                                    Text(
                                        text = formatDuration(item.totalDuration / 1000),
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        val videoUrlLower = item.videoUrl.lowercase()
                        val isLordfilm = videoUrlLower.contains("lordfilm") || videoUrlLower.contains("lordserials")
                        val isOk = videoUrlLower.contains("ok.ru") || videoUrlLower.contains("odnoklassniki.ru")
                        val isChannelClickable = !isLordfilm && !isOk
                        val authorToNavigate = if (isLordfilm) {
                            Author(name = "Lordfilm", platform = "LORDFILM")
                        } else {
                            val platform = when {
                                isOk -> "OK"
                                videoUrlLower.contains("vk.com") || videoUrlLower.contains("vkvideo.ru") || videoUrlLower.contains("vk.ru") -> "VK"
                                else -> "RUTUBE"
                            }
                            Author(id = item.authorId, name = item.authorName ?: platform, avatarUrl = item.authorAvatarUrl, platform = platform)
                        }
                        Row(verticalAlignment = Alignment.Top) {
                            if (isLordfilm) {
                                LordfilmAvatarBadge(size = 24.dp)
                            } else {
                                val fallbackAvatar = if (isOk) "https://ok.ru/favicon.ico"
                                    else "https://rutube.ru/static/img/default-avatar.png"
                                AsyncImage(
                                    model = item.authorAvatarUrl ?: fallbackAvatar,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(Color.Gray)
                                        .then(if (isChannelClickable) Modifier.clickable { onAuthorClick(authorToNavigate) } else Modifier),
                                    contentScale = ContentScale.Crop,
                                    fallback = androidx.compose.ui.res.painterResource(id = android.R.drawable.ic_menu_info_details),
                                    error = androidx.compose.ui.res.painterResource(id = android.R.drawable.ic_menu_info_details)
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f).clickable { onVideoClick(item) }) {
                                Text(
                                    item.title ?: "", maxLines = 2, style = MaterialTheme.typography.bodySmall,
                                    overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    if (isLordfilm) "Lordfilm" else (item.authorName ?: ""),
                                    style = MaterialTheme.typography.labelSmall, color = Color.Gray,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Box {
                                IconButton(onClick = { showMenu = true }, modifier = Modifier.size(20.dp)) {
                                    Icon(Icons.Default.MoreVert, null, tint = Color.Gray)
                                }
                                DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                                    val isLocal = item.videoUrl.isNotEmpty() && !item.videoUrl.startsWith("http")
                                    DropdownMenuItem(text = { Text("Удалить из истории") }, onClick = { showMenu = false; onMoreClick(item, "remove") }, leadingIcon = { Icon(Icons.Default.Delete, null) })
                                    if (!isLocal) {
                                        DropdownMenuItem(text = { Text("Смотреть позже") }, onClick = { showMenu = false; onMoreClick(item, "later") }, leadingIcon = { Icon(Icons.Default.Schedule, null) })
                                        DropdownMenuItem(text = { Text("В плейлист") }, onClick = { showMenu = false; onMoreClick(item, "playlist") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.PlaylistAdd, null) })
                                        if (!isLordfilm) {
                                            DropdownMenuItem(text = { Text("Скачать") }, onClick = { showMenu = false; onMoreClick(item, "download") }, leadingIcon = { Icon(Icons.Default.Download, null) })
                                        }
                                        DropdownMenuItem(text = { Text("Поделиться") }, onClick = { showMenu = false; onMoreClick(item, "share") }, leadingIcon = { Icon(Icons.Default.Share, null) })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            LibraryRow(Icons.Default.ThumbUp, "Ваши лайки", registry.likedVideos.size.toString()) { onActionClick("liked") }
            LibraryRow(Icons.Default.Schedule, "Смотреть позже", registry.watchLater.size.toString()) { onActionClick("later") }
            LibraryRow(Icons.AutoMirrored.Filled.PlaylistPlay, "Ваши плейлисты", registry.playlists.size.toString()) { onActionClick("playlists") }
            LibraryRow(Icons.Default.Download, "Загрузки", "") { onActionClick("downloads") }
        }
    }
}

@Composable
fun LibraryHeader(icon: ImageVector, title: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null); Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun LibraryRow(icon: ImageVector, title: String, count: String, onAction: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 8.dp, horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(16.dp))
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(8.dp))
        Text(count, color = Color.Gray, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.width(8.dp))
        if (onAction != null) {
            Icon(
                Icons.Default.Delete,
                null,
                tint = Color.Gray,
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .clickable { onAction() }
                    .padding(2.dp)
            )
        } else {
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight,
                null,
                tint = Color.Gray,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}

@Composable
fun PlaylistLibraryRow(
    playlist: Playlist,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }

    Row(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 10.dp, horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.AutoMirrored.Filled.PlaylistPlay, null, modifier = Modifier.size(26.dp))
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = playlist.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${playlist.videos.size} видео",
                style = MaterialTheme.typography.labelSmall,
                color = Color.Gray
            )
        }
        Spacer(Modifier.width(8.dp))
        Box {
            IconButton(
                onClick = { showMenu = true },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = "Меню плейлиста",
                    tint = Color.Gray
                )
            }
            DropdownMenu(
                expanded = showMenu,
                onDismissRequest = { showMenu = false }
            ) {
                DropdownMenuItem(
                    text = { Text("Переименовать") },
                    leadingIcon = { Icon(Icons.Default.Edit, null) },
                    onClick = {
                        showMenu = false
                        onRename()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Поделиться") },
                    leadingIcon = { Icon(Icons.Default.Share, null) },
                    onClick = {
                        showMenu = false
                        onShare()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Удалить") },
                    leadingIcon = { Icon(Icons.Default.Delete, null) },
                    onClick = {
                        showMenu = false
                        onDelete()
                    }
                )
            }
        }
    }
}
