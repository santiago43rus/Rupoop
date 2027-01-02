package com.santiago43rus.rupoop.data

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.santiago43rus.rupoop.network.RetrofitClient
import com.santiago43rus.rupoop.network.LordfilmSearchEngine
import com.santiago43rus.rupoop.network.VkSearchEngine
import com.santiago43rus.rupoop.network.OkSearchEngine
import com.santiago43rus.rupoop.util.PlayerState
import kotlinx.coroutines.*

class ContentFeedController(
    private val scope: CoroutineScope,
    private val settingsManager: SettingsManager,
    private val registryManager: UserRegistryManager,
    private val mainFeedRecommender: MainFeedRecommendationStrategy,
    private val filterHiddenAndDisliked: (List<SearchResult>) -> List<SearchResult>,
    private val onAuthorVisibleChanged: (Boolean) -> Unit,
    private val getPlayerState: () -> PlayerState,
    private val setPlayerState: (PlayerState) -> Unit,
    private val getAuthorSortOrder: () -> String
) {

    // ── Feed states ──
    var homeVideos by mutableStateOf<List<SearchResult>>(emptyList())
    var shortsVideos by mutableStateOf<List<SearchResult>>(emptyList())
    var liveVideos by mutableStateOf<List<SearchResult>>(emptyList())
    var subscriptionVideos by mutableStateOf<List<SearchResult>>(emptyList())
    var authorVideos by mutableStateOf<List<SearchResult>>(emptyList())

    // ── Pagination: Home ──
    var isHomeLoadingMore by mutableStateOf(false)
    var isRefreshingHome by mutableStateOf(false)

    // ── Pagination: Shorts ──
    var isShortsLoadingMore by mutableStateOf(false)
    var isRefreshingShorts by mutableStateOf(false)
    var shortsPage by mutableIntStateOf(1)
    var hasMoreShortsVideos by mutableStateOf(true)

    // ── Fullscreen vertical Shorts player state ──
    var isShortsPlayerOpen by mutableStateOf(false)
    var shortsPlayerQueue by mutableStateOf<List<SearchResult>>(emptyList())
    var shortsPlayerInitialIndex by mutableIntStateOf(0)
    var isShortsPlayerLoadingMore by mutableStateOf(false)
    var hasMoreShortsPlayer by mutableStateOf(true)
    private var shortsPlayerPage: Int = 1
    private var shortsPlayerLoadJob: Job? = null

    // ── Pagination: Live ──
    var isLiveLoadingMore by mutableStateOf(false)
    var isRefreshingLive by mutableStateOf(false)
    var livePage by mutableIntStateOf(1)
    var hasMoreLiveVideos by mutableStateOf(true)

    // ── Pagination: Author ──
    var isAuthorLoadingMore by mutableStateOf(false)
    var isRefreshingAuthor by mutableStateOf(false)
    var authorPage by mutableIntStateOf(1)
    var hasMoreAuthorVideos by mutableStateOf(true)
    private var vkChannelOffset: Int = 0
    private var okChannelLastElement: String? = null
    private var okChannelGroupId: String? = null
    private var okChannelUrl: String? = null

    // ── Channel Playlists (Author) ──
    var authorPlaylists by mutableStateOf<List<ChannelPlaylist>>(emptyList())
    var isLoadingAuthorPlaylists by mutableStateOf(false)
    var selectedChannelPlaylist by mutableStateOf<ChannelPlaylist?>(null)
    var channelPlaylistVideos by mutableStateOf<List<SearchResult>>(emptyList())
    var isLoadingChannelPlaylistVideos by mutableStateOf(false)
    var isLoadingMoreChannelPlaylistVideos by mutableStateOf(false)
    var hasMoreChannelPlaylistVideos by mutableStateOf(true)
    var channelPlaylistPage by mutableIntStateOf(1)
    var savingChannelPlaylistId by mutableStateOf<Long?>(null)

    // ── Pagination: Subscriptions ──
    var subsPage by mutableIntStateOf(1)
    var hasMoreSubsVideos by mutableStateOf(true)
    var isSubsLoadingMore by mutableStateOf(false)
    var isRefreshingSubs by mutableStateOf(false)

    // ── Load home ──
    fun loadHome(isLoadMore: Boolean) {
        scope.launch {
            if (isLoadMore) isHomeLoadingMore = true
            else { isRefreshingHome = true; homeVideos = emptyList() }

            try {
                val enabledGenres = settingsManager.enabledGenres.toList()
                val selectedGenres = if (enabledGenres.size > 4) {
                    enabledGenres.shuffled().take(4)
                } else enabledGenres

                val filmGenres = listOf("боевик", "комедия", "драма", "ужасы", "фантастика", "триллер", "детектив", "мелодрама")
                val queries = selectedGenres.map { genre ->
                    if (filmGenres.any { it.equals(genre, ignoreCase = true) }) {
                        "$genre фильм"
                    } else {
                        genre
                    }
                }.toMutableList()

                if (queries.isEmpty()) queries.add("популярное")

                val deferreds = queries.map { query ->
                    scope.async(Dispatchers.IO) {
                        try {
                            val targetPage = if (isLoadMore) (2..4).random() else 1
                            RetrofitClient.api.searchVideos(query, page = targetPage).results
                        } catch (e: Exception) {
                            Log.e("Rupoop", "Error fetching home genre query: $query", e)
                            emptyList<SearchResult>()
                        }
                    }
                }

                val allResults = deferreds.awaitAll().flatten().distinctBy { it.videoUrl }
                val newVideos = mainFeedRecommender.recommend(allResults)

                val updatedList = if (isLoadMore) (homeVideos + newVideos).distinctBy { it.videoUrl } else newVideos
                homeVideos = updatedList.take(200)
            } catch (e: Exception) {
                Log.e("Rupoop", "Error loading home", e)
            } finally {
                isRefreshingHome = false
                isHomeLoadingMore = false
            }
        }
    }

    // ── Load live streams ──
    fun loadLiveStreams(isLoadMore: Boolean) {
        scope.launch {
            if (isLoadMore) {
                isLiveLoadingMore = true
                livePage++
            } else {
                isRefreshingLive = true
                livePage = 1
                hasMoreLiveVideos = true
                liveVideos = emptyList()
            }

            try {
                val rutubeLiveDeferred = scope.async(Dispatchers.IO) {
                    try {
                        RetrofitClient.api.getLiveStreams(page = livePage, limit = 25).results.map {
                            it.copy(
                                duration = 0,
                                tags = listOf("live", "прямой эфир")
                            )
                        }
                    } catch (e: Exception) {
                        Log.e("Rupoop", "Error fetching official Rutube live streams", e)
                        emptyList<SearchResult>()
                    }
                }
                val vkDeferred = scope.async(Dispatchers.IO) {
                    try {
                        VkSearchEngine.searchLiveStreams("")
                    } catch (_: Exception) {
                        emptyList<SearchResult>()
                    }
                }
                val okDeferred = scope.async(Dispatchers.IO) {
                    try {
                        OkSearchEngine.search("прямой эфир")
                    } catch (_: Exception) {
                        emptyList<SearchResult>()
                    }
                }

                val rutubeRes = rutubeLiveDeferred.await()
                val vkRes = vkDeferred.await()
                val okRes = okDeferred.await()

                val combined = (rutubeRes + vkRes + okRes).distinctBy { it.videoUrl }
                val filtered = filterHiddenAndDisliked(combined)

                if (filtered.isEmpty()) {
                    hasMoreLiveVideos = false
                } else {
                    liveVideos = if (isLoadMore) {
                        (liveVideos + filtered).distinctBy { it.videoUrl }
                    } else {
                        filtered
                    }
                }
            } catch (e: Exception) {
                Log.e("Rupoop", "Error loading live streams", e)
                if (isLoadMore) livePage--
            } finally {
                isRefreshingLive = false
                isLiveLoadingMore = false
            }
        }
    }

    // ── Load Rutube Shorts ──
    fun loadShorts(isLoadMore: Boolean) {
        if (isLoadMore && (!hasMoreShortsVideos || isShortsLoadingMore)) return
        scope.launch {
            if (isLoadMore) {
                isShortsLoadingMore = true
                shortsPage++
            } else {
                isRefreshingShorts = true
                shortsPage = 1
                hasMoreShortsVideos = true
                shortsVideos = emptyList()
            }

            try {
                val resp = withContext(Dispatchers.IO) {
                    RetrofitClient.api.getShorts(
                        page = shortsPage,
                        limit = 20,
                        isNext = if (shortsPage > 1) true else null
                    )
                }
                val filtered = filterHiddenAndDisliked(resp.results)
                hasMoreShortsVideos = !resp.next.isNullOrBlank() && resp.results.isNotEmpty()
                if (filtered.isNotEmpty()) {
                    shortsVideos = if (isLoadMore) {
                        (shortsVideos + filtered).distinctBy { it.videoUrl }
                    } else {
                        filtered.distinctBy { it.videoUrl }
                    }
                } else if (isLoadMore && !hasMoreShortsVideos) {
                    hasMoreShortsVideos = false
                }
            } catch (e: Exception) {
                Log.e("Rupoop", "Error loading Rutube Shorts", e)
                if (isLoadMore && shortsPage > 1) shortsPage--
            } finally {
                isRefreshingShorts = false
                isShortsLoadingMore = false
            }
        }
    }

    // ── Fullscreen vertical Shorts player & Rutube native recommendations ──
    fun openShortsPlayer(video: SearchResult, sourceList: List<SearchResult>? = null) {
        shortsPlayerLoadJob?.cancel()
        val initialList = if (!sourceList.isNullOrEmpty()) {
            sourceList.distinctBy { it.videoUrl }
        } else {
            listOf(video)
        }
        val idx = initialList.indexOfFirst { it.videoUrl == video.videoUrl }
        val finalList = if (idx >= 0) initialList else listOf(video) + initialList
        val finalIdx = if (idx >= 0) idx else 0

        shortsPlayerQueue = finalList
        shortsPlayerInitialIndex = finalIdx
        shortsPlayerPage = 1
        hasMoreShortsPlayer = true
        isShortsPlayerLoadingMore = false
        isShortsPlayerOpen = true

        // Подгружаем нативные рекомендации Rutube Shorts по выбранному ролику
        val rutubeId = com.santiago43rus.rupoop.parser.UniversalVideoParser.extractRutubeId(video.videoUrl)
            ?: com.santiago43rus.rupoop.util.extractId(video.videoUrl)
        if (!rutubeId.isNullOrBlank()) {
            shortsPlayerLoadJob = scope.launch {
                isShortsPlayerLoadingMore = true
                try {
                    val resp = withContext(Dispatchers.IO) {
                        RetrofitClient.api.getShortsByVideo(
                            videoId = rutubeId,
                            limit = 20,
                            referer = "https://rutube.ru/shorts/$rutubeId/"
                        )
                    }
                    val filtered = filterHiddenAndDisliked(resp.results)
                    if (filtered.isNotEmpty()) {
                        val existingUrls = shortsPlayerQueue.mapTo(HashSet()) { it.videoUrl }
                        val toAppend = filtered.filter { existingUrls.add(it.videoUrl) }
                        if (toAppend.isNotEmpty()) {
                            shortsPlayerQueue = shortsPlayerQueue + toAppend
                        }
                    }
                    shortsPlayerPage = 2
                    hasMoreShortsPlayer = !resp.next.isNullOrBlank() || filtered.isNotEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("Rupoop", "Error loading Rutube Shorts recommendations for $rutubeId", e)
                } finally {
                    isShortsPlayerLoadingMore = false
                }
            }
        }
    }

    fun loadMoreShortsForPlayer(currentVideoId: String? = null) {
        if (isShortsPlayerLoadingMore) return
        shortsPlayerLoadJob = scope.launch {
            isShortsPlayerLoadingMore = true
            try {
                val existingUrls = shortsPlayerQueue.mapTo(HashSet()) { it.videoUrl }
                val collected = mutableListOf<SearchResult>()

                if (hasMoreShortsPlayer) {
                    val resp = withContext(Dispatchers.IO) {
                        RetrofitClient.api.getShorts(
                            page = shortsPlayerPage,
                            limit = 20,
                            isNext = shortsPlayerPage > 1
                        )
                    }
                    val filtered = filterHiddenAndDisliked(resp.results)
                    collected.addAll(filtered.filter { existingUrls.add(it.videoUrl) })
                    shortsPlayerPage++
                    hasMoreShortsPlayer = !resp.next.isNullOrBlank() && resp.results.isNotEmpty()
                }

                // Фолбэк: если общая лента выдала только дубликаты или закончилась — берём рекомендации по текущему ролику
                if (collected.isEmpty() && !currentVideoId.isNullOrBlank()) {
                    val recResp = withContext(Dispatchers.IO) {
                        RetrofitClient.api.getShortsByVideo(
                            videoId = currentVideoId,
                            limit = 20,
                            referer = "https://rutube.ru/shorts/$currentVideoId/"
                        )
                    }
                    val filteredRecs = filterHiddenAndDisliked(recResp.results)
                    collected.addAll(filteredRecs.filter { existingUrls.add(it.videoUrl) })
                    if (collected.isNotEmpty()) {
                        hasMoreShortsPlayer = true
                    }
                }

                if (collected.isNotEmpty()) {
                    shortsPlayerQueue = shortsPlayerQueue + collected
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Rupoop", "Error loading more Shorts for player", e)
            } finally {
                isShortsPlayerLoadingMore = false
            }
        }
    }

    fun removeShortFromPlayerQueue(videoUrl: String) {
        shortsPlayerQueue = shortsPlayerQueue.filterNot { it.videoUrl == videoUrl }
    }

    fun closeShortsPlayer() {
        shortsPlayerLoadJob?.cancel()
        shortsPlayerLoadJob = null
        isShortsPlayerOpen = false
    }

    // ── Load subscriptions ──
    fun loadSubscriptions(isLoadMore: Boolean) {
        scope.launch {
            if (isLoadMore) {
                isSubsLoadingMore = true
                subsPage++
            } else {
                isRefreshingSubs = true
                subsPage = 1
                hasMoreSubsVideos = true
                subscriptionVideos = emptyList()
            }

            val userRegistry = registryManager.registry
            if (userRegistry.subscriptions.isNotEmpty()) {
                try {
                    val allSubsVideos = mutableListOf<SearchResult>()
                    userRegistry.subscriptions.forEach { author ->
                        when (resolveAuthorPlatform(author)) {
                            "LORDFILM" -> Unit
                            "VK" -> {
                                if (subsPage == 1) {
                                    allSubsVideos.addAll(VkSearchEngine.getAuthorVideos(author, offset = 0).videos.take(20))
                                }
                            }
                            "OK" -> {
                                if (subsPage == 1) {
                                    allSubsVideos.addAll(OkSearchEngine.getAuthorVideos(author, page = 1).videos.take(20))
                                }
                            }
                            else -> {
                                val resp = if (author.id != null) {
                                    withContext(Dispatchers.IO) { RetrofitClient.api.getAuthorVideos(author.id.toString(), page = subsPage) }
                                } else {
                                    withContext(Dispatchers.IO) { RetrofitClient.api.searchVideos(author.name, page = subsPage) }
                                }
                                allSubsVideos.addAll(resp.results.filter {
                                    it.author?.name?.equals(author.name, ignoreCase = true) == true
                                })
                            }
                        }
                    }

                    if (allSubsVideos.isEmpty()) {
                        hasMoreSubsVideos = false
                    } else {
                        val sortedNewVideos = allSubsVideos.sortedByDescending { it.createdTs ?: "" }
                        val filteredNewVideos = filterHiddenAndDisliked(sortedNewVideos)
                        subscriptionVideos = if (isLoadMore) {
                            (subscriptionVideos + filteredNewVideos).distinctBy { it.videoUrl }
                        } else {
                            filteredNewVideos.distinctBy { it.videoUrl }
                        }
                    }
                } catch (e: Exception) {
                    Log.e("Rupoop", "Subs load error", e)
                    if (isLoadMore) subsPage--
                }
            } else {
                subscriptionVideos = emptyList()
                hasMoreSubsVideos = false
            }
            isRefreshingSubs = false
            isSubsLoadingMore = false
        }
    }

    // ── Load author videos ──
    fun loadAuthorVideos(author: Author, isLoadMore: Boolean, onAuthorSelected: (Author) -> Unit) {
        if (!isLoadMore || hasMoreAuthorVideos) {
            scope.launch {
                if (isLoadMore) {
                    isAuthorLoadingMore = true
                    authorPage++
                } else {
                    isRefreshingAuthor = true
                    authorPage = 1
                    hasMoreAuthorVideos = true
                    vkChannelOffset = 0
                    okChannelLastElement = null
                    okChannelGroupId = null
                    okChannelUrl = null
                    onAuthorSelected(author)
                    authorVideos = emptyList()
                    authorPlaylists = emptyList()
                    selectedChannelPlaylist = null
                    channelPlaylistVideos = emptyList()

                    onAuthorVisibleChanged(true)
                    if (getPlayerState() == PlayerState.FULL) setPlayerState(PlayerState.MINI)
                }
                try {
                    val platform = resolveAuthorPlatform(author)

                    val playlistsDeferred = if (!isLoadMore && platform == "RUTUBE" && author.id != null) {
                        isLoadingAuthorPlaylists = true
                        scope.async(Dispatchers.IO) {
                            try {
                                val collected = mutableListOf<ChannelPlaylist>()
                                var page = 1
                                var hasNext = true
                                while (hasNext && page <= 5) {
                                    val resp = RetrofitClient.api.getAuthorPlaylists(author.id.toString(), page = page)
                                    collected.addAll(resp.results.filter { !it.isHidden && it.videosCount > 0 })
                                    hasNext = resp.hasNext
                                    page++
                                }
                                collected.distinctBy { it.id }
                            } catch (e: Exception) {
                                Log.w("Rupoop", "Author playlists load error", e)
                                emptyList()
                            }
                        }
                    } else null

                    val rawResults: List<SearchResult> = when (platform) {
                        "LORDFILM" -> {
                            hasMoreAuthorVideos = false
                            LordfilmSearchEngine.getNovinki()
                        }
                        "VK" -> {
                            val vkPage = VkSearchEngine.getAuthorVideos(
                                author = author,
                                offset = if (isLoadMore) vkChannelOffset else 0
                            )
                            vkChannelOffset = if (isLoadMore) vkChannelOffset + vkPage.videos.size else vkPage.videos.size
                            hasMoreAuthorVideos = vkPage.hasMore
                            vkPage.videos
                        }
                        "OK" -> {
                            val okPage = OkSearchEngine.getAuthorVideos(
                                author = author,
                                page = authorPage,
                                lastElement = if (isLoadMore) okChannelLastElement else null,
                                groupId = if (isLoadMore) okChannelGroupId else null,
                                channelUrl = if (isLoadMore) okChannelUrl else author.url
                            )
                            okChannelLastElement = okPage.nextLastElement
                            okChannelGroupId = okPage.groupId
                            okChannelUrl = okPage.channelUrl
                            hasMoreAuthorVideos = okPage.hasMore
                            okPage.videos
                        }
                        else -> {
                            val resp = if (author.id != null) {
                                withContext(Dispatchers.IO) { RetrofitClient.api.getAuthorVideos(author.id.toString(), ordering = getAuthorSortOrder(), page = authorPage) }
                            } else {
                                withContext(Dispatchers.IO) { RetrofitClient.api.searchVideos(author.name, page = authorPage) }
                            }
                            if (resp.results.isEmpty()) {
                                hasMoreAuthorVideos = false
                            }
                            resp.results
                        }
                    }

                    if (playlistsDeferred != null) {
                        authorPlaylists = playlistsDeferred.await()
                        isLoadingAuthorPlaylists = false
                    }

                    if (rawResults.isEmpty()) {
                        hasMoreAuthorVideos = false
                    } else {
                        val filteredNewVideos = filterHiddenAndDisliked(rawResults)
                        val combined = if (isLoadMore) (authorVideos + filteredNewVideos) else filteredNewVideos
                        val deduped = combined.distinctBy { it.videoUrl }
                        val sortOrder = getAuthorSortOrder()
                        authorVideos = when (sortOrder) {
                            "publication_ts" -> deduped.sortedWith(
                                compareBy<SearchResult> { it.publicationTs ?: it.createdTs ?: "9999" }
                            )
                            "-hits" -> deduped.sortedByDescending { it.hits ?: 0 }
                            "-duration" -> deduped.sortedByDescending { it.duration ?: 0 }
                            else -> if (platform == "OK") {
                                deduped
                            } else {
                                deduped.sortedWith(
                                    compareByDescending<SearchResult> { it.publicationTs ?: "" }
                                        .thenByDescending { it.createdTs ?: "" }
                                )
                            }
                        }
                    }
                } catch (e: Exception) {
                    Log.e("Rupoop", "Author videos error", e)
                    if (isLoadMore) authorPage--
                } finally {
                    isRefreshingAuthor = false
                    isAuthorLoadingMore = false
                    isLoadingAuthorPlaylists = false
                }
            }
        }
    }

    private fun resolveAuthorPlatform(author: Author): String = author.platform?.uppercase() ?: when {
        author.name.equals("Lordfilm", ignoreCase = true) || author.avatarUrl?.contains("lordfilm") == true -> "LORDFILM"
        author.avatarUrl?.contains("ok.ru") == true || author.avatarUrl?.contains("okcdn") == true || author.url?.contains("ok.ru") == true -> "OK"
        author.avatarUrl?.contains("vk.com") == true || author.avatarUrl?.contains("userapi") == true || author.url?.contains("vk.com") == true || author.url?.contains("vkvideo") == true -> "VK"
        else -> "RUTUBE"
    }

    fun openChannelPlaylist(playlist: ChannelPlaylist) {
        selectedChannelPlaylist = playlist
        channelPlaylistVideos = emptyList()
        channelPlaylistPage = 1
        hasMoreChannelPlaylistVideos = true
        loadChannelPlaylistVideos(isLoadMore = false)
    }

    fun closeChannelPlaylist() {
        selectedChannelPlaylist = null
        channelPlaylistVideos = emptyList()
    }

    fun loadChannelPlaylistVideos(isLoadMore: Boolean) {
        val pl = selectedChannelPlaylist ?: return
        if (isLoadMore && (!hasMoreChannelPlaylistVideos || isLoadingMoreChannelPlaylistVideos)) return

        scope.launch {
            if (isLoadMore) {
                isLoadingMoreChannelPlaylistVideos = true
                channelPlaylistPage++
            } else {
                isLoadingChannelPlaylistVideos = true
                channelPlaylistPage = 1
                hasMoreChannelPlaylistVideos = true
            }
            try {
                val resp = withContext(Dispatchers.IO) {
                    RetrofitClient.api.getPlaylistVideos(pl.id.toString(), page = channelPlaylistPage)
                }
                val filtered = filterHiddenAndDisliked(resp.results)
                hasMoreChannelPlaylistVideos = resp.hasNext && resp.results.isNotEmpty()
                channelPlaylistVideos = if (isLoadMore) {
                    (channelPlaylistVideos + filtered).distinctBy { it.videoUrl }
                } else {
                    filtered.distinctBy { it.videoUrl }
                }
            } catch (e: Exception) {
                Log.e("Rupoop", "Channel playlist videos load error", e)
                if (isLoadMore) channelPlaylistPage--
                hasMoreChannelPlaylistVideos = false
            } finally {
                isLoadingChannelPlaylistVideos = false
                isLoadingMoreChannelPlaylistVideos = false
            }
        }
    }

    suspend fun fetchAllChannelPlaylistVideos(playlistId: Long): List<SearchResult> = withContext(Dispatchers.IO) {
        val all = mutableListOf<SearchResult>()
        var page = 1
        var hasNext = true
        while (hasNext && page <= 20) {
            val resp = RetrofitClient.api.getPlaylistVideos(playlistId.toString(), page = page)
            all.addAll(resp.results)
            hasNext = resp.hasNext && resp.results.isNotEmpty()
            page++
        }
        all.distinctBy { it.videoUrl }
    }
}
