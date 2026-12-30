package com.santiago43rus.rupoop.screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.santiago43rus.rupoop.components.DeleteConfirmationDialog
import com.santiago43rus.rupoop.components.VideoCardItem
import com.santiago43rus.rupoop.components.VideoCardShimmer
import com.santiago43rus.rupoop.data.Author
import com.santiago43rus.rupoop.data.ChannelPlaylist
import com.santiago43rus.rupoop.data.SearchResult
import com.santiago43rus.rupoop.data.UserRegistry
import com.santiago43rus.rupoop.util.extractId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthorScreen(
    author: Author?,
    authorVideos: List<SearchResult>,
    userRegistry: UserRegistry,
    isRefreshing: Boolean,
    isLoadingMore: Boolean,
    hasMoreVideos: Boolean,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onVideoClick: (SearchResult, List<SearchResult>, Boolean) -> Unit,
    onAuthorClick: (Author) -> Unit,
    onToggleSubscription: (Author, Boolean) -> Unit,
    onMoreClick: (SearchResult, String) -> Unit,
    isGitHubAuthenticated: Boolean = false,
    currentSort: String = "-publication_ts",
    onSortChange: (String) -> Unit = {},
    authorPlaylists: List<ChannelPlaylist> = emptyList(),
    isLoadingAuthorPlaylists: Boolean = false,
    selectedChannelPlaylist: ChannelPlaylist? = null,
    channelPlaylistVideos: List<SearchResult> = emptyList(),
    isLoadingChannelPlaylistVideos: Boolean = false,
    isLoadingMoreChannelPlaylistVideos: Boolean = false,
    hasMoreChannelPlaylistVideos: Boolean = false,
    savingChannelPlaylistId: Long? = null,
    onOpenChannelPlaylist: (ChannelPlaylist) -> Unit = {},
    onCloseChannelPlaylist: () -> Unit = {},
    onLoadMoreChannelPlaylistVideos: () -> Unit = {},
    onSaveChannelPlaylist: (ChannelPlaylist) -> Unit = {},
    listState: LazyGridState = rememberLazyGridState()
) {
    val config = LocalConfiguration.current
    val columns = when {
        config.screenWidthDp >= 900 -> 3
        config.screenWidthDp >= 600 -> 2
        else -> 1
    }

    var showUnsubDialog by remember { mutableStateOf(false) }
    var selectedTab by remember(author?.id, author?.name) { mutableIntStateOf(0) } // 0 = Видео, 1 = Плейлисты
    val sortOptions = remember {
        listOf(
            "-publication_ts" to "Сначала новые",
            "publication_ts" to "Сначала старые",
            "-hits" to "По просмотрам",
            "-duration" to "По длительности"
        )
    }

    LaunchedEffect(currentSort, author?.id, author?.name) {
        listState.scrollToItem(0)
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            state = rememberPullToRefreshState()
        ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = if (columns == 1) PaddingValues(bottom = 16.dp) else PaddingValues(12.dp),
                horizontalArrangement = if (columns == 1) Arrangement.spacedBy(0.dp) else Arrangement.spacedBy(16.dp),
                verticalArrangement = if (columns == 1) Arrangement.spacedBy(0.dp) else Arrangement.spacedBy(12.dp)
            ) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    author?.let { a ->
                        Column {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val isLordfilm = a.name.equals("Lordfilm", ignoreCase = true) || a.platform.equals("LORDFILM", ignoreCase = true)
                                if (isLordfilm) {
                                    com.santiago43rus.rupoop.components.LordfilmAvatarBadge(size = 48.dp)
                                } else {
                                    AsyncImage(
                                        model = a.avatarUrl ?: "", contentDescription = null,
                                        modifier = Modifier.size(48.dp).clip(CircleShape).background(Color.Gray)
                                    )
                                }
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    a.name, style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f)
                                )
                                val isSubbed = userRegistry.subscriptions.any { it.name.equals(a.name, ignoreCase = true) }
                                Button(
                                    onClick = {
                                        if (isSubbed) {
                                            showUnsubDialog = true
                                        } else {
                                            onToggleSubscription(a, false)
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isSubbed) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.onBackground,
                                        contentColor = if (isSubbed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.background
                                    ),
                                    border = if (!isSubbed) BorderStroke(1.dp, MaterialTheme.colorScheme.outline) else null,
                                    shape = RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Text(
                                        text = if (isSubbed) "Вы подписаны" else "Подписаться",
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            HorizontalDivider()
                        }
                    }
                }

                if (authorPlaylists.isNotEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FilterChip(
                                selected = selectedTab == 0,
                                onClick = {
                                    selectedTab = 0
                                    if (selectedChannelPlaylist != null) onCloseChannelPlaylist()
                                },
                                label = { Text("Видео") }
                            )
                            FilterChip(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                label = { Text("Плейлисты (${authorPlaylists.size})") }
                            )
                        }
                    }
                }

                if (selectedTab == 1 && authorPlaylists.isNotEmpty()) {
                    if (selectedChannelPlaylist == null) {
                        items(authorPlaylists, key = { it.id }) { pl ->
                            val sourceUrl = "https://rutube.ru/plst/${pl.id}/"
                            val isSaved = userRegistry.playlists.any {
                                it.sourceUrl == sourceUrl || it.name.equals(pl.title, ignoreCase = true)
                            }
                            val isSaving = savingChannelPlaylistId == pl.id

                            ChannelPlaylistCard(
                                playlist = pl,
                                isSaved = isSaved,
                                isSaving = isSaving,
                                onOpen = { onOpenChannelPlaylist(pl) },
                                onSave = { onSaveChannelPlaylist(pl) }
                            )
                        }
                    } else {
                        val sourceUrl = "https://rutube.ru/plst/${selectedChannelPlaylist.id}/"
                        val isSaved = userRegistry.playlists.any {
                            it.sourceUrl == sourceUrl || it.name.equals(selectedChannelPlaylist.title, ignoreCase = true)
                        }
                        val isSaving = savingChannelPlaylistId == selectedChannelPlaylist.id

                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconButton(onClick = onCloseChannelPlaylist) {
                                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "К плейлистам")
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = selectedChannelPlaylist.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${selectedChannelPlaylist.videosCount} видео",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = Color.Gray
                                        )
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    if (channelPlaylistVideos.isNotEmpty()) {
                                        IconButton(onClick = {
                                            onVideoClick(channelPlaylistVideos.first(), channelPlaylistVideos, true)
                                        }) {
                                            Icon(Icons.Default.PlayArrow, contentDescription = "Смотреть все")
                                        }
                                    }
                                    FilledTonalButton(
                                        onClick = { onSaveChannelPlaylist(selectedChannelPlaylist) },
                                        enabled = !isSaving,
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                        modifier = Modifier.height(34.dp)
                                    ) {
                                        if (isSaving) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        } else {
                                            Icon(
                                                imageVector = if (isSaved) Icons.Default.Check else Icons.AutoMirrored.Filled.PlaylistAdd,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text(if (isSaved) "Сохранено" else "Сохранить", fontSize = 12.sp)
                                        }
                                    }
                                }
                                HorizontalDivider(modifier = Modifier.padding(top = 6.dp))
                            }
                        }

                        if (isLoadingChannelPlaylistVideos && channelPlaylistVideos.isEmpty()) {
                            items(6) { VideoCardShimmer() }
                        } else {
                            itemsIndexed(channelPlaylistVideos, key = { _, v -> v.videoUrl }) { index, video ->
                                val history = userRegistry.watchHistory.find { extractId(video.videoUrl) == it.videoId }
                                VideoCardItem(
                                    video = video,
                                    history = history,
                                    onClick = { onVideoClick(video, channelPlaylistVideos, true) },
                                    onAuthorClick = onAuthorClick,
                                    onMoreClick = { action -> onMoreClick(video, action) }
                                )
                                if (index == channelPlaylistVideos.lastIndex && !isLoadingMoreChannelPlaylistVideos && hasMoreChannelPlaylistVideos) {
                                    LaunchedEffect(video.videoUrl) { onLoadMoreChannelPlaylistVideos() }
                                }
                            }
                            if (isLoadingMoreChannelPlaylistVideos) {
                                item(span = { GridItemSpan(maxLineSpan) }) {
                                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(color = Color.Red)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    if (authorVideos.isEmpty()) {
                        if (isRefreshing) {
                            items(6) { VideoCardShimmer() }
                        } else {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                com.santiago43rus.rupoop.components.ErrorPlaceholderView(
                                    modifier = Modifier.fillMaxWidth().padding(top = 40.dp),
                                    title = "Не удалось загрузить",
                                    message = "Проверьте подключение к сети и повторите попытку",
                                    onRetry = onRefresh
                                )
                            }
                        }
                    } else {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            androidx.compose.foundation.lazy.LazyRow(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(sortOptions.size) { idx ->
                                    val (value, label) = sortOptions[idx]
                                    FilterChip(
                                        selected = currentSort == value,
                                        onClick = {
                                            if (currentSort != value) onSortChange(value)
                                        },
                                        label = { Text(label, fontSize = 12.sp) }
                                    )
                                }
                            }
                        }
                        itemsIndexed(authorVideos) { index, video ->
                            val history = userRegistry.watchHistory.find { extractId(video.videoUrl) == it.videoId }
                            VideoCardItem(
                                video = video, history = history,
                                onClick = { onVideoClick(video, authorVideos, false) },
                                onAuthorClick = onAuthorClick,
                                onMoreClick = { action -> onMoreClick(video, action) }
                            )
                            if (index == authorVideos.lastIndex && !isLoadingMore && hasMoreVideos) {
                                LaunchedEffect(video.videoUrl) { onLoadMore() }
                            }
                        }
                        if (isLoadingMore) {
                            item(span = { GridItemSpan(maxLineSpan) }) {
                                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = Color.Red)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showUnsubDialog && author != null) {
        DeleteConfirmationDialog(
            title = "Отписаться от автора",
            message = "Вы уверены, что хотите отписаться от «${author.name}»?",
            showGistCheckbox = isGitHubAuthenticated,
            confirmButtonText = "Отписаться",
            onConfirm = { deleteFromGist ->
                onToggleSubscription(author, deleteFromGist)
                showUnsubDialog = false
            },
            onDismiss = { showUnsubDialog = false }
        )
    }
}

@Composable
private fun ChannelPlaylistCard(
    playlist: ChannelPlaylist,
    isSaved: Boolean,
    isSaving: Boolean,
    onOpen: () -> Unit,
    onSave: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpen() }
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(10.dp))
                .background(Color.DarkGray)
        ) {
            AsyncImage(
                model = playlist.thumbnailUrl ?: "",
                contentDescription = playlist.title,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop
            )
            Surface(
                color = Color.Black.copy(alpha = 0.78f),
                shape = RoundedCornerShape(6.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.PlaylistPlay,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = "${playlist.videosCount} видео",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(8.dp))
            FilledTonalIconButton(
                onClick = onSave,
                enabled = !isSaving,
                modifier = Modifier.size(36.dp)
            ) {
                if (isSaving) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        imageVector = if (isSaved) Icons.Default.Check else Icons.AutoMirrored.Filled.PlaylistAdd,
                        contentDescription = if (isSaved) "Удалить из сохранённых" else "Сохранить в ваши плейлисты",
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}
