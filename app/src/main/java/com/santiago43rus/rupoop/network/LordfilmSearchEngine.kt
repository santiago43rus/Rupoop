package com.santiago43rus.rupoop.network

import android.util.Log
import com.santiago43rus.rupoop.data.Author
import com.santiago43rus.rupoop.data.SearchResult
import com.santiago43rus.rupoop.util.HtmlTextUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.FormBody
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

object LordfilmSearchEngine {

    private const val TAG = "LordfilmSearchEngine"
    private const val MIRROR_COOLDOWN_MS = 90_000L
    private const val CONSECUTIVE_FAIL_THRESHOLD = 2
    private const val FAST_ENOUGH_RESULTS = 12
    private const val GRACE_WINDOW_RICH_MS = 450L
    private const val GRACE_WINDOW_SPARSE_MS = 900L

    private val SEARCH_MIRRORS = listOf(
        "https://lordserials.bz/index.php?do=search",
        "https://lordserials.fan/index.php?do=search",
        "https://lordfilm.org/index.php?do=search",
        "https://lordserial.show/index.php?do=search",
        "https://lordfilm.top/index.php?do=search"
    )

    private val GET_SEARCH_MIRRORS = listOf(
        "https://lordfilm.info/search?q=" to "https://lordfilm.info"
    )

    private val FAST_SEARCH_HOST = "https://lordfilm.top"

    private val NOVINKI_URLS = listOf(
        "https://lordserials.bz/" to "https://lordserials.bz",
        "https://lordserials.fan/" to "https://lordserials.fan",
        "https://lordfilm.org/" to "https://lordfilm.org",
        "https://lordfilm.info/" to "https://lordfilm.info",
        "https://lordfilm.top/films/" to "https://lordfilm.top"
    )

    private val NOISE_WORDS = setOf(
        "сериал", "сериалы", "фильм", "фильмы", "мультфильм", "мультсериал",
        "смотреть", "онлайн", "бесплатно", "hd", "hd720", "hd1080",
        "хорошем", "качестве", "все", "серии", "сезон", "сезоны",
        "lordfilm", "lordserials", "lordserial", "лордфильм", "лордсериалс", "лордсериал"
    )

    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val YEAR_REGEX = Regex("""^(19|20)\d{2}$""")

