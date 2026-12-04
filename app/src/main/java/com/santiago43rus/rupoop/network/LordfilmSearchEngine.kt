package com.santiago43rus.rupoop.network

import android.util.Log
import com.santiago43rus.rupoop.data.Author
import com.santiago43rus.rupoop.data.SearchResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

object LordfilmSearchEngine {

    private const val TAG = "LordfilmSearchEngine"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val SEARCH_MIRRORS = listOf(
        "https://lordfilm.org/index.php?do=search",
        "https://lordserials.online/index.php?do=search",
        "https://lordserials.bz/index.php?do=search",
        "https://lordserials.fan/index.php?do=search",
        "https://lordserial.show/index.php?do=search",
        "https://lordfilm.top/index.php?do=search"
    )

    private val GET_SEARCH_MIRRORS = listOf(
        "https://lordfilm.info/search?q=" to "https://lordfilm.info"
    )

    suspend fun search(query: String): List<SearchResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val initialLists = runSearchAcrossMirrors(trimmed)
        val cleaned = cleanSearchQuery(trimmed)
        val combinedInitial = interleaveAndRankResults(initialLists, trimmed)

        if (cleaned.isNotEmpty() && cleaned != trimmed && cleaned.length >= 2) {
            val hasGoodMatch = combinedInitial.any { it.title.lowercase().contains(cleaned.lowercase()) }
            if (combinedInitial.isEmpty() || !hasGoodMatch) {
                val fallbackLists = runSearchAcrossMirrors(cleaned)
                return@withContext interleaveAndRankResults(initialLists + fallbackLists, cleaned)
            }
        }

