package com.santiago43rus.rupoop.screen

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.santiago43rus.rupoop.AppViewModel
import com.santiago43rus.rupoop.*
import com.santiago43rus.rupoop.components.VideoCardItem
import com.santiago43rus.rupoop.data.Author
import com.santiago43rus.rupoop.data.SearchDurationFilter
import com.santiago43rus.rupoop.data.SearchSortOption
import com.santiago43rus.rupoop.data.SearchSource
import com.santiago43rus.rupoop.data.SearchStreamFilter
import com.santiago43rus.rupoop.util.extractId
import com.santiago43rus.rupoop.util.formatViewCount

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun SearchOverlay(vm: AppViewModel) {
    val listState = rememberLazyGridState()

    LaunchedEffect(
        vm.searchQuery,
        vm.selectedSearchSource,
        vm.selectedSearchSortOption,
        vm.selectedSearchDurationFilter,
        vm.selectedSearchStreamFilter
    ) {
        listState.scrollToItem(0)
    }

    val config = LocalConfiguration.current
    val columns = when {
        config.screenWidthDp >= 900 -> 3
        config.screenWidthDp >= 600 -> 2
        else -> 1
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            // Source selector chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SearchSource.entries.forEach { source ->
                    val isSelected = vm.selectedSearchSource == source
                    FilterChip(
                        selected = isSelected,
                        onClick = { vm.selectSearchSource(source) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = MaterialTheme.colorScheme.onBackground,
                            selectedLabelColor = MaterialTheme.colorScheme.background
                        ),
                        label = {
                            Text(
                                text = source.displayName,
                                fontSize = 13.sp
                            )
                        }
                    )
                }
            }

            // Stream type, sort & duration filter chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SearchStreamFilter.entries.forEach { filter ->
                    val isSelected = vm.selectedSearchStreamFilter == filter
                    FilterChip(
                        selected = isSelected,
                        onClick = { vm.selectSearchStreamFilter(filter) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = if (filter == SearchStreamFilter.LIVE) Color(0xFFD32F2F) else MaterialTheme.colorScheme.primaryContainer,
                            selectedLabelColor = if (filter == SearchStreamFilter.LIVE) Color.White else MaterialTheme.colorScheme.onPrimaryContainer
                        ),
                        label = { Text(filter.displayName, fontSize = 12.sp) }
                    )
                }
                SearchSortOption.entries.forEach { option ->
                    val isSelected = vm.selectedSearchSortOption == option
                    FilterChip(
                        selected = isSelected,
                        onClick = { vm.selectSearchSortOption(option) },
                        label = { Text(option.displayName, fontSize = 12.sp) }
                    )
                }
                SearchDurationFilter.entries.forEach { filter ->
                    if (filter != SearchDurationFilter.ALL || vm.selectedSearchDurationFilter != SearchDurationFilter.ALL) {
                        val isSelected = vm.selectedSearchDurationFilter == filter
                        FilterChip(
                            selected = isSelected,
                            onClick = { vm.selectSearchDurationFilter(filter) },
                            label = { Text(filter.displayName, fontSize = 12.sp) }
                        )
                    }
                }
            }

            if (vm.isSearching) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = if (columns == 1) PaddingValues(bottom = 16.dp) else PaddingValues(12.dp),
                    horizontalArrangement = if (columns == 1) Arrangement.spacedBy(0.dp) else Arrangement.spacedBy(16.dp),
                    verticalArrangement = if (columns == 1) Arrangement.spacedBy(0.dp) else Arrangement.spacedBy(12.dp)
                ) {
                    val shimmerCount = if (columns > 1) columns * 4 else 6
                    items(shimmerCount) {
                        com.santiago43rus.rupoop.components.VideoCardShimmer()
                    }
                }
            } else if (vm.searchError) {
                com.santiago43rus.rupoop.components.ErrorPlaceholderView(
                    modifier = Modifier.fillMaxSize(),
                    title = "Не удалось загрузить",
                    message = "Произошла ошибка при поиске. Проверьте соединение и попробуйте снова.",
                    onRetry = { vm.performSearch(vm.searchQuery) }
                )
            } else if (vm.searchResults.isEmpty() && vm.searchChannels.isEmpty() && vm.searchQuery.isNotBlank()) {
                val subMsg = if (vm.selectedSearchSource != SearchSource.ALL) {
                    "По запросу «${vm.searchQuery}» ничего не найдено на платформе ${vm.selectedSearchSource.displayName}"
                } else {
                    "По запросу «${vm.searchQuery}» ничего не найдено. Попробуйте изменить запрос."
                }
                com.santiago43rus.rupoop.components.EmptyPlaceholderView(
                    modifier = Modifier.fillMaxSize(),
                    title = "Ничего не найдено",
                    message = subMsg
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    modifier = Modifier.fillMaxSize(),
                    state = listState,
                    contentPadding = if (columns == 1) PaddingValues(bottom = 16.dp) else PaddingValues(12.dp),
                    horizontalArrangement = if (columns == 1) Arrangement.spacedBy(0.dp) else Arrangement.spacedBy(16.dp),
                    verticalArrangement = if (columns == 1) Arrangement.spacedBy(0.dp) else Arrangement.spacedBy(12.dp)
                ) {
                    if (vm.searchChannels.isNotEmpty() && vm.selectedSearchStreamFilter == SearchStreamFilter.ALL) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "search_channels_header") {
                            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
                                Text(
                                    text = "Каналы",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                                )
                                LazyRow(
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    items(vm.searchChannels, key = { "${it.platform}_${it.id ?: it.name}" }) { channel ->
                                        SearchChannelCard(
                                            author = channel,
                                            onClick = { vm.loadAuthorVideos(channel, false) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    items(
                        items = vm.searchResults,
                        key = { it.videoUrl }
                    ) { video ->
                        val history =
                            vm.userRegistry.watchHistory.find { extractId(video.videoUrl) == it.videoId }
                        VideoCardItem(
                            video = video, history = history,
                            onClick = { vm.playVideo(video, vm.searchResults) },
                            onAuthorClick = { vm.loadAuthorVideos(it, false) },
                            onMoreClick = { action -> vm.handleVideoMoreAction(video, action) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchChannelCard(
    author: Author,
    onClick: () -> Unit
) {
    val platformBadge = when (author.platform?.uppercase()) {
        "VK" -> "VK"
        "RUTUBE" -> "Rutube"
        else -> author.platform ?: ""
    }
    Surface(
        modifier = Modifier
            .width(196.dp)
            .clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            AsyncImage(
                model = author.avatarUrl ?: "",
                contentDescription = author.name,
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(Color.DarkGray),
                contentScale = ContentScale.Crop
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = author.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val metaParts = buildList {
                    if (platformBadge.isNotEmpty()) add(platformBadge)
                    author.subscribersCount?.takeIf { it > 0 }?.let { add("${formatViewCount(it)} подп.") }
                    author.videoCount?.takeIf { it > 0 }?.let { add("$it видео") }
                }
                if (metaParts.isNotEmpty()) {
                    Text(
                        text = metaParts.joinToString(" • "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
