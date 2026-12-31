package com.santiago43rus.rupoop.tv.search

import android.content.Intent
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.*
import coil.compose.AsyncImage
import com.santiago43rus.rupoop.data.Author
import com.santiago43rus.rupoop.data.SearchDurationFilter
import com.santiago43rus.rupoop.data.SearchResult
import com.santiago43rus.rupoop.data.SearchSortOption
import com.santiago43rus.rupoop.data.SearchSource
import com.santiago43rus.rupoop.data.SearchStreamFilter
import com.santiago43rus.rupoop.data.WatchHistoryItem
import com.santiago43rus.rupoop.tv.components.TvRow
import com.santiago43rus.rupoop.util.formatViewCount

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun TvSearchScreen(
    searchQuery: String,
    selectedSearchSource: SearchSource,
    searchResults: List<SearchResult>,
    searchSuggestions: List<String>,
    searchHistory: List<String>,
    watchHistory: List<WatchHistoryItem>? = null,
    isSearching: Boolean,
    onSearchQueryChange: (String) -> Unit,
    onSearchSourceSelect: (SearchSource) -> Unit,
    onPerformSearch: (String) -> Unit,
    onRemoveSearchQuery: (String) -> Unit,
    onClearSearchHistory: () -> Unit,
    onCloseSearch: (() -> Unit)? = null,
    onVideoSelected: (SearchResult, List<SearchResult>) -> Unit,
    onVideoMenuClick: (SearchResult) -> Unit,
    selectedSortOption: SearchSortOption = SearchSortOption.RELEVANCE,
    onSortOptionSelect: (SearchSortOption) -> Unit = {},
    selectedDurationFilter: SearchDurationFilter = SearchDurationFilter.ALL,
    onDurationFilterSelect: (SearchDurationFilter) -> Unit = {},
    selectedStreamFilter: SearchStreamFilter = SearchStreamFilter.ALL,
    onStreamFilterSelect: (SearchStreamFilter) -> Unit = {},
    searchChannels: List<Author> = emptyList(),
    onAuthorSelected: (Author) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val isSpeechAvailable = remember(context) { SpeechRecognizer.isRecognitionAvailable(context) }
    var textFieldValue by remember {
        mutableStateOf(TextFieldValue(searchQuery, TextRange(searchQuery.length)))
    }

    LaunchedEffect(searchQuery) {
        if (searchQuery != textFieldValue.text) {
            textFieldValue = TextFieldValue(searchQuery, TextRange(searchQuery.length))
        }
    }

    val focusManager = LocalFocusManager.current
    val searchFocusRequester = remember { FocusRequester() }
    var showSortDialog by remember { mutableStateOf(false) }
    var showFiltersDialog by remember { mutableStateOf(false) }
    val activeFiltersCount = (if (selectedStreamFilter != SearchStreamFilter.ALL) 1 else 0) +
            (if (selectedDurationFilter != SearchDurationFilter.ALL) 1 else 0)
    val isCustomSort = selectedSortOption != SearchSortOption.RELEVANCE

    val pageSize = 12
    var currentPage by remember(
        searchQuery,
        selectedSearchSource,
        selectedSortOption,
        selectedDurationFilter,
        selectedStreamFilter
    ) { mutableIntStateOf(1) }
    val resultsListState = rememberLazyListState()
    LaunchedEffect(
        searchQuery,
        selectedSearchSource,
        selectedSortOption,
        selectedDurationFilter,
        selectedStreamFilter,
        currentPage
    ) {
        resultsListState.scrollToItem(0)
    }
    val totalPages = remember(searchResults) {
        if (searchResults.isEmpty()) 1 else ((searchResults.size + pageSize - 1) / pageSize)
    }

    val speechLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spokenText = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spokenText.isNullOrBlank()) {
            textFieldValue = TextFieldValue(spokenText, TextRange(spokenText.length))
            onSearchQueryChange(spokenText)
            onPerformSearch(spokenText)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Поле ввода поискового запроса для ТВ
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = textFieldValue,
                onValueChange = { newValue ->
                    textFieldValue = newValue
                    if (newValue.text != searchQuery) {
                        onSearchQueryChange(newValue.text)
                    }
                },
                label = { Text("Поиск видео", color = colorScheme.onSurfaceVariant) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        focusManager.clearFocus()
                        onPerformSearch(textFieldValue.text)
                    }
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = colorScheme.onSurface,
                    unfocusedTextColor = colorScheme.onSurface,
                    focusedBorderColor = colorScheme.primary,
                    unfocusedBorderColor = colorScheme.border,
                    focusedLabelColor = colorScheme.primary,
                    unfocusedLabelColor = colorScheme.onSurfaceVariant
                ),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(searchFocusRequester)
                    .onPreviewKeyEvent { event ->
                        if (event.type == KeyEventType.KeyDown) {
                            when (event.key) {
                                Key.Enter, Key.NumPadEnter -> {
                                    focusManager.clearFocus()
                                    onPerformSearch(textFieldValue.text)
                                    true
                                }
                                Key.DirectionLeft -> {
                                    val currentPos = textFieldValue.selection.start
                                    if (currentPos > 0) {
                                        textFieldValue = textFieldValue.copy(selection = TextRange(currentPos - 1))
                                        true
                                    } else false
                                }
                                Key.DirectionRight -> {
                                    val currentPos = textFieldValue.selection.end
                                    if (currentPos < textFieldValue.text.length) {
                                        textFieldValue = textFieldValue.copy(selection = TextRange(currentPos + 1))
                                        true
                                    } else false
                                }
                                else -> false
                            }
                        } else false
                    }
            )

            // Кнопка поиска
            Button(
                onClick = {
                    focusManager.clearFocus()
                    onPerformSearch(textFieldValue.text)
                },
                colors = ButtonDefaults.colors(
                    containerColor = colorScheme.surfaceVariant,
                    contentColor = colorScheme.onSurface,
                    focusedContainerColor = colorScheme.primary,
                    focusedContentColor = colorScheme.onPrimary
                )
            ) {
                Text("Искать")
            }

            // Кнопка сброса
            if (textFieldValue.text.isNotBlank() || searchResults.isNotEmpty()) {
                Button(
                    onClick = {
                        textFieldValue = TextFieldValue("", TextRange.Zero)
                        onSearchQueryChange("")
                        onPerformSearch("")
                    },
                    colors = ButtonDefaults.colors(
                        containerColor = colorScheme.surfaceVariant,
                        contentColor = colorScheme.onSurface,
                        focusedContainerColor = colorScheme.primary,
                        focusedContentColor = colorScheme.onPrimary
                    )
                ) {
                    Icon(Icons.Default.Clear, contentDescription = "Сброс")
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Сбросить")
                }
            }

            // Кнопка закрытия поиска со сбросом и возвратом на главную
            Button(
                onClick = {
                    textFieldValue = TextFieldValue("", TextRange.Zero)
                    onSearchQueryChange("")
                    onCloseSearch?.invoke()
                },
                colors = ButtonDefaults.colors(
                    containerColor = colorScheme.surfaceVariant,
                    contentColor = colorScheme.onSurface,
                    focusedContainerColor = colorScheme.primary,
                    focusedContentColor = colorScheme.onPrimary
                )
            ) {
                Icon(Icons.Default.Clear, contentDescription = "Закрыть")
                Spacer(modifier = Modifier.width(6.dp))
                Text("Закрыть")
            }

            // Голосовой ввод через SpeechRecognizer intent
            if (isSpeechAvailable) {
                IconButton(
                    onClick = {
                        try {
                            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                putExtra(RecognizerIntent.EXTRA_PROMPT, "Скажите поисковый запрос")
                            }
                            speechLauncher.launch(intent)
                        } catch (_: Exception) {}
                    },
                    colors = IconButtonDefaults.colors(
                        containerColor = colorScheme.surfaceVariant,
                        contentColor = colorScheme.onSurface,
                        focusedContainerColor = colorScheme.primary,
                        focusedContentColor = colorScheme.onPrimary
                    )
                ) {
                    Icon(Icons.Default.Mic, contentDescription = "Голосовой поиск")
                }
            }
        }

        // Фильтры по источникам (Rutube, VK, OK, Lordfilm)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .focusRestorer(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SearchSource.entries.forEach { source ->
                val isSelected = selectedSearchSource == source
                Surface(
                    onClick = {
                        onSearchSourceSelect(source)
                    },
                    shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(8.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (isSelected) colorScheme.onSurface else colorScheme.surfaceVariant,
                        contentColor = if (isSelected) colorScheme.surface else colorScheme.onSurface,
                        focusedContainerColor = if (isSelected) androidx.compose.ui.graphics.Color(0xFF333333) else com.santiago43rus.rupoop.theme.RupoopRed,
                        focusedContentColor = androidx.compose.ui.graphics.Color.White
                    )
                ) {
                    Text(
                        text = source.displayName,
                        fontSize = 14.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
        }

        // Компактные кнопки «Сортировка» и «Фильтры» для пульта (D-pad)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .focusRestorer(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = { showSortDialog = true },
                shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(8.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (isCustomSort) colorScheme.primaryContainer else colorScheme.surfaceVariant,
                    contentColor = if (isCustomSort) colorScheme.onPrimaryContainer else colorScheme.onSurface,
                    focusedContainerColor = colorScheme.primary,
                    focusedContentColor = colorScheme.onPrimary
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Sort,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (isCustomSort) selectedSortOption.displayName else "Сортировка",
                        fontSize = 14.sp,
                        fontWeight = if (isCustomSort) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }

            Surface(
                onClick = { showFiltersDialog = true },
                shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(8.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (activeFiltersCount > 0) colorScheme.primaryContainer else colorScheme.surfaceVariant,
                    contentColor = if (activeFiltersCount > 0) colorScheme.onPrimaryContainer else colorScheme.onSurface,
                    focusedContainerColor = colorScheme.primary,
                    focusedContentColor = colorScheme.onPrimary
                )
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (activeFiltersCount > 0) "Фильтры ($activeFiltersCount)" else "Фильтры",
                        fontSize = 14.sp,
                        fontWeight = if (activeFiltersCount > 0) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }

        // Подсказки и история поиска
        if (textFieldValue.text.isNotBlank() && searchSuggestions.isNotEmpty()) {
            Column(
                modifier = Modifier.padding(start = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Подсказки", color = colorScheme.onSurfaceVariant, fontSize = 15.sp, modifier = Modifier.padding(start = 4.dp))
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRestorer(),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(searchSuggestions) { suggestion ->
                        Surface(
                            onClick = {
                                textFieldValue = TextFieldValue(suggestion, TextRange(suggestion.length))
                                onSearchQueryChange(suggestion)
                                onPerformSearch(suggestion)
                            },
                            shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(8.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = colorScheme.surfaceVariant,
                                contentColor = colorScheme.onSurface,
                                focusedContainerColor = colorScheme.primary,
                                focusedContentColor = colorScheme.onPrimary
                            )
                        ) {
                            Text(
                                text = suggestion,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
            }
        } else if (searchResults.isEmpty() && !isSearching && searchHistory.isNotEmpty()) {
            Column(
                modifier = Modifier.padding(start = 4.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("История поиска", color = colorScheme.onSurfaceVariant, fontSize = 15.sp)
                    Button(
                        onClick = onClearSearchHistory,
                        colors = ButtonDefaults.colors(
                            containerColor = colorScheme.surfaceVariant,
                            contentColor = colorScheme.onSurface,
                            focusedContainerColor = colorScheme.primary,
                            focusedContentColor = colorScheme.onPrimary
                        )
                    ) {
                        Text("Очистить историю", fontSize = 13.sp)
                    }
                }
                LazyRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRestorer(),
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(searchHistory) { historyItem ->
                        Surface(
                            onClick = {
                                textFieldValue = TextFieldValue(historyItem, TextRange(historyItem.length))
                                onSearchQueryChange(historyItem)
                                onPerformSearch(historyItem)
                            },
                            shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(8.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = colorScheme.surfaceVariant,
                                contentColor = colorScheme.onSurface,
                                focusedContainerColor = colorScheme.primary,
                                focusedContentColor = colorScheme.onPrimary
                            )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    Icons.Default.History,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = historyItem,
                                    fontSize = 14.sp
                                )
                                IconButton(
                                    onClick = { onRemoveSearchQuery(historyItem) },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Icon(Icons.Default.Clear, contentDescription = "Удалить", modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        // Результаты поиска и пагинация
        if (isSearching) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .focusRestorer(),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                item {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        modifier = Modifier.padding(top = 12.dp)
                    ) {
                        repeat(3) {
                            Box(modifier = Modifier.width(260.dp)) {
                                com.santiago43rus.rupoop.components.VideoCardShimmer()
                            }
                        }
                    }
                }
            }
        } else if (searchResults.isNotEmpty() || searchChannels.isNotEmpty()) {
            val startIndex = (currentPage - 1) * pageSize
            val pageVideos = searchResults.drop(startIndex).take(pageSize)
            val chunkedResults = pageVideos.chunked(4)

            LazyColumn(
                state = resultsListState,
                modifier = Modifier
                    .fillMaxSize()
                    .focusRestorer(),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                contentPadding = PaddingValues(vertical = 8.dp)
            ) {
                if (searchChannels.isNotEmpty() && selectedStreamFilter == SearchStreamFilter.ALL && currentPage == 1) {
                    item(key = "tv_search_channels") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Каналы", color = colorScheme.onSurfaceVariant, fontSize = 15.sp, modifier = Modifier.padding(start = 4.dp))
                            LazyRow(
                                modifier = Modifier.fillMaxWidth().focusRestorer(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                items(searchChannels, key = { "${it.platform}_${it.id ?: it.name}" }) { ch ->
                                    val badge = when (ch.platform?.uppercase()) {
                                        "VK" -> "VK"
                                        "RUTUBE" -> "Rutube"
                                        else -> ch.platform ?: ""
                                    }
                                    Surface(
                                        onClick = { onAuthorSelected(ch) },
                                        shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(10.dp)),
                                        colors = ClickableSurfaceDefaults.colors(
                                            containerColor = colorScheme.surfaceVariant,
                                            contentColor = colorScheme.onSurface,
                                            focusedContainerColor = colorScheme.primary,
                                            focusedContentColor = colorScheme.onPrimary
                                        ),
                                        modifier = Modifier.width(230.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            AsyncImage(
                                                model = ch.avatarUrl ?: "",
                                                contentDescription = ch.name,
                                                modifier = Modifier.size(44.dp).clip(CircleShape).background(colorScheme.background),
                                                contentScale = ContentScale.Crop
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(ch.name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                val subText = buildList {
                                                    if (badge.isNotEmpty()) add(badge)
                                                    ch.subscribersCount?.takeIf { it > 0 }?.let { add("${formatViewCount(it)} подп.") }
                                                }.joinToString(" • ")
                                                if (subText.isNotEmpty()) {
                                                    Text(subText, fontSize = 11.sp, color = colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                items(chunkedResults) { rowVideos ->
                    TvRow(
                        title = "",
                        videos = rowVideos,
                        onVideoClick = { onVideoSelected(it, searchResults) },
                        onVideoMenuClick = onVideoMenuClick,
                        watchHistory = watchHistory
                    )
                }

                // Панель переключения страниц
                if (totalPages > 1) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp)
                                .focusRestorer(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    if (currentPage > 1) currentPage--
                                },
                                enabled = currentPage > 1,
                                colors = ButtonDefaults.colors(
                                    containerColor = colorScheme.surfaceVariant,
                                    contentColor = colorScheme.onSurface,
                                    focusedContainerColor = colorScheme.primary,
                                    focusedContentColor = colorScheme.onPrimary
                                )
                            ) {
                                Text("Предыдущая")
                            }

                            Spacer(modifier = Modifier.width(20.dp))

                            Text(
                                text = "Страница $currentPage из $totalPages",
                                color = colorScheme.onSurface,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium
                            )

                            Spacer(modifier = Modifier.width(20.dp))

                            Button(
                                onClick = {
                                    if (currentPage < totalPages) currentPage++
                                },
                                enabled = currentPage < totalPages,
                                colors = ButtonDefaults.colors(
                                    containerColor = colorScheme.surfaceVariant,
                                    contentColor = colorScheme.onSurface,
                                    focusedContainerColor = colorScheme.primary,
                                    focusedContentColor = colorScheme.onPrimary
                                )
                            ) {
                                Text("Следующая")
                            }
                        }
                    }
                }
            }
        } else if (textFieldValue.text.isNotBlank()) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("Ничего не найдено", color = colorScheme.onSurfaceVariant, fontSize = 16.sp)
            }
        }
    }

    if (showSortDialog) {
        Dialog(onDismissRequest = { showSortDialog = false }) {
            val selectedFocusRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                runCatching { selectedFocusRequester.requestFocus() }
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                colors = SurfaceDefaults.colors(containerColor = colorScheme.surface),
                modifier = Modifier.widthIn(min = 320.dp, max = 420.dp)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Сортировка",
                        color = colorScheme.onSurface,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(bottom = 4.dp)
                    )
                    SearchSortOption.entries.forEach { option ->
                        val isSelected = selectedSortOption == option
                        Surface(
                            onClick = {
                                onSortOptionSelect(option)
                                showSortDialog = false
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(if (isSelected) Modifier.focusRequester(selectedFocusRequester) else Modifier),
                            shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(10.dp)),
                            colors = ClickableSurfaceDefaults.colors(
                                containerColor = if (isSelected) colorScheme.primaryContainer else colorScheme.surfaceVariant,
                                contentColor = if (isSelected) colorScheme.onPrimaryContainer else colorScheme.onSurface,
                                focusedContainerColor = colorScheme.primary,
                                focusedContentColor = colorScheme.onPrimary
                            )
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = option.displayName,
                                    fontSize = 15.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showFiltersDialog) {
        Dialog(onDismissRequest = { showFiltersDialog = false }) {
            val selectedFocusRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                runCatching { selectedFocusRequester.requestFocus() }
            }
            Surface(
                shape = RoundedCornerShape(16.dp),
                colors = SurfaceDefaults.colors(containerColor = colorScheme.surface),
                modifier = Modifier.widthIn(min = 420.dp, max = 640.dp)
            ) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Text(
                        text = "Фильтры поиска",
                        color = colorScheme.onSurface,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Тип контента",
                            color = colorScheme.onSurfaceVariant,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SearchStreamFilter.entries.forEach { filter ->
                                val isSelected = selectedStreamFilter == filter
                                Surface(
                                    onClick = { onStreamFilterSelect(filter) },
                                    modifier = if (isSelected) Modifier.focusRequester(selectedFocusRequester) else Modifier,
                                    shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(8.dp)),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = if (isSelected) {
                                            if (filter == SearchStreamFilter.LIVE) Color(0xFFD32F2F) else colorScheme.primaryContainer
                                        } else colorScheme.surfaceVariant,
                                        contentColor = if (isSelected) {
                                            if (filter == SearchStreamFilter.LIVE) Color.White else colorScheme.onPrimaryContainer
                                        } else colorScheme.onSurface,
                                        focusedContainerColor = colorScheme.primary,
                                        focusedContentColor = colorScheme.onPrimary
                                    )
                                ) {
                                    Text(
                                        text = filter.displayName,
                                        fontSize = 14.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Длительность",
                            color = colorScheme.onSurfaceVariant,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SearchDurationFilter.entries.forEach { filter ->
                                val isSelected = selectedDurationFilter == filter
                                Surface(
                                    onClick = { onDurationFilterSelect(filter) },
                                    shape = ClickableSurfaceDefaults.shape(shape = RoundedCornerShape(8.dp)),
                                    colors = ClickableSurfaceDefaults.colors(
                                        containerColor = if (isSelected) colorScheme.secondaryContainer else colorScheme.surfaceVariant,
                                        contentColor = if (isSelected) colorScheme.onSecondaryContainer else colorScheme.onSurface,
                                        focusedContainerColor = colorScheme.primary,
                                        focusedContentColor = colorScheme.onPrimary
                                    )
                                ) {
                                    Text(
                                        text = filter.displayName,
                                        fontSize = 14.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)
                    ) {
                        if (activeFiltersCount > 0) {
                            Button(
                                onClick = {
                                    onStreamFilterSelect(SearchStreamFilter.ALL)
                                    onDurationFilterSelect(SearchDurationFilter.ALL)
                                },
                                colors = ButtonDefaults.colors(
                                    containerColor = colorScheme.surfaceVariant,
                                    contentColor = colorScheme.onSurface,
                                    focusedContainerColor = colorScheme.primary,
                                    focusedContentColor = colorScheme.onPrimary
                                )
                            ) {
                                Text("Сбросить фильтры")
                            }
                        }
                        Button(
                            onClick = { showFiltersDialog = false },
                            colors = ButtonDefaults.colors(
                                containerColor = colorScheme.primaryContainer,
                                contentColor = colorScheme.onPrimaryContainer,
                                focusedContainerColor = colorScheme.primary,
                                focusedContentColor = colorScheme.onPrimary
                            )
                        ) {
                            Text("Готово")
                        }
                    }
                }
            }
        }
    }
}
