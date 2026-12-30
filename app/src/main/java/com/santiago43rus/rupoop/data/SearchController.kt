package com.santiago43rus.rupoop.data

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.santiago43rus.rupoop.network.LordfilmSearchEngine
import com.santiago43rus.rupoop.network.OkSearchEngine
import com.santiago43rus.rupoop.network.RetrofitClient
import com.santiago43rus.rupoop.network.VkSearchEngine
import com.santiago43rus.rupoop.parser.UniversalVideoParser
import com.santiago43rus.rupoop.util.NavItem
import com.santiago43rus.rupoop.util.OverlayState
import com.santiago43rus.rupoop.util.PlayerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.util.LinkedHashMap

enum class SearchSource(val displayName: String) {
    ALL("Все"),
    RUTUBE("Rutube"),
    VK("ВКонтакте"),
    OK("Одноклассники"),
    LORDFILM("Lordfilm")
}

enum class SearchSortOption(val displayName: String, val rutubeOrdering: String?) {
    RELEVANCE("По релевантности", null),
    NEWEST("Сначала новые", "-created_ts"),
    OLDEST("Сначала старые", "created_ts"),
    MOST_VIEWED("По просмотрам", "-hits"),
    LONGEST("По длительности", "-duration")
}

enum class SearchDurationFilter(val displayName: String) {
    ALL("Любая"),
    SHORT("< 4 мин"),
    MEDIUM("4–20 мин"),
    LONG("> 20 мин")
}

enum class SearchStreamFilter(val displayName: String) {
    ALL("Все типы"),
    VIDEOS("Видео"),
    LIVE("В эфире"),
    RECORDS("Записи стримов")
}

private data class SourceCacheKey(
    val query: String,
    val ordering: String?,
    val source: SearchSource
)

private class CacheEntry(
    val results: List<SearchResult>,
    val timestampMs: Long
)

