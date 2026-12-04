package com.santiago43rus.rupoop.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.compose.AsyncImage
import com.santiago43rus.rupoop.data.Author
import com.santiago43rus.rupoop.data.SearchResult
import com.santiago43rus.rupoop.util.PlaylistSortMode

@Composable
fun VideoListScreen(
    videos: List<SearchResult>,
    onVideoClick: (SearchResult) -> Unit,
    onAuthorClick: (Author) -> Unit,
    onShare: (SearchResult) -> Unit,
    onRemove: (SearchResult) -> Unit,
    onDownload: (SearchResult) -> Unit
) {
    if (videos.isEmpty()) {
        EmptyPlaceholderView(
            modifier = Modifier.fillMaxSize(),
            title = "Список пуст",
            message = "В этом разделе пока нет добавленных видео"
        )
    } else {
        val config = LocalConfiguration.current
        val columns = when {
            config.screenWidthDp >= 900 -> 3
            config.screenWidthDp >= 600 -> 2
            else -> 1
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxSize(),
            contentPadding = if (columns == 1) PaddingValues(bottom = 16.dp) else PaddingValues(12.dp),
            horizontalArrangement = if (columns == 1) Arrangement.spacedBy(0.dp) else Arrangement.spacedBy(16.dp),
            verticalArrangement = if (columns == 1) Arrangement.spacedBy(0.dp) else Arrangement.spacedBy(12.dp)
        ) {
            items(videos) { video ->
                VideoCardItem(
                    video = video, history = null,
                    onClick = { onVideoClick(video) },
                    onAuthorClick = onAuthorClick,
                    onMoreClick = { action ->
                        when (action) {
                            "remove" -> onRemove(video)
                        }
                    },
                    isEditMode = true,
                    isEditOnlyMode = true
                )
            }
        }
    }
}

