package com.santiago43rus.rupoop.player

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.santiago43rus.rupoop.data.SearchResult
import com.santiago43rus.rupoop.network.OkSearchEngine
import com.santiago43rus.rupoop.network.RetrofitClient
import com.santiago43rus.rupoop.network.VkSearchEngine
import com.santiago43rus.rupoop.util.formatTimeAgo
import com.santiago43rus.rupoop.util.formatViewCount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private fun isLordfilmUrl(url: String?): Boolean {
    val lower = url?.lowercase() ?: return false
    return lower.contains("lordfilm") || lower.contains("lordserials")
}

private fun matchesAuthor(candidate: SearchResult, current: SearchResult?): Boolean {
    if (current == null) return true
    if (isLordfilmUrl(current.videoUrl)) return isLordfilmUrl(candidate.videoUrl)
    val currId = current.author?.id
    val candId = candidate.author?.id
    if (currId != null && candId != null) return currId == candId
    val currName = current.author?.name?.trim()
    val candName = candidate.author?.name?.trim()
    if (!currName.isNullOrEmpty() && !candName.isNullOrEmpty()) {
        return currName.equals(candName, ignoreCase = true)
    }
    return false
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MoreVideosOverlay(
    showMoreVideos: Boolean,
    onClose: () -> Unit,
    isFullscreen: Boolean,
    isLocalFile: Boolean,
    moreVideosDragOffset: Float,
    currentVideo: SearchResult?,
    relatedVideos: List<SearchResult>,
    onPlayRelated: (SearchResult) -> Unit,
    modifier: Modifier = Modifier
) {
    val config = LocalConfiguration.current
    val density = LocalDensity.current
    
    val isTablet = config.screenWidthDp.dp >= 600.dp
    val isWideLayout = isTablet && !isFullscreen

    val panelWidth = if (isWideLayout) (config.screenWidthDp.dp * 0.6f) else config.screenWidthDp.dp
    val panelHeight = if (isWideLayout) 240.dp else if (isFullscreen) config.screenHeightDp.dp else (config.screenWidthDp.dp * (9f / 16f))
    val panelHeightPx = with(density) { panelHeight.toPx() }
    
    var panelDragY by remember { mutableStateOf(0f) }
    val isDraggingUp = moreVideosDragOffset < 0f

    val targetOffsetY = when {
        isDraggingUp -> (panelHeightPx + moreVideosDragOffset).coerceAtLeast(0f)
        showMoreVideos -> panelDragY
        else -> panelHeightPx
    }

    val animatedOffsetY by animateFloatAsState(
        targetValue = targetOffsetY,
        animationSpec = tween(durationMillis = if (isDraggingUp || panelDragY > 0f) 0 else 250),
        label = "moreVideosY"
    )

    var filterByAuthor by remember(currentVideo?.videoUrl) { mutableStateOf(false) }
    var fetchedAuthorVideos by remember(currentVideo?.videoUrl) { mutableStateOf<List<SearchResult>>(emptyList()) }
    var isLoadingAuthorVideos by remember(currentVideo?.videoUrl) { mutableStateOf(false) }

    val filteredFromRelated = remember(relatedVideos, currentVideo) {
        relatedVideos.filter { matchesAuthor(it, currentVideo) }
    }

    LaunchedEffect(filterByAuthor, currentVideo?.videoUrl, filteredFromRelated.size) {
        if (!filterByAuthor || filteredFromRelated.isNotEmpty() || fetchedAuthorVideos.isNotEmpty()) return@LaunchedEffect
        val video = currentVideo ?: return@LaunchedEffect
        if (isLordfilmUrl(video.videoUrl)) return@LaunchedEffect
        val author = video.author ?: return@LaunchedEffect
        isLoadingAuthorVideos = true
        try {
            val urlLower = video.videoUrl.lowercase()
            val loaded = withContext(Dispatchers.IO) {
                when {
                    urlLower.contains("vk.com") || urlLower.contains("vkvideo.ru") || urlLower.contains("vk.ru") -> {
                        VkSearchEngine.getAuthorVideos(author.copy(platform = "VK"), offset = 0).videos
                    }
                    urlLower.contains("ok.ru") || urlLower.contains("odnoklassniki.ru") -> {
                        OkSearchEngine.getAuthorVideos(author.copy(platform = "OK"), page = 1).videos
                    }
                    author.id != null -> {
                        RetrofitClient.api.getAuthorVideos(author.id.toString(), page = 1).results
                    }
                    author.name.isNotBlank() -> {
                        RetrofitClient.api.searchVideos(author.name, page = 1).results.filter {
                            it.author?.name?.equals(author.name, ignoreCase = true) == true
                        }
                    }
                    else -> emptyList()
                }
            }
            fetchedAuthorVideos = loaded.filter { it.videoUrl != video.videoUrl }.distinctBy { it.videoUrl }
        } catch (_: Exception) {
            fetchedAuthorVideos = emptyList()
        } finally {
            isLoadingAuthorVideos = false
        }
    }

    val displayedVideos = if (filterByAuthor) {
        filteredFromRelated.ifEmpty { fetchedAuthorVideos }
    } else {
        relatedVideos
    }

    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(showMoreVideos) {
        if (showMoreVideos) {
            focusRequester.requestFocus()
        }
    }

    if ((showMoreVideos || animatedOffsetY < panelHeightPx) && !isLocalFile) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = if (isWideLayout) Alignment.BottomStart else Alignment.TopStart
        ) {
            Box(
                modifier = Modifier
                    .width(panelWidth)
                    .height(panelHeight)
                    .offset { IntOffset(0, animatedOffsetY.roundToInt()) }
                    .background(Color.Black.copy(0.9f))
                    .focusRequester(focusRequester)
                    .focusable()
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown && (event.key == Key.DirectionUp || event.key == Key.Back)) {
                            onClose()
                            true
                        } else false
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { },
                            onDragEnd = {
                                if (panelDragY > 100f) {
                                    onClose()
                                }
                                panelDragY = 0f
                            },
                            onDragCancel = { panelDragY = 0f }
                        ) { change, dragAmount ->
                            change.consume()
                            panelDragY = (panelDragY + dragAmount.y).coerceAtLeast(0f)
                        }
                    }
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                            .padding(horizontal = 16.dp),
                        Arrangement.SpaceBetween,
                        Alignment.CenterVertically
                    ) {
                        Text("Ещё видео", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        IconButton(onClick = onClose) {
                            Icon(Icons.Default.Close, null, tint = Color.White)
                        }
                    }
                    
                    Row(
                        Modifier
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                            .padding(vertical = 4.dp, horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val chipColors = FilterChipDefaults.filterChipColors(
                            containerColor = Color.Transparent,
                            labelColor = Color.White,
                            selectedContainerColor = Color.White.copy(alpha = 0.25f),
                            selectedLabelColor = Color.White
                        )
                        val allSelected = !filterByAuthor
                        FilterChip(
                            selected = allSelected,
                            onClick = { filterByAuthor = false },
                            label = { Text("Все видео", maxLines = 1) },
                            colors = chipColors,
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = allSelected,
                                borderColor = Color.White.copy(alpha = 0.4f),
                                selectedBorderColor = Color.White
                            )
                        )
                        Spacer(Modifier.width(8.dp))
                        val isLordfilmVideo = isLordfilmUrl(currentVideo?.videoUrl)
                        val authorChipName = if (isLordfilmVideo) "Lordfilm" else (currentVideo?.author?.name ?: "Автор")
                        FilterChip(
                            selected = filterByAuthor,
                            onClick = { filterByAuthor = true },
                            label = {
                                Text(
                                    text = "Автор: $authorChipName",
                                    maxLines = 1,
                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                )
                            },
                            colors = chipColors,
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = filterByAuthor,
                                borderColor = Color.White.copy(alpha = 0.4f),
                                selectedBorderColor = Color.White
                            )
                        )
                    }

                    val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
                    val startPadding = 16.dp + safeInsets.calculateStartPadding(androidx.compose.ui.unit.LayoutDirection.Ltr)
                    val endPadding = 16.dp + safeInsets.calculateEndPadding(androidx.compose.ui.unit.LayoutDirection.Ltr)

                    val itemWidth = if (isTablet) 280.dp else 240.dp

                    if (filterByAuthor && isLoadingAuthorVideos && displayedVideos.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(
                                color = Color.White,
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 2.dp
                            )
                        }
                    } else if (filterByAuthor && displayedVideos.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(140.dp)
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Других видео этого канала не найдено",
                                color = Color.White.copy(alpha = 0.7f),
                                fontSize = 13.sp,
                                maxLines = 1,
                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                            )
                        }
                    } else {
                        LazyRow(
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            contentPadding = PaddingValues(start = startPadding, end = endPadding)
                        ) {
                            items(displayedVideos) { video ->
                                Column(
                                    modifier = Modifier
                                        .width(itemWidth)
                                        .clickable {
                                            onPlayRelated(video)
                                            onClose()
                                        }
                                ) {
                                    Box {
                                        AsyncImage(
                                            model = video.thumbnailUrl,
                                            contentDescription = null,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(16 / 9f)
                                                .clip(RoundedCornerShape(8.dp)),
                                            contentScale = ContentScale.Crop
                                        )
                                        video.duration?.let { dur ->
                                            Surface(
                                                color = Color.Black.copy(0.8f),
                                                shape = RoundedCornerShape(4.dp),
                                                modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                                            ) {
                                                Text(
                                                    formatTime(dur.toLong() * 1000),
                                                    color = Color.White,
                                                    fontSize = 10.sp,
                                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.height(6.dp))
                                    Row {
                                        AsyncImage(
                                            model = video.author?.avatarUrl ?: "",
                                            contentDescription = null,
                                            modifier = Modifier.size(28.dp).clip(CircleShape).background(Color.Gray)
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Column {
                                            Text(
                                                video.title,
                                                color = Color.White,
                                                fontSize = 13.sp,
                                                maxLines = 1,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                            val isLordfilm = isLordfilmUrl(video.videoUrl)
                                            val platformName = when {
                                                video.videoUrl.lowercase().contains("vk.com") || video.videoUrl.lowercase().contains("vkvideo.ru") || video.videoUrl.lowercase().contains("vk.ru") -> "VK Видео"
                                                video.videoUrl.lowercase().contains("ok.ru") || video.videoUrl.lowercase().contains("odnoklassniki.ru") -> "Одноклассники"
                                                isLordfilm -> "Lordfilm"
                                                else -> "Rutube"
                                            }
                                            val viewsText = if (video.hits != null && video.hits > 0 && !isLordfilm) formatViewCount(video.hits) else ""
                                            val timeAgoText = formatTimeAgo(video.publicationTs ?: video.createdTs)
                                            val authorName = if (isLordfilm) "Lordfilm" else (video.author?.name ?: "Автор")
                                            val line2Text = buildString {
                                                append(authorName)
                                                append(" • ")
                                                append(platformName)
                                                if (viewsText.isNotEmpty()) append(" • $viewsText")
                                            }
                                            Text(
                                                line2Text,
                                                color = Color.White.copy(0.7f),
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                            )
                                            if (timeAgoText.isNotEmpty()) {
                                                Text(
                                                    timeAgoText,
                                                    color = Color.White.copy(0.5f),
                                                    fontSize = 10.sp,
                                                    maxLines = 1,
                                                    modifier = Modifier.basicMarquee(iterations = Int.MAX_VALUE)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