class SearchController(
    private val scope: CoroutineScope,
    private val registryManager: UserRegistryManager,
    private val onRegistryUpdate: (UserRegistry) -> Unit,
    private val pushToGitHub: () -> Unit,
    private val filterHiddenAndDisliked: (List<SearchResult>) -> List<SearchResult>,
    private val getPlayerState: () -> PlayerState,
    private val setPlayerState: (PlayerState) -> Unit,
    private val getCurrentNav: () -> NavItem,
    private val getSearchStacks: () -> MutableMap<NavItem, MutableList<NavigationController.SearchState>>,
    private val updateSearchStates: (query: String, results: List<SearchResult>, order: String?, expand: Boolean, visible: Boolean) -> Unit,
    private val getOverlayOrder: () -> List<OverlayState>,
    private val setOverlayOrder: (List<OverlayState>) -> Unit,
    private val getIsSearchVisible: () -> Boolean,
    private val setIsSearchVisible: (Boolean) -> Unit,
    private val onPlayUrl: ((String) -> Unit)? = null
) {

    companion object {
        private const val CACHE_MAX_ENTRIES = 64
        private const val CACHE_TTL_MS = 2 * 60 * 1000L // 2 minutes
        private const val SUGGEST_DEBOUNCE_MS = 140L
        private val ALL_SINGLE_SOURCES = listOf(
            SearchSource.RUTUBE,
            SearchSource.VK,
            SearchSource.OK,
            SearchSource.LORDFILM
        )
    }

    var searchQuery by mutableStateOf("")
    var searchSuggestions by mutableStateOf<List<String>>(emptyList())
    var isSearchExpanded by mutableStateOf(false)
    var searchSortOrder by mutableStateOf<String?>(null) // null = default, "-created_ts" = newest
    var selectedSortOption by mutableStateOf(SearchSortOption.RELEVANCE)
    var selectedDurationFilter by mutableStateOf(SearchDurationFilter.ALL)
    var selectedStreamFilter by mutableStateOf(SearchStreamFilter.ALL)
    var selectedSearchSource by mutableStateOf(SearchSource.ALL)
    var searchChannels by mutableStateOf<List<Author>>(emptyList())
    var isSearching by mutableStateOf(false)
    var searchError by mutableStateOf(false)

    private var lastRawResults: List<SearchResult> = emptyList()
    private var activeSearchJob: Job? = null
    private var activeSuggestJob: Job? = null
    private var activeChannelsJob: Job? = null
    private var activeSearchGeneration: Long = 0L

    private val searchCache = object : LinkedHashMap<SourceCacheKey, CacheEntry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<SourceCacheKey, CacheEntry>?): Boolean {
            return size > CACHE_MAX_ENTRIES
        }
    }

    private fun normalizeQueryKey(query: String): String = query.trim().lowercase()

    private fun getCachedSourceResults(
        query: String,
        ordering: String?,
        source: SearchSource
    ): List<SearchResult>? {
        val effOrdering = if (source == SearchSource.RUTUBE) ordering else null
        val key = SourceCacheKey(normalizeQueryKey(query), effOrdering, source)
        val entry = synchronized(searchCache) { searchCache[key] } ?: return null
        if (System.currentTimeMillis() - entry.timestampMs > CACHE_TTL_MS) {
            synchronized(searchCache) { searchCache.remove(key) }
            return null
        }
        return entry.results
    }

    private fun putCachedSourceResults(
        query: String,
        ordering: String?,
        source: SearchSource,
        results: List<SearchResult>
    ) {
        if (results.isEmpty()) return
        val effOrdering = if (source == SearchSource.RUTUBE) ordering else null
        val key = SourceCacheKey(normalizeQueryKey(query), effOrdering, source)
        synchronized(searchCache) {
            searchCache[key] = CacheEntry(results, System.currentTimeMillis())
        }
    }

    fun cancelActiveSearch() {
        activeSearchJob?.cancel()
        activeSearchJob = null
        activeSearchGeneration++
        isSearching = false
    }

    fun selectSortOption(option: SearchSortOption) {
        selectedSortOption = option
        searchSortOrder = option.rutubeOrdering
        if (lastRawResults.isNotEmpty()) {
            val refined = applySortAndDurationFilter(lastRawResults)
            updateSearchStates(searchQuery, refined, searchSortOrder, false, true)
        } else if (searchQuery.isNotBlank()) {
            performSearch(searchQuery, option.rutubeOrdering)
        }
    }

    fun selectDurationFilter(filter: SearchDurationFilter) {
        selectedDurationFilter = filter
        if (lastRawResults.isNotEmpty()) {
            val refined = applySortAndDurationFilter(lastRawResults)
            updateSearchStates(searchQuery, refined, searchSortOrder, false, true)
        }
    }

    fun selectStreamFilter(filter: SearchStreamFilter) {
        val changed = selectedStreamFilter != filter
        selectedStreamFilter = filter
        if (lastRawResults.isNotEmpty()) {
            val refined = applySortAndDurationFilter(lastRawResults)
            updateSearchStates(searchQuery, refined, searchSortOrder, false, true)
        }
        // Подгружаем стримы при выборе фильтра «В эфире» / «Записи стримов»
        if (changed && (filter == SearchStreamFilter.LIVE || filter == SearchStreamFilter.RECORDS) && searchQuery.isNotBlank()) {
            fetchExtraLiveStreams(searchQuery.trim(), activeSearchGeneration)
        }
    }

    private fun fetchExtraLiveStreams(query: String, generation: Long) {
        val source = selectedSearchSource
        if (source == SearchSource.OK || source == SearchSource.LORDFILM) return
        scope.launch {
            val extra = mutableListOf<SearchResult>()
            try {
                if (source == SearchSource.ALL || source == SearchSource.RUTUBE) {
                    val rutubeLive = withContext(Dispatchers.IO) {
                        try {
                            RetrofitClient.api.searchVideos(query, ordering = searchSortOrder, isLivestream = "true").results
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                    extra.addAll(rutubeLive)
                }
                if (source == SearchSource.ALL || source == SearchSource.VK) {
                    val vkLive = withContext(Dispatchers.IO) {
                        try {
                            VkSearchEngine.searchLiveStreams(query)
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                    extra.addAll(vkLive)
                }
            } catch (e: CancellationException) {
                throw e
            }
            if (generation != activeSearchGeneration || extra.isEmpty()) return@launch
            val merged = (filterHiddenAndDisliked(extra) + lastRawResults).distinctBy { it.videoUrl }
            lastRawResults = merged
            val refined = applySortAndDurationFilter(merged)
            updateSearchStates(searchQuery, refined, searchSortOrder, false, true)
        }
    }

    internal fun applySortAndDurationFilter(items: List<SearchResult>): List<SearchResult> {
        val streamFiltered = when (selectedStreamFilter) {
            SearchStreamFilter.ALL -> items
            SearchStreamFilter.VIDEOS -> items.filter { !it.isActiveLiveStream && !it.isStreamRecord }
            SearchStreamFilter.LIVE -> items.filter { it.isActiveLiveStream }
            SearchStreamFilter.RECORDS -> items.filter { it.isStreamRecord }
        }
        val filtered = when (selectedDurationFilter) {
            SearchDurationFilter.ALL -> streamFiltered
            SearchDurationFilter.SHORT -> streamFiltered.filter { !it.isActiveLiveStream && (it.duration ?: 0) in 1..240 }
            SearchDurationFilter.MEDIUM -> streamFiltered.filter { !it.isActiveLiveStream && (it.duration ?: 0) in 241..1200 }
            SearchDurationFilter.LONG -> streamFiltered.filter { !it.isActiveLiveStream && (it.duration ?: 0) > 1200 }
        }
        return when (selectedSortOption) {
            SearchSortOption.RELEVANCE -> filtered
            SearchSortOption.NEWEST -> filtered.sortedByDescending { it.publicationTs ?: it.createdTs ?: "" }
            SearchSortOption.OLDEST -> filtered.sortedBy { it.publicationTs ?: it.createdTs ?: "9999" }
            SearchSortOption.MOST_VIEWED -> filtered.sortedByDescending { it.hits ?: 0 }
            SearchSortOption.LONGEST -> filtered.sortedByDescending { it.duration ?: 0 }
        }
    }

    fun updateSearchQuery(query: String) {
        searchQuery = query
        activeSuggestJob?.cancel()
        activeSuggestJob = null

        val trimmed = query.trim()
        if (trimmed.isEmpty() || UniversalVideoParser.isHttpUrl(trimmed)) {
            searchSuggestions = emptyList()
            return
        }
        activeSuggestJob = scope.launch {
            try {
                delay(SUGGEST_DEBOUNCE_MS)
                val response = withContext(Dispatchers.IO) {
                    RetrofitClient.suggestApi.getSuggestions(trimmed)
                }
                val jsonString = withContext(Dispatchers.IO) {
                    response.body()?.use { it.string() }
                }
                if (jsonString != null) {
                    val jsonArray = RetrofitClient.json.parseToJsonElement(jsonString) as? JsonArray
                    val suggestionsArray = jsonArray?.getOrNull(1) as? JsonArray
                    if (suggestionsArray != null) {
                        searchSuggestions = suggestionsArray.map { it.jsonPrimitive.content }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Rupoop", "Search suggest auto-complete error", e)
            }
        }
    }

    fun selectSearchSource(source: SearchSource) {
        val trimmed = searchQuery.trim()
        // Avoid redundant restart if user taps the already-active healthy source
        if (source == selectedSearchSource && !searchError && (isSearching || lastRawResults.isNotEmpty())) {
            return
        }

        // Immediately cancel any in-flight search in the previous source
        activeSearchJob?.cancel()
        activeSearchJob = null
        activeChannelsJob?.cancel()
        activeChannelsJob = null
        val generation = ++activeSearchGeneration
        selectedSearchSource = source
        lastRawResults = emptyList()
        searchChannels = emptyList()
        searchError = false

        val requestNav = getCurrentNav()
        updateSearchStates(searchQuery, emptyList(), searchSortOrder, false, true)

        if (trimmed.isBlank()) {
            isSearching = false
            return
        }

        launchSearch(
            query = trimmed,
            ordering = searchSortOrder,
            source = source,
            requestNav = requestNav,
            generation = generation,
            replaceStackTop = true
        )
    }

    fun performSearch(query: String, ordering: String? = searchSortOrder) {
        activeSuggestJob?.cancel()
        activeSuggestJob = null

        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            // Reset search cleanly (used by TV "Сбросить" button)
            activeSearchJob?.cancel()
            activeSearchJob = null
            activeChannelsJob?.cancel()
            activeChannelsJob = null
            activeSearchGeneration++
            searchQuery = ""
            searchSuggestions = emptyList()
            lastRawResults = emptyList()
            searchChannels = emptyList()
            isSearching = false
            searchError = false
            updateSearchStates("", emptyList(), ordering, false, getIsSearchVisible())
            return
        }

        searchQuery = trimmed
        isSearchExpanded = false

        if (UniversalVideoParser.isHttpUrl(trimmed)) {
            activeSearchJob?.cancel()
            activeSearchJob = null
            activeSearchGeneration++
            isSearching = false
            registryManager.addSearchQuery(trimmed)
            onRegistryUpdate(registryManager.registry)
            pushToGitHub()
            setIsSearchVisible(false)
            onPlayUrl?.invoke(trimmed)
            return
        }

        // Immediately cancel any previous search before launching the new one
        activeSearchJob?.cancel()
        activeSearchJob = null
        activeChannelsJob?.cancel()
        activeChannelsJob = null
        val generation = ++activeSearchGeneration

        setIsSearchVisible(true)
        setOverlayOrder(getOverlayOrder().filter { it != OverlayState.SEARCH } + OverlayState.SEARCH)
        if (getPlayerState() == PlayerState.FULL) setPlayerState(PlayerState.MINI)

        val requestNav = getCurrentNav()
        lastRawResults = emptyList()
        searchChannels = emptyList()
        searchError = false
        updateSearchStates(trimmed, emptyList(), ordering, false, true)

        registryManager.addSearchQuery(trimmed)
        onRegistryUpdate(registryManager.registry)
        pushToGitHub()

        launchSearch(
            query = trimmed,
            ordering = ordering,
            source = selectedSearchSource,
            requestNav = requestNav,
            generation = generation,
            replaceStackTop = false
        )
    }

    private fun launchSearch(
        query: String,
        ordering: String?,
        source: SearchSource,
        requestNav: NavItem,
        generation: Long,
        replaceStackTop: Boolean
    ) {
        launchChannelSearch(query, source, generation)

        // Fast path: serve from in-memory cache immediately with zero network I/O
        if (source != SearchSource.ALL) {
            val cached = getCachedSourceResults(query, ordering, source)
            if (cached != null) {
                applyResultsToUi(query, ordering, cached, requestNav, generation, replaceStackTop, finalizeLoading = true)
                return
            }
        } else {
            val cachedAll = ALL_SINGLE_SOURCES.mapNotNull { getCachedSourceResults(query, ordering, it) }
            if (cachedAll.size == ALL_SINGLE_SOURCES.size) {
                val merged = interleaveResults(cachedAll)
                applyResultsToUi(query, ordering, merged, requestNav, generation, replaceStackTop, finalizeLoading = true)
                return
            }
        }

        isSearching = true
        searchError = false

        activeSearchJob = scope.launch {
            try {
                if (source == SearchSource.ALL) {
                    executeStreamingAllSearch(query, ordering, requestNav, generation, replaceStackTop)
                } else {
                    val results = executeSingleSourceSearch(query, ordering, source)
                    if (generation != activeSearchGeneration) return@launch
                    putCachedSourceResults(query, ordering, source, results)
                    applyResultsToUi(query, ordering, results, requestNav, generation, replaceStackTop, finalizeLoading = true)
                }
            } catch (e: CancellationException) {
                // Expected when user switches source or starts a new search; do not mutate error/UI state
                throw e
            } catch (e: Exception) {
                if (generation == activeSearchGeneration) {
                    Log.e("Rupoop", "Search error for source=$source", e)
                    searchError = true
                }
            } finally {
                if (generation == activeSearchGeneration) {
                    isSearching = false
                }
            }
        }
    }

    private suspend fun executeStreamingAllSearch(
        query: String,
        ordering: String?,
        requestNav: NavItem,
        generation: Long,
        replaceStackTop: Boolean
    ) {
        val perSourceResults = HashMap<SearchSource, List<SearchResult>>(ALL_SINGLE_SOURCES.size)
        val missingSources = ArrayList<SearchSource>(ALL_SINGLE_SOURCES.size)

        for (src in ALL_SINGLE_SOURCES) {
            val cached = getCachedSourceResults(query, ordering, src)
            if (cached != null) {
                perSourceResults[src] = cached
            } else {
                missingSources.add(src)
            }
        }

        // Immediately push any cached sources so user sees results in 0ms
        var hasDisplayedResults = false
        var pushedStackOnce = false
        if (perSourceResults.isNotEmpty()) {
            val initial = interleaveResults(ALL_SINGLE_SOURCES.mapNotNull { perSourceResults[it] })
            if (initial.isNotEmpty()) {
                applyResultsToUi(
                    query, ordering, initial, requestNav, generation,
                    replaceStackTop = replaceStackTop,
                    finalizeLoading = true
                )
                hasDisplayedResults = true
                pushedStackOnce = true
            }
        }

        if (missingSources.isEmpty()) return

        coroutineScope {
            val channel = Channel<Pair<SearchSource, List<SearchResult>>>(capacity = Channel.UNLIMITED)
            for (src in missingSources) {
                launch(Dispatchers.IO) {
                    val res = try {
                        executeSingleSourceSearch(query, ordering, src)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e("Rupoop", "$src search error in ALL mode", e)
                        emptyList()
                    }
                    channel.trySend(src to res)
                }
            }

            repeat(missingSources.size) {
                val (src, res) = channel.receive()
                if (generation != activeSearchGeneration) return@coroutineScope
                if (res.isNotEmpty()) {
                    putCachedSourceResults(query, ordering, src, res)
                    perSourceResults[src] = res

                    val merged = interleaveResults(ALL_SINGLE_SOURCES.mapNotNull { perSourceResults[it] })
                    val shouldReplace = replaceStackTop || pushedStackOnce
                    applyResultsToUi(
                        query, ordering, merged, requestNav, generation,
                        replaceStackTop = shouldReplace,
                        finalizeLoading = true
                    )
                    hasDisplayedResults = true
                    pushedStackOnce = true
                }
            }
            channel.close()
        }

        if (generation == activeSearchGeneration && !hasDisplayedResults) {
            applyResultsToUi(
                query, ordering, emptyList(), requestNav, generation,
                replaceStackTop = replaceStackTop,
                finalizeLoading = true
            )
        }
    }

    private fun applyResultsToUi(
        query: String,
        ordering: String?,
        rawResults: List<SearchResult>,
        requestNav: NavItem,
        generation: Long,
        replaceStackTop: Boolean,
        finalizeLoading: Boolean
    ) {
        if (generation != activeSearchGeneration) return

        val filteredResults = filterHiddenAndDisliked(rawResults)
        lastRawResults = filteredResults
        val finalResults = applySortAndDurationFilter(filteredResults)

        val currentStack = getSearchStacks()[requestNav] ?: mutableListOf()
        val state = NavigationController.SearchState(query, finalResults, ordering)
        if (replaceStackTop && currentStack.isNotEmpty()) {
            currentStack[currentStack.size - 1] = state
        } else {
            currentStack.add(state)
        }
        getSearchStacks()[requestNav] = currentStack

        if (getCurrentNav() == requestNav) {
            updateSearchStates(query, finalResults, ordering, false, true)
        }
        searchError = false
        if (finalizeLoading) {
            isSearching = false
        }
    }

    private fun launchChannelSearch(query: String, source: SearchSource, generation: Long) {
        activeChannelsJob?.cancel()
        if (source == SearchSource.OK || source == SearchSource.LORDFILM) {
            searchChannels = emptyList()
            return
        }
        activeChannelsJob = scope.launch {
            val found = mutableListOf<Author>()
            if (source == SearchSource.ALL || source == SearchSource.RUTUBE) {
                val rtAuthors = withContext(Dispatchers.IO) {
                    try {
                        RetrofitClient.api.searchAuthors(query).results.map { item ->
                            Author(
                                id = item.id,
                                name = item.name,
                                avatarUrl = item.icon ?: item.picture,
                                platform = "RUTUBE",
                                url = item.absoluteUrl,
                                subscribersCount = item.subscribersCount,
                                videoCount = item.videoCount
                            )
                        }.take(8)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w("Rupoop", "Rutube channel search error", e)
                        emptyList()
                    }
                }
                found.addAll(rtAuthors)
            }
            if (source == SearchSource.ALL || source == SearchSource.VK) {
                val vkCached = getCachedSourceResults(query, null, SearchSource.VK)
                if (vkCached != null) {
                    found.addAll(VkSearchEngine.extractChannelsFromResults(vkCached, query).take(6))
                } else if (source == SearchSource.VK) {
                    val vkRes = withContext(Dispatchers.IO) {
                        try {
                            VkSearchEngine.search(query)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }
                    found.addAll(VkSearchEngine.extractChannelsFromResults(vkRes, query).take(6))
                }
            }
            if (generation == activeSearchGeneration) {
                searchChannels = found.distinctBy { "${it.platform}_${it.id ?: it.name.lowercase()}" }
            }
        }
    }

    private suspend fun executeSingleSourceSearch(
        query: String,
        ordering: String?,
        source: SearchSource
    ): List<SearchResult> = withContext(Dispatchers.IO) {
        when (source) {
            SearchSource.RUTUBE -> {
                try {
                    val wantLive = selectedStreamFilter == SearchStreamFilter.LIVE || selectedStreamFilter == SearchStreamFilter.RECORDS
                    val normal = RetrofitClient.api.searchVideos(
                        query,
                        ordering = ordering,
                        isLivestream = if (wantLive) "true" else null
                    ).results
                    if (!wantLive) {
                        normal
                    } else {
                        val fallback = RetrofitClient.api.searchVideos(query, ordering = ordering).results
                        (normal + fallback).distinctBy { it.videoUrl }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("Rupoop", "Rutube search failed", e)
                    emptyList()
                }
            }
            SearchSource.VK -> {
                val regular = VkSearchEngine.search(query)
                val live = try {
                    VkSearchEngine.searchLiveStreams(query)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
                val combined = (live + regular).distinctBy { it.videoUrl }
                // Обновляем каналы VK на основе свежих результатов поиска
                val vkChannels = VkSearchEngine.extractChannelsFromResults(combined, query).take(6)
                if (vkChannels.isNotEmpty()) {
                    scope.launch(Dispatchers.Main) {
                        val existing = searchChannels.filterNot { it.platform.equals("VK", ignoreCase = true) }
                        searchChannels = (existing + vkChannels).distinctBy { "${it.platform}_${it.id ?: it.name.lowercase()}" }
                    }
                }
                combined
            }
            SearchSource.OK -> OkSearchEngine.search(query)
            SearchSource.LORDFILM -> LordfilmSearchEngine.search(query)
            SearchSource.ALL -> emptyList()
        }
    }

    private fun interleaveResults(lists: List<List<SearchResult>>): List<SearchResult> {
        if (lists.isEmpty()) return emptyList()
        if (lists.size == 1) {
            val single = lists[0]
            if (single.size <= 1) return single
            val seen = HashSet<String>(single.size * 2)
            return single.filter { seen.add(it.videoUrl) }
        }

        var maxLen = 0
        var totalSize = 0
        for (list in lists) {
            val s = list.size
            totalSize += s
            if (s > maxLen) maxLen = s
        }
        if (totalSize == 0) return emptyList()

        val result = ArrayList<SearchResult>(totalSize)
        val seenUrls = HashSet<String>(totalSize * 2)

        for (index in 0 until maxLen) {
            for (list in lists) {
                if (index < list.size) {
                    val item = list[index]
                    if (seenUrls.add(item.videoUrl)) {
                        result.add(item)
                    }
                }
            }
        }
        return result
    }
}