@Composable
fun PlaylistDetailScreen(
    videos: List<SearchResult>,
    onVideoClick: (SearchResult) -> Unit,
    onAuthorClick: (Author) -> Unit,
    onRemove: (SearchResult) -> Unit,
    onSort: (PlaylistSortMode) -> Unit,
    onMoveVideo: (fromIndex: Int, toIndex: Int) -> Unit
) {
    if (videos.isEmpty()) {
        EmptyPlaceholderView(
            modifier = Modifier.fillMaxSize(),
            title = "Плейлист пуст",
            message = "В этом плейлисте пока нет добавленных видео"
        )
        return
    }

    var isReorderMode by remember { mutableStateOf(false) }
    var showSortMenu by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize()) {
        // Action / Sort / Reorder toolbar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalButton(
                onClick = { videos.firstOrNull()?.let(onVideoClick) },
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp)
            ) {
                Icon(Icons.Default.PlayArrow, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Смотреть", fontSize = 13.sp)
            }

            Box {
                OutlinedButton(
                    onClick = { showSortMenu = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(34.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Sort, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Сортировка", fontSize = 13.sp)
                }
                DropdownMenu(
                    expanded = showSortMenu,
                    onDismissRequest = { showSortMenu = false }
                ) {
                    PlaylistSortMode.entries.forEach { mode ->
                        DropdownMenuItem(
                            text = { Text(mode.label) },
                            onClick = {
                                showSortMenu = false
                                onSort(mode)
                            }
                        )
                    }
                }
            }

            FilterChip(
                selected = isReorderMode,
                onClick = { isReorderMode = !isReorderMode },
                label = { Text("Порядок", fontSize = 13.sp) },
                leadingIcon = {
                    Icon(
                        imageVector = if (isReorderMode) Icons.Default.Done else Icons.Default.SwapVert,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                modifier = Modifier.height(34.dp)
            )
        }

        if (isReorderMode) {
            var draggedIndex by remember { mutableStateOf<Int?>(null) }
            var dragOffsetY by remember { mutableFloatStateOf(0f) }
            var rowHeightPx by remember { mutableIntStateOf(0) }
            val currentVideos by rememberUpdatedState(videos)

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                itemsIndexed(videos, key = { _, item -> item.videoUrl }) { index, video ->
                    val isDragging = draggedIndex == index
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex(if (isDragging) 1f else 0f)
                            .graphicsLayer {
                                translationY = if (isDragging) dragOffsetY else 0f
                                scaleX = if (isDragging) 1.02f else 1f
                                scaleY = if (isDragging) 1.02f else 1f
                            }
                            .background(
                                if (isDragging) MaterialTheme.colorScheme.surfaceVariant
                                else MaterialTheme.colorScheme.background
                            )
                            .onSizeChanged { if (it.height > 0) rowHeightPx = it.height }
                            .clickable { onVideoClick(video) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f),
                            modifier = Modifier.width(26.dp)
                        )
                        AsyncImage(
                            model = video.thumbnailUrl,
                            contentDescription = null,
                            modifier = Modifier
                                .size(width = 88.dp, height = 50.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.DarkGray),
                            contentScale = ContentScale.Crop
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = video.title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            video.author?.name?.takeIf { it.isNotBlank() }?.let { authorName ->
                                Text(
                                    text = authorName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.Gray,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        IconButton(
                            onClick = { if (index > 0) onMoveVideo(index, index - 1) },
                            enabled = index > 0,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.KeyboardArrowUp, "Вверх", modifier = Modifier.size(20.dp))
                        }
                        IconButton(
                            onClick = { if (index < videos.lastIndex) onMoveVideo(index, index + 1) },
                            enabled = index < videos.lastIndex,
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(Icons.Default.KeyboardArrowDown, "Вниз", modifier = Modifier.size(20.dp))
                        }
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .pointerInput(video.videoUrl) {
                                    detectDragGestures(
                                        onDragStart = {
                                            val startIdx = currentVideos.indexOfFirst { it.videoUrl == video.videoUrl }
                                            if (startIdx != -1) {
                                                draggedIndex = startIdx
                                                dragOffsetY = 0f
                                            }
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            val curIdx = draggedIndex ?: return@detectDragGestures
                                            dragOffsetY += dragAmount.y
                                            val step = rowHeightPx.takeIf { it > 0 } ?: 160
                                            if (dragOffsetY > step * 0.6f && curIdx < currentVideos.lastIndex) {
                                                onMoveVideo(curIdx, curIdx + 1)
                                                draggedIndex = curIdx + 1
                                                dragOffsetY -= step
                                            } else if (dragOffsetY < -step * 0.6f && curIdx > 0) {
                                                onMoveVideo(curIdx, curIdx - 1)
                                                draggedIndex = curIdx - 1
                                                dragOffsetY += step
                                            }
                                        },
                                        onDragEnd = {
                                            draggedIndex = null
                                            dragOffsetY = 0f
                                        },
                                        onDragCancel = {
                                            draggedIndex = null
                                            dragOffsetY = 0f
                                        }
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.DragHandle,
                                contentDescription = "Перетащить",
                                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                }
            }
        } else {
            val config = LocalConfiguration.current
            val columns = when {
                config.screenWidthDp >= 900 -> 3
                config.screenWidthDp >= 600 -> 2
                else -> 1
            }

            LazyVerticalGrid(
                columns = GridCells.Fixed(columns),
                modifier = Modifier.fillMaxSize(),
                contentPadding = if (columns == 1) PaddingValues(bottom = 16.dp) else PaddingValues(12.dp),
                horizontalArrangement = if (columns == 1) Arrangement.spacedBy(0.dp) else Arrangement.spacedBy(16.dp),
                verticalArrangement = if (columns == 1) Arrangement.spacedBy(0.dp) else Arrangement.spacedBy(12.dp)
            ) {
                items(videos, key = { it.videoUrl }) { video ->
                    VideoCardItem(
                        video = video, history = null,
                        onClick = { onVideoClick(video) },
                        onAuthorClick = onAuthorClick,
                        onMoreClick = { action ->
                            when (action) {
                                "remove" -> onRemove(video)
                            }
                        },
                        isEditMode = true,
                        isEditOnlyMode = true
                    )
                }
            }
        }
    }
}