        return@withContext combinedInitial
    }

    private suspend fun runSearchAcrossMirrors(query: String): List<List<SearchResult>> = coroutineScope {
        val dleTasks = SEARCH_MIRRORS.map { endpoint ->
            async {
                try {
                    searchDleMirror(endpoint, query)
                } catch (e: Exception) {
                    Log.w(TAG, "Lordfilm search mirror $endpoint failed", e)
                    emptyList()
                }
            }
        }
        val getTasks = GET_SEARCH_MIRRORS.map { (prefix, hostDomain) ->
            async {
                try {
                    searchGetMirror(prefix, hostDomain, query)
                } catch (e: Exception) {
                    Log.w(TAG, "Lordfilm GET search mirror $prefix failed", e)
                    emptyList()
                }
            }
        }
        val fastSearchTask = async {
            try {
                searchFastSearchMirror("https://lordfilm.top", query)
            } catch (e: Exception) {
                Log.w(TAG, "Lordfilm FastSearch failed", e)
                emptyList()
            }
        }
        (dleTasks + getTasks + fastSearchTask).awaitAll()
    }

    internal fun cleanSearchQuery(query: String): String {
        val noiseWords = setOf(
            "сериал", "сериалы", "фильм", "фильмы", "мультфильм", "мультсериал",
            "смотреть", "онлайн", "бесплатно", "hd", "hd720", "hd1080",
            "хорошем", "качестве", "все", "серии", "сезон", "сезоны",
            "lordfilm", "lordserials", "lordserial", "лордфильм", "лордсериалс", "лордсериал"
        )
        val tokens = query.trim().split(Regex("""\s+"""))
            .filter { token ->
                val lower = token.lowercase().trim(',', '.', '!', '?', ':', ';', '"', '\'', '(', ')')
                lower.isNotBlank() &&
                    lower !in noiseWords &&
                    !lower.matches(Regex("""^(19|20)\d{2}$"""))
            }
        return if (tokens.isNotEmpty()) tokens.joinToString(" ") else query.trim()
    }

    suspend fun getNovinki(): List<SearchResult> = withContext(Dispatchers.IO) {
        val novinkiUrls = listOf(
            "https://lordfilm.org/" to "https://lordfilm.org",
            "https://lordserials.online/" to "https://lordserials.online",
            "https://lordserials.bz/" to "https://lordserials.bz",
            "https://lordserials.fan/" to "https://lordserials.fan",
            "https://lordserial.show/home/" to "https://lordserial.show",
            "https://lordfilm.info/" to "https://lordfilm.info",
            "https://lordfilm.top/films/" to "https://lordfilm.top"
        )
        val lists = coroutineScope {
            novinkiUrls.map { (url, hostDomain) ->
                async {
                    try {
                        val request = Request.Builder()
                            .url(url)
                            .header("User-Agent", USER_AGENT)
                            .get()
                            .build()
                        val response = httpClient.newCall(request).execute()
                        if (response.isSuccessful) {
                            val html = response.body.string()
                            parseCardsFromHtml(html, hostDomain)
                        } else {
                            emptyList()
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Lordfilm novinki fetch failed for $url", e)
                        emptyList()
                    }
                }
            }.awaitAll()
        }
        return@withContext interleaveDistinct(lists)
    }

    private fun searchDleMirror(endpoint: String, query: String): List<SearchResult> {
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
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$hostDomain/")
            .post(formBody)
            .build()

        val maxAttempts = if (endpoint.contains("lordfilm.org")) 2 else 1
        var lastEx: Exception? = null
        for (attempt in 1..maxAttempts) {
            try {
                httpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return emptyList()
                    val finalHost = response.request.url.let { "${it.scheme}://${it.host}" }
                    val html = response.body.string()
                    return parseCardsFromHtml(html, finalHost.ifBlank { hostDomain })
                }
            } catch (e: Exception) {
                lastEx = e
                if (attempt == maxAttempts) break
            }
        }
        if (lastEx != null) throw lastEx
        return emptyList()
    }

    private fun searchGetMirror(prefix: String, hostDomain: String, query: String): List<SearchResult> {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val request = Request.Builder()
            .url("$prefix$encoded")
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$hostDomain/")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val finalHost = response.request.url.let { "${it.scheme}://${it.host}" }
            val html = response.body.string()
            return parseCardsFromHtml(html, finalHost.ifBlank { hostDomain })
        }
    }

    private fun searchFastSearchMirror(hostDomain: String, query: String): List<SearchResult> {
        val formBody = FormBody.Builder()
            .add("query", query)
            .add("skin", "LordFilm-Remaster")
            .add("user_hash", "")
            .build()

        val request = Request.Builder()
            .url("$hostDomain/engine/ajax/controller.php?mod=search")
            .header("User-Agent", USER_AGENT)
            .header("Referer", "$hostDomain/")
            .header("X-Requested-With", "XMLHttpRequest")
            .post(formBody)
            .build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return emptyList()
            val html = response.body.string()
            return parseCardsFromHtml(html, hostDomain)
        }
    }

    internal fun interleaveAndRankResults(lists: List<List<SearchResult>>, query: String): List<SearchResult> {
        val interleaved = interleaveDistinct(lists)
        val qLower = query.lowercase().trim()
        val tokens = qLower.split(Regex("""\s+""")).filter { it.length >= 2 }
        if (tokens.isEmpty()) return interleaved

        return interleaved.sortedByDescending { item ->
            val tLower = item.title.lowercase()
            var score = 0
            if (tLower == qLower) score += 100
            else if (tLower.startsWith(qLower)) score += 70
            else if (tLower.contains(qLower)) score += 50
            val matchedTokens = tokens.count { tLower.contains(it) }
            score += matchedTokens * 10
            if (matchedTokens == tokens.size) score += 20
            score
        }
    }

    private fun interleaveDistinct(lists: List<List<SearchResult>>): List<SearchResult> {
        val out = mutableListOf<SearchResult>()
        val seenUrls = mutableSetOf<String>()
        val maxLen = lists.maxOfOrNull { it.size } ?: 0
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
        if (html.contains("По вашему запросу ничего не найдено") &&
            !html.contains("item expand-link") &&
            !html.contains("th-item") &&
            !html.contains("fs-result") &&
            !html.contains("network__item") &&
            !html.contains("item__cover")
        ) {
            return emptyList()
        }

        val normalizedHost = hostDomain.trimEnd('/')
        val list = mutableListOf<SearchResult>()
        val seenUrls = mutableSetOf<String>()

        // 1. Standard Lordfilm cards (<div class="item expand-link"> ... </div>)
        // Supports both .html URLs (lordfilm.top/org) and path URLs (/film/.../ on lordfilm.movie),
        // as well as any <img> attribute order and data-src lazy loading.
        if (html.contains("item expand-link", ignoreCase = true)) {
            val chunks = html.split(Regex("""<div\s+class=["'][^"']*item\s+expand-link[^"']*["'][^>]*>""", RegexOption.IGNORE_CASE))
            for (i in 1 until chunks.size) {
                val block = chunks[i].take(3500)

                val href = extractAttr(block, """<a[^>]+class=["'][^"']*item__title[^"']*["'][^>]+href=["']([^"']+)["']""")
                    ?: extractAttr(block, """<a[^>]+href=["']([^"']+)["'][^>]+class=["'][^"']*item__title[^"']*["']""")
                    ?: extractFirstValidHref(block)
                    ?: continue

                val fullUrl = resolveCardUrl(normalizedHost, href)
                if (!seenUrls.add(fullUrl)) continue

                val rawTitle = extractImgAttr(block, "alt")?.takeIf { it.isNotBlank() }
                    ?: extractAttr(block, """<a[^>]+class=["'][^"']*item__title[^"']*["'][^>]*>(.*?)</a>""", dotAll = true)
                    ?: ""
                val title = unescapeHtml(rawTitle).trim()
                if (title.isBlank()) continue

                val rawPoster = extractImgAttr(block, "data-src")
                    ?: extractImgAttr(block, "src")
                    ?: ""
                val poster = if (rawPoster.isNotBlank()) resolveCardUrl(normalizedHost, rawPoster) else ""

                list.add(
                    SearchResult(
                        videoUrl = fullUrl,
                        title = title,
                        thumbnailUrl = poster.ifBlank { null },
                        author = Author(name = "Lordfilm", platform = "LORDFILM"),
                        duration = null
                    )
                )
            }
        }

        // 2. Lordserials cards (<div class="th-item"> ... <a class="th-in" href="..."> ...)
        if (html.contains("th-item", ignoreCase = true)) {
            val chunks = html.split(Regex("""<div\s+class=["'][^"']*th-item[^"']*["'][^>]*>""", RegexOption.IGNORE_CASE))
            for (i in 1 until chunks.size) {
                val block = chunks[i].take(3500)

                val href = extractAttr(block, """<a[^>]+class=["'][^"']*th-in[^"']*["'][^>]+href=["']([^"']+)["']""")
                    ?: extractAttr(block, """<a[^>]+href=["']([^"']+)["'][^>]+class=["'][^"']*th-in[^"']*["']""")
                    ?: extractFirstValidHref(block)
                    ?: continue

                val fullUrl = resolveCardUrl(normalizedHost, href)
                if (!seenUrls.add(fullUrl)) continue

                val rawTitle = extractImgAttr(block, "alt")
                    ?: extractAttr(block, """<div[^>]+class=["'][^"']*th-title[^"']*["'][^>]*>(.*?)</div>""", dotAll = true)
                    ?: ""
                val title = unescapeHtml(rawTitle).trim()
                if (title.isBlank()) continue

                val rawPoster = extractImgAttr(block, "data-src")
                    ?: extractImgAttr(block, "src")
                    ?: ""
                val poster = if (rawPoster.isNotBlank()) resolveCardUrl(normalizedHost, rawPoster) else ""

                list.add(
                    SearchResult(
                        videoUrl = fullUrl,
                        title = title,
                        thumbnailUrl = poster.ifBlank { null },
                        author = Author(name = "Lordfilm", platform = "LORDFILM"),
                        duration = null
                    )
                )
            }
        }

        // 3. DLE FastSearch cards (<a href="..." class="fs-result"> ... </a>)
        if (html.contains("fs-result", ignoreCase = true)) {
            val fsHeaderPattern = Pattern.compile(
                """(<a[^>]+class=["'][^"']*fs-result[^"']*["'][^>]*>)(.*?)</a>""",
                Pattern.DOTALL or Pattern.CASE_INSENSITIVE
            )
            val mFs = fsHeaderPattern.matcher(html)
            while (mFs.find()) {
                val openTag = mFs.group(1) ?: continue
                val inner = mFs.group(2) ?: ""
                val href = extractAttr(openTag, """href=["']([^"']+)["']""") ?: continue
                val fullUrl = resolveCardUrl(normalizedHost, href)
                if (!seenUrls.add(fullUrl)) continue

                val rawTitle = extractAttr(inner, """class=["'][^"']*fs-result__title[^"']*["'][^>]*>(.*?)</""", dotAll = true)
                    ?: extractImgAttr(inner, "alt")
                    ?: ""
                val title = unescapeHtml(rawTitle).trim()
                if (title.isBlank()) continue

                val rawPoster = extractImgAttr(inner, "data-src")
                    ?: extractImgAttr(inner, "src")
                    ?: ""
                val poster = if (rawPoster.isNotBlank()) resolveCardUrl(normalizedHost, rawPoster) else ""

                list.add(
                    SearchResult(
                        videoUrl = fullUrl,
                        title = title,
                        thumbnailUrl = poster.ifBlank { null },
                        author = Author(name = "Lordfilm", platform = "LORDFILM"),
                        duration = null
                    )
                )
            }
        }

        // 4. Lordserial.show cards (<a class="network__item ..." href="..."> ... </a>)
        if (html.contains("network__item", ignoreCase = true)) {
            val netPattern = Pattern.compile(
                """(<a[^>]+class=["'][^"']*network__item[^"']*["'][^>]*>)(.*?)</a>""",
                Pattern.DOTALL or Pattern.CASE_INSENSITIVE
            )
            val mNet = netPattern.matcher(html)
            while (mNet.find()) {
                val openTag = mNet.group(1) ?: continue
                val inner = mNet.group(2) ?: ""
                val href = extractAttr(openTag, """href=["']([^"']+)["']""") ?: continue
                val fullUrl = resolveCardUrl(normalizedHost, href)
                if (!seenUrls.add(fullUrl)) continue

                val rawTitle = extractAttr(inner, """class=["'][^"']*top__title[^"']*["'][^>]*>(.*?)</""", dotAll = true)
                    ?: extractImgAttr(inner, "alt")
                    ?: ""
                val title = unescapeHtml(rawTitle).trim()
                if (title.isBlank()) continue

                val rawPoster = extractImgAttr(inner, "data-src")
                    ?: extractImgAttr(inner, "src")
                    ?: ""
                val poster = if (rawPoster.isNotBlank()) resolveCardUrl(normalizedHost, rawPoster) else ""

                list.add(
                    SearchResult(
                        videoUrl = fullUrl,
                        title = title,
                        thumbnailUrl = poster.ifBlank { null },
                        author = Author(name = "Lordfilm", platform = "LORDFILM"),
                        duration = null
                    )
                )
            }
        }

        // 5. Lordfilm.info cards (<div class="item__cover"> ... <a href="..." class="item__play"> ...)
        if (html.contains("item__cover", ignoreCase = true) && !html.contains("item expand-link", ignoreCase = true)) {
            val chunks = html.split(Regex("""<div\s+class=["']item__cover["'][^>]*>""", RegexOption.IGNORE_CASE))
            for (i in 1 until chunks.size) {
                val block = chunks[i].take(2500)
                val href = extractAttr(block, """<a[^>]+href=["']([^"']+\.html)["']""")
                    ?: extractFirstValidHref(block)
                    ?: continue
                val fullUrl = resolveCardUrl(normalizedHost, href)
                if (!seenUrls.add(fullUrl)) continue

                val rawTitle = extractImgAttr(block, "alt")?.takeIf { it.isNotBlank() }
                    ?: extractAttr(block, """<h3[^>]*class=["'][^"']*item__title[^"']*["'][^>]*>\s*<a[^>]*>(.*?)</a>""", dotAll = true)
                    ?: ""
                val title = unescapeHtml(rawTitle).trim()
                if (title.isBlank()) continue

                val rawPoster = extractImgAttr(block, "data-src")
                    ?: extractImgAttr(block, "src")
                    ?: ""
                val poster = if (rawPoster.isNotBlank()) resolveCardUrl(normalizedHost, rawPoster) else ""

                list.add(
                    SearchResult(
                        videoUrl = fullUrl,
                        title = title,
                        thumbnailUrl = poster.ifBlank { null },
                        author = Author(name = "Lordfilm", platform = "LORDFILM"),
                        duration = null
                    )
                )
            }
        }

        return list
    }

    private fun extractFirstValidHref(block: String): String? {
        val m = Pattern.compile("""<a[^>]+href=["']([^"']+)["']""", Pattern.CASE_INSENSITIVE).matcher(block)
        while (m.find()) {
            val href = m.group(1)?.trim() ?: continue
            if (href.isBlank() || href.startsWith("#") || href.startsWith("javascript:", true)) continue
            if (href.contains("/user/") || href.contains("index.php?do=")) continue
            return href
        }
        return null
    }

    private fun extractImgAttr(block: String, attrName: String): String? {
        val imgMatcher = Pattern.compile("""<img\b[^>]*>""", Pattern.CASE_INSENSITIVE or Pattern.DOTALL).matcher(block)
        while (imgMatcher.find()) {
            val imgTag = imgMatcher.group(0) ?: continue
            val valMatch = Pattern.compile("""\b${Pattern.quote(attrName)}=["']([^"']+)["']""", Pattern.CASE_INSENSITIVE).matcher(imgTag)
            if (valMatch.find()) {
                val value = valMatch.group(1)?.trim()
                if (!value.isNullOrBlank() && !value.startsWith("data:image")) {
                    return value
                }
            }
        }
        return null
    }

    private fun extractAttr(text: String, regex: String, dotAll: Boolean = false): String? {
        val flags = Pattern.CASE_INSENSITIVE or (if (dotAll) Pattern.DOTALL else 0)
        val m = Pattern.compile(regex, flags).matcher(text)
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

    private fun unescapeHtml(input: String): String {
        return input.replace("<[^>]*>".toRegex(), "")
            .replace("&quot;", "\"")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&#39;", "'")
            .replace("&#039;", "'")
            .replace("&laquo;", "«")
            .replace("&raquo;", "»")
            .replace("&ndash;", "–")
            .replace("&mdash;", "—")
            .trim()
    }
}