    // Precompiled card & attribute patterns (zero per-card compilation overhead)
    private val ITEM_TITLE_HREF_1 = Pattern.compile(
        """<a[^>]+class=["'][^"']*item__title[^"']*["'][^>]+href=["']([^"']+)["']""",
        Pattern.CASE_INSENSITIVE
    )
    private val ITEM_TITLE_HREF_2 = Pattern.compile(
        """<a[^>]+href=["']([^"']+)["'][^>]+class=["'][^"']*item__title[^"']*["']""",
        Pattern.CASE_INSENSITIVE
    )
    private val ITEM_TITLE_TEXT = Pattern.compile(
        """<a[^>]+class=["'][^"']*item__title[^"']*["'][^>]*>(.*?)</a>""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )
    private val TH_IN_HREF_1 = Pattern.compile(
        """<a[^>]+class=["'][^"']*th-in[^"']*["'][^>]+href=["']([^"']+)["']""",
        Pattern.CASE_INSENSITIVE
    )
    private val TH_IN_HREF_2 = Pattern.compile(
        """<a[^>]+href=["']([^"']+)["'][^>]+class=["'][^"']*th-in[^"']*["']""",
        Pattern.CASE_INSENSITIVE
    )
    private val TH_TITLE_TEXT = Pattern.compile(
        """<div[^>]+class=["'][^"']*th-title[^"']*["'][^>]*>(.*?)</div>""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )
    private val FS_RESULT_PATTERN = Pattern.compile(
        """(<a[^>]+class=["'][^"']*fs-result[^"']*["'][^>]*>)(.*?)</a>""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )
    private val FS_TITLE_PATTERN = Pattern.compile(
        """class=["'][^"']*fs-result__title[^"']*["'][^>]*>(.*?)</""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )
    private val NETWORK_ITEM_PATTERN = Pattern.compile(
        """(<a[^>]+class=["'][^"']*network__item[^"']*["'][^>]*>)(.*?)</a>""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )
    private val NETWORK_TITLE_PATTERN = Pattern.compile(
        """class=["'][^"']*top__title[^"']*["'][^>]*>(.*?)</""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )
    private val INFO_HTML_HREF_PATTERN = Pattern.compile(
        """<a[^>]+href=["']([^"']+\.html)["']""",
        Pattern.CASE_INSENSITIVE
    )
    private val INFO_TITLE_PATTERN = Pattern.compile(
        """<h3[^>]*class=["'][^"']*item__title[^"']*["'][^>]*>\s*<a[^>]*>(.*?)</a>""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )
    private val ANY_HREF_PATTERN = Pattern.compile(
        """<a[^>]+href=["']([^"']+)["']""",
        Pattern.CASE_INSENSITIVE
    )
    private val HREF_ATTR_PATTERN = Pattern.compile(
        """href=["']([^"']+)["']""",
        Pattern.CASE_INSENSITIVE
    )
    private val IMG_TAG_PATTERN = Pattern.compile(
        """<img\b[^>]*>""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )
    private val IMG_ALT_PATTERN = Pattern.compile(
        """\balt=["']([^"']+)["']""",
        Pattern.CASE_INSENSITIVE
    )
    private val IMG_DATA_SRC_PATTERN = Pattern.compile(
        """\bdata-src=["']([^"']+)["']""",
        Pattern.CASE_INSENSITIVE
    )
    private val IMG_SRC_PATTERN = Pattern.compile(
        """\bsrc=["']([^"']+)["']""",
        Pattern.CASE_INSENSITIVE
    )

    private val LORDFILM_AUTHOR = Author(name = "Lordfilm", platform = "LORDFILM")

    private data class MirrorHealth(
        val avgLatencyMs: Long = 1000L,
        val consecutiveFailures: Int = 0,
        val deadUntilMs: Long = 0L
    )

    private val mirrorHealth = ConcurrentHashMap<String, MirrorHealth>()

    private fun recordMirrorSuccess(key: String, latencyMs: Long) {
        synchronized(mirrorHealth) {
            val prev = mirrorHealth[key]
            val avg = if (prev == null) latencyMs else (prev.avgLatencyMs * 3 + latencyMs) / 4
            mirrorHealth[key] = MirrorHealth(avgLatencyMs = avg, consecutiveFailures = 0, deadUntilMs = 0L)
        }
    }

    private fun recordMirrorFailure(key: String) {
        val now = System.currentTimeMillis()
        synchronized(mirrorHealth) {
            val prev = mirrorHealth[key]
            val fails = (prev?.consecutiveFailures ?: 0) + 1
            val deadUntil = if (fails >= CONSECUTIVE_FAIL_THRESHOLD) now + MIRROR_COOLDOWN_MS else 0L
            mirrorHealth[key] = MirrorHealth(
                avgLatencyMs = prev?.avgLatencyMs ?: 5000L,
                consecutiveFailures = fails,
                deadUntilMs = deadUntil
            )
        }
    }

    private fun isHealthy(key: String, now: Long): Boolean {
        val h = mirrorHealth[key] ?: return true
        return h.deadUntilMs <= now
    }

    private fun latencyHint(key: String): Long = mirrorHealth[key]?.avgLatencyMs ?: 1000L

    suspend fun search(query: String): List<SearchResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val initialLists = runSearchAcrossMirrors(trimmed)
        val cleaned = cleanSearchQuery(trimmed)
        val combinedInitial = interleaveAndRankResults(initialLists, trimmed)

        if (cleaned.isNotEmpty() && cleaned != trimmed && cleaned.length >= 2) {
            val cleanedLower = cleaned.lowercase()
            val hasGoodMatch = combinedInitial.any { it.title.lowercase().contains(cleanedLower) }
            if (combinedInitial.isEmpty() || !hasGoodMatch) {
                val fallbackLists = runSearchAcrossMirrors(cleaned)
                return@withContext interleaveAndRankResults(initialLists + fallbackLists, cleaned)
            }
        }

        return@withContext combinedInitial
    }

    /**
     * Queries healthy mirrors in parallel (fastest-first) using cancellable OkHttp calls.
     * Once the first non-empty mirror responds, waits only a short grace window for additional
     * mirrors and immediately cancels any remaining slow/dead mirrors.
     */
    private suspend fun runSearchAcrossMirrors(query: String): List<List<SearchResult>> = coroutineScope {
        val now = System.currentTimeMillis()

        data class MirrorTask(val key: String, val run: suspend () -> List<SearchResult>)

        val allTasks = ArrayList<MirrorTask>(SEARCH_MIRRORS.size + GET_SEARCH_MIRRORS.size + 1)
        for (endpoint in SEARCH_MIRRORS) {
            allTasks.add(MirrorTask(endpoint) { searchDleMirror(endpoint, query) })
        }
        for ((prefix, hostDomain) in GET_SEARCH_MIRRORS) {
            allTasks.add(MirrorTask(prefix) { searchGetMirror(prefix, hostDomain, query) })
        }
        allTasks.add(MirrorTask("fast:$FAST_SEARCH_HOST") { searchFastSearchMirror(FAST_SEARCH_HOST, query) })

        val healthyTasks = allTasks.filter { isHealthy(it.key, now) }
        val selectedTasks = (if (healthyTasks.isNotEmpty()) healthyTasks else allTasks)
            .sortedBy { latencyHint(it.key) }

        val channel = Channel<List<SearchResult>>(capacity = Channel.UNLIMITED)
        val jobs = selectedTasks.map { task ->
            launch {
                val startNs = System.nanoTime()
                val res = try {
                    task.run()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    recordMirrorFailure(task.key)
                    Log.w(TAG, "Lordfilm mirror ${task.key} failed", e)
                    emptyList()
                }
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                if (res.isNotEmpty()) {
                    recordMirrorSuccess(task.key, elapsedMs)
                }
                channel.trySend(res)
            }
        }

        val collected = ArrayList<List<SearchResult>>(selectedTasks.size)
        var totalCards = 0
        var remaining = selectedTasks.size

        try {
            // Phase 1: Wait for the first non-empty mirror response (or all finishing)
            while (remaining > 0 && totalCards == 0) {
                val res = channel.receive()
                remaining--
                if (res.isNotEmpty()) {
                    collected.add(res)
                    totalCards += res.size
                }
            }

            // Phase 2: Short grace window to merge extra fast mirrors, then cancel slow ones
            if (remaining > 0 && totalCards > 0) {
                val deadlineMs = System.currentTimeMillis() +
                    if (totalCards >= FAST_ENOUGH_RESULTS) GRACE_WINDOW_RICH_MS else GRACE_WINDOW_SPARSE_MS

                while (remaining > 0) {
                    val leftMs = deadlineMs - System.currentTimeMillis()
                    if (leftMs <= 0L) break
                    val res = withTimeoutOrNull(leftMs) { channel.receive() } ?: break
                    remaining--
                    if (res.isNotEmpty()) {
                        collected.add(res)
                        totalCards += res.size
                    }
                }
            }
        } finally {
            // Immediately cancel any slow/hung mirrors (aborts their OkHttp sockets via Call.cancel())
            for (job in jobs) {
                if (job.isActive) job.cancel()
            }
            channel.close()
        }

        collected
    }

    internal fun cleanSearchQuery(query: String): String {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return trimmed
        val parts = trimmed.split(WHITESPACE_REGEX)
        val kept = ArrayList<String>(parts.size)
        for (token in parts) {
            val lower = token.lowercase().trim(',', '.', '!', '?', ':', ';', '"', '\'', '(', ')')
            if (lower.isNotBlank() && lower !in NOISE_WORDS && !YEAR_REGEX.matches(lower)) {
                kept.add(token)
            }
        }
        return if (kept.isNotEmpty()) kept.joinToString(" ") else trimmed
    }

    suspend fun getNovinki(): List<SearchResult> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val healthy = NOVINKI_URLS.filter { isHealthy("novinki:${it.second}", now) }
        val targets = (if (healthy.isNotEmpty()) healthy else NOVINKI_URLS)
            .sortedBy { latencyHint("novinki:${it.second}") }

        val lists = coroutineScope {
            val channel = Channel<List<SearchResult>>(capacity = Channel.UNLIMITED)
            val jobs = targets.map { (url, hostDomain) ->
                launch {
                    val key = "novinki:$hostDomain"
                    val startNs = System.nanoTime()
                    val res = try {
                        val request = Request.Builder()
                            .url(url)
                            .header("User-Agent", SearchHttpClient.DESKTOP_USER_AGENT)
                            .get()
                            .build()
                        val response = SearchHttpClient.mirrorClient.fetchTextCancellable(request)
                        if (response.isSuccessful && response.body.isNotEmpty()) {
                            parseCardsFromHtml(response.body, hostDomain)
                        } else {
                            emptyList()
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        recordMirrorFailure(key)
                        Log.w(TAG, "Lordfilm novinki fetch failed for $url", e)
                        emptyList()
                    }
                    if (res.isNotEmpty()) {
                        recordMirrorSuccess(key, (System.nanoTime() - startNs) / 1_000_000L)
                    }
                    channel.trySend(res)
                }
            }

            val out = ArrayList<List<SearchResult>>(targets.size)
            var total = 0
            var remaining = targets.size
            try {
                while (remaining > 0 && total == 0) {
                    val res = channel.receive()
                    remaining--
                    if (res.isNotEmpty()) {
                        out.add(res)
                        total += res.size
                    }
                }
                if (remaining > 0 && total > 0) {
                    val deadlineMs = System.currentTimeMillis() + GRACE_WINDOW_RICH_MS
                    while (remaining > 0) {
                        val leftMs = deadlineMs - System.currentTimeMillis()
                        if (leftMs <= 0L) break
                        val res = withTimeoutOrNull(leftMs) { channel.receive() } ?: break
                        remaining--
                        if (res.isNotEmpty()) {
                            out.add(res)
                            total += res.size
                        }
                    }
                }
            } finally {
                for (job in jobs) {
                    if (job.isActive) job.cancel()
                }
                channel.close()
            }
            out
        }
        return@withContext interleaveDistinct(lists)
    }

    private suspend fun searchDleMirror(endpoint: String, query: String): List<SearchResult> {
        val formBody = FormBody.Builder()
            .add("do", "search")
            .add("subaction", "search")
            .add("search_start", "0")
            .add("full_search", "0")
            .add("result_from", "1")
            .add("story", query)
            .build()

        val hostDomain = endpoint.substringBefore("/index.php")
        val request = Request.Builder()
            .url(endpoint)
            .header("User-Agent", SearchHttpClient.DESKTOP_USER_AGENT)
            .header("Referer", "$hostDomain/")
            .post(formBody)
            .build()

        val response = SearchHttpClient.mirrorClient.fetchTextCancellable(request)
        if (!response.isSuccessful || response.body.isEmpty()) return emptyList()
        return parseCardsFromHtml(response.body, response.finalHost.ifBlank { hostDomain })
    }

    private suspend fun searchGetMirror(prefix: String, hostDomain: String, query: String): List<SearchResult> {
        val encoded = URLEncoder.encode(query, "UTF-8")
        val request = Request.Builder()
            .url("$prefix$encoded")
            .header("User-Agent", SearchHttpClient.DESKTOP_USER_AGENT)
            .header("Referer", "$hostDomain/")
            .get()
            .build()

        val response = SearchHttpClient.mirrorClient.fetchTextCancellable(request)
        if (!response.isSuccessful || response.body.isEmpty()) return emptyList()
        return parseCardsFromHtml(response.body, response.finalHost.ifBlank { hostDomain })
    }

    private suspend fun searchFastSearchMirror(hostDomain: String, query: String): List<SearchResult> {
        val formBody = FormBody.Builder()
            .add("query", query)
            .add("skin", "LordFilm-Remaster")
            .add("user_hash", "")
            .build()

        val request = Request.Builder()
            .url("$hostDomain/engine/ajax/controller.php?mod=search")
            .header("User-Agent", SearchHttpClient.DESKTOP_USER_AGENT)
            .header("Referer", "$hostDomain/")
            .header("X-Requested-With", "XMLHttpRequest")
            .post(formBody)
            .build()

        val response = SearchHttpClient.mirrorClient.fetchTextCancellable(request)
        if (!response.isSuccessful || response.body.isEmpty()) return emptyList()
        return parseCardsFromHtml(response.body, hostDomain)
    }

    internal fun isAdProneMirror(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("lordfilm.top")
    }

    internal fun mirrorPreferenceScore(url: String): Int {
        val lower = url.lowercase()
        return when {
            lower.contains("lordserials.bz") || lower.contains("lordserials.fan") -> 6
            lower.contains("lordfilm.org") -> 5
            lower.contains("lordfilm.info") -> 2
            lower.contains("lordfilm.top") -> 0
            else -> 3
        }
    }

    /**
     * Finds alternative Lordfilm mirror URLs for the same title on mirrors that provide
     * clean non-Collaps players (CdnVideoHub / ShizaHD / Balancer-API).
     */
    suspend fun findCleanAlternativeUrls(title: String, excludeUrl: String): List<String> = withContext(Dispatchers.IO) {
        val cleaned = cleanSearchQuery(title)
            .replace(Regex("""\([^)]*\)"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (cleaned.length < 2) return@withContext emptyList()

        val excludeNorm = excludeUrl.substringBefore("?").trimEnd('/').lowercase()
        val results = search(cleaned)
        val qLower = cleaned.lowercase()
        val qTokens = qLower.split(WHITESPACE_REGEX).filter { it.length >= 2 }

        results
            .filter { item ->
                val itemNorm = item.videoUrl.substringBefore("?").trimEnd('/').lowercase()
                if (itemNorm == excludeNorm || isAdProneMirror(item.videoUrl)) return@filter false
                val tLower = item.title.lowercase()
                tLower.contains(qLower) || (qTokens.isNotEmpty() && qTokens.all { tLower.contains(it) })
            }
            .sortedByDescending { mirrorPreferenceScore(it.videoUrl) }
            .map { it.videoUrl }
            .distinct()
            .take(3)
    }

    internal fun interleaveAndRankResults(lists: List<List<SearchResult>>, query: String): List<SearchResult> {
        val interleaved = interleaveDistinct(lists)
        if (interleaved.size <= 1) return interleaved

        val qLower = query.lowercase().trim()
        val tokens = qLower.split(WHITESPACE_REGEX).filter { it.length >= 2 }
        if (tokens.isEmpty()) return interleaved

        val tokenCount = tokens.size
        return interleaved.sortedByDescending { item ->
            val tLower = item.title.lowercase()
            var score = when {
                tLower == qLower -> 100
                tLower.startsWith(qLower) -> 70
                tLower.contains(qLower) -> 50
                else -> 0
            }
            var matched = 0
            for (tok in tokens) {
                if (tLower.contains(tok)) matched++
            }
            score += matched * 10
            if (matched == tokenCount) score += 20
            score += mirrorPreferenceScore(item.videoUrl)
            score
        }
    }

    private fun interleaveDistinct(lists: List<List<SearchResult>>): List<SearchResult> {
        if (lists.isEmpty()) return emptyList()
        var total = 0
        var maxLen = 0
        for (l in lists) {
            val s = l.size
            total += s
            if (s > maxLen) maxLen = s
        }
        if (total == 0) return emptyList()

        val out = ArrayList<SearchResult>(total)
        val seenUrls = HashSet<String>(total * 2)
        for (i in 0 until maxLen) {
            for (l in lists) {
                if (i < l.size) {
                    val item = l[i]
                    if (seenUrls.add(item.videoUrl)) {
                        out.add(item)
                    }
                }
            }
        }
        return out
    }

    fun parseCardsFromHtml(html: String, hostDomain: String): List<SearchResult> {
        if (html.isBlank()) return emptyList()

        val hasExpandLink = html.contains("item expand-link", ignoreCase = true)
        val hasThItem = html.contains("th-item", ignoreCase = true)
        val hasFsResult = html.contains("fs-result", ignoreCase = true)
        val hasNetworkItem = html.contains("network__item", ignoreCase = true)
        val hasItemCover = !hasExpandLink && html.contains("item__cover", ignoreCase = true)

        if (!hasExpandLink && !hasThItem && !hasFsResult && !hasNetworkItem && !hasItemCover) {
            return emptyList()
        }

        val normalizedHost = hostDomain.trimEnd('/')
        val list = ArrayList<SearchResult>(24)
        val seenUrls = HashSet<String>(48)

        // 1. Standard Lordfilm cards (<div class="item expand-link"> ... </div>)
        if (hasExpandLink) {
            forEachDivBlock(html, "item expand-link", 3500) { block ->
                val href = matchFirst(ITEM_TITLE_HREF_1, block)
                    ?: matchFirst(ITEM_TITLE_HREF_2, block)
                    ?: extractFirstValidHref(block)
                    ?: return@forEachDivBlock

                val fullUrl = resolveCardUrl(normalizedHost, href)
                if (!seenUrls.add(fullUrl)) return@forEachDivBlock

                val rawTitle = extractImgAttr(block, IMG_ALT_PATTERN)?.takeIf { it.isNotBlank() }
                    ?: matchFirst(ITEM_TITLE_TEXT, block)
                    ?: return@forEachDivBlock
                val title = HtmlTextUtils.unescapeHtml(rawTitle)
                if (title.isBlank()) return@forEachDivBlock

                val rawPoster = extractImgAttr(block, IMG_DATA_SRC_PATTERN)
                    ?: extractImgAttr(block, IMG_SRC_PATTERN)
                val poster = if (!rawPoster.isNullOrBlank()) resolveCardUrl(normalizedHost, rawPoster) else null

                list.add(SearchResult(videoUrl = fullUrl, title = title, thumbnailUrl = poster, author = LORDFILM_AUTHOR, duration = null))
            }
        }

        // 2. Lordserials cards (<div class="th-item"> ... <a class="th-in" href="..."> ...)
        if (hasThItem) {
            forEachDivBlock(html, "th-item", 3500) { block ->
                val href = matchFirst(TH_IN_HREF_1, block)
                    ?: matchFirst(TH_IN_HREF_2, block)
                    ?: extractFirstValidHref(block)
                    ?: return@forEachDivBlock

                val fullUrl = resolveCardUrl(normalizedHost, href)
                if (!seenUrls.add(fullUrl)) return@forEachDivBlock

                val rawTitle = extractImgAttr(block, IMG_ALT_PATTERN)
                    ?: matchFirst(TH_TITLE_TEXT, block)
                    ?: return@forEachDivBlock
                val title = HtmlTextUtils.unescapeHtml(rawTitle)
                if (title.isBlank()) return@forEachDivBlock

                val rawPoster = extractImgAttr(block, IMG_DATA_SRC_PATTERN)
                    ?: extractImgAttr(block, IMG_SRC_PATTERN)
                val poster = if (!rawPoster.isNullOrBlank()) resolveCardUrl(normalizedHost, rawPoster) else null

                list.add(SearchResult(videoUrl = fullUrl, title = title, thumbnailUrl = poster, author = LORDFILM_AUTHOR, duration = null))
            }
        }

        // 3. DLE FastSearch cards (<a href="..." class="fs-result"> ... </a>)
        if (hasFsResult) {
            val mFs = FS_RESULT_PATTERN.matcher(html)
            while (mFs.find()) {
                val openTag = mFs.group(1) ?: continue
                val inner = mFs.group(2) ?: ""
                val href = matchFirst(HREF_ATTR_PATTERN, openTag) ?: continue
                val fullUrl = resolveCardUrl(normalizedHost, href)
                if (!seenUrls.add(fullUrl)) continue

                val rawTitle = matchFirst(FS_TITLE_PATTERN, inner)
                    ?: extractImgAttr(inner, IMG_ALT_PATTERN)
                    ?: continue
                val title = HtmlTextUtils.unescapeHtml(rawTitle)
                if (title.isBlank()) continue

                val rawPoster = extractImgAttr(inner, IMG_DATA_SRC_PATTERN)
                    ?: extractImgAttr(inner, IMG_SRC_PATTERN)
                val poster = if (!rawPoster.isNullOrBlank()) resolveCardUrl(normalizedHost, rawPoster) else null

                list.add(SearchResult(videoUrl = fullUrl, title = title, thumbnailUrl = poster, author = LORDFILM_AUTHOR, duration = null))
            }
        }

        // 4. Lordserial.show cards (<a class="network__item ..." href="..."> ... </a>)
        if (hasNetworkItem) {
            val mNet = NETWORK_ITEM_PATTERN.matcher(html)
            while (mNet.find()) {
                val openTag = mNet.group(1) ?: continue
                val inner = mNet.group(2) ?: ""
                val href = matchFirst(HREF_ATTR_PATTERN, openTag) ?: continue
                val fullUrl = resolveCardUrl(normalizedHost, href)
                if (!seenUrls.add(fullUrl)) continue

                val rawTitle = matchFirst(NETWORK_TITLE_PATTERN, inner)
                    ?: extractImgAttr(inner, IMG_ALT_PATTERN)
                    ?: continue
                val title = HtmlTextUtils.unescapeHtml(rawTitle)
                if (title.isBlank()) continue

                val rawPoster = extractImgAttr(inner, IMG_DATA_SRC_PATTERN)
                    ?: extractImgAttr(inner, IMG_SRC_PATTERN)
                val poster = if (!rawPoster.isNullOrBlank()) resolveCardUrl(normalizedHost, rawPoster) else null

                list.add(SearchResult(videoUrl = fullUrl, title = title, thumbnailUrl = poster, author = LORDFILM_AUTHOR, duration = null))
            }
        }

        // 5. Lordfilm.info cards (<div class="item__cover"> ... <a href="..." class="item__play"> ...)
        if (hasItemCover) {
            forEachDivBlock(html, "item__cover", 2500) { block ->
                val href = matchFirst(INFO_HTML_HREF_PATTERN, block)
                    ?: extractFirstValidHref(block)
                    ?: return@forEachDivBlock

                val fullUrl = resolveCardUrl(normalizedHost, href)
                if (!seenUrls.add(fullUrl)) return@forEachDivBlock

                val rawTitle = extractImgAttr(block, IMG_ALT_PATTERN)?.takeIf { it.isNotBlank() }
                    ?: matchFirst(INFO_TITLE_PATTERN, block)
                    ?: return@forEachDivBlock
                val title = HtmlTextUtils.unescapeHtml(rawTitle)
                if (title.isBlank()) return@forEachDivBlock

                val rawPoster = extractImgAttr(block, IMG_DATA_SRC_PATTERN)
                    ?: extractImgAttr(block, IMG_SRC_PATTERN)
                val poster = if (!rawPoster.isNullOrBlank()) resolveCardUrl(normalizedHost, rawPoster) else null

                list.add(SearchResult(videoUrl = fullUrl, title = title, thumbnailUrl = poster, author = LORDFILM_AUTHOR, duration = null))
            }
        }

        return list
    }

    /**
     * Scans `<div ... class="...<classToken>..." ...>` blocks directly via indexOf
     * without running a regex split across the entire HTML document.
     */
    private inline fun forEachDivBlock(
        html: String,
        classToken: String,
        maxBlockLen: Int,
        action: (String) -> Unit
    ) {
        val htmlLen = html.length
        var searchFrom = 0
        while (searchFrom < htmlLen) {
            val classIdx = html.indexOf(classToken, searchFrom, ignoreCase = true)
            if (classIdx < 0) break

            val divStart = html.lastIndexOf("<div", classIdx, ignoreCase = true)
            val tagEnd = html.indexOf('>', classIdx)
            if (divStart < 0 || tagEnd < 0 || classIdx - divStart > 200) {
                searchFrom = classIdx + classToken.length
                continue
            }

            // Ensure classToken appears inside a class="..." attribute of this <div>
            val openTag = html.substring(divStart, tagEnd + 1)
            val classAttrIdx = openTag.indexOf("class=", ignoreCase = true)
            if (classAttrIdx < 0 || divStart + classAttrIdx > classIdx) {
                searchFrom = tagEnd + 1
                continue
            }

            val nextTokenIdx = html.indexOf(classToken, tagEnd + 1, ignoreCase = true)
            val blockEnd = minOf(
                htmlLen,
                tagEnd + 1 + maxBlockLen,
                if (nextTokenIdx > tagEnd) nextTokenIdx else htmlLen
            )
            action(html.substring(tagEnd + 1, blockEnd))
            searchFrom = tagEnd + 1
        }
    }

    private fun extractFirstValidHref(block: String): String? {
        val m = ANY_HREF_PATTERN.matcher(block)
        while (m.find()) {
            val href = m.group(1)?.trim() ?: continue
            if (href.isBlank() || href.startsWith('#') || href.startsWith("javascript:", true)) continue
            if (href.contains("/user/") || href.contains("index.php?do=")) continue
            return href
        }
        return null
    }

    private fun extractImgAttr(block: String, attrPattern: Pattern): String? {
        val imgMatcher = IMG_TAG_PATTERN.matcher(block)
        while (imgMatcher.find()) {
            val imgTag = imgMatcher.group(0) ?: continue
            val valMatch = attrPattern.matcher(imgTag)
            if (valMatch.find()) {
                val value = valMatch.group(1)?.trim()
                if (!value.isNullOrBlank() && !value.startsWith("data:image")) {
                    return value
                }
            }
        }
        return null
    }

    private fun matchFirst(pattern: Pattern, text: String): String? {
        val m = pattern.matcher(text)
        return if (m.find()) m.group(1) else null
    }

    private fun resolveCardUrl(hostDomain: String, rawUrl: String): String {
        val trimmed = rawUrl.trim()
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> "$hostDomain$trimmed"
            else -> "$hostDomain/$trimmed"
        }
    }
}
