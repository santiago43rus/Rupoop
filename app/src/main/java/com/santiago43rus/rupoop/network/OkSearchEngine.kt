package com.santiago43rus.rupoop.network

import android.util.Log
import com.santiago43rus.rupoop.data.Author
import com.santiago43rus.rupoop.data.SearchResult
import com.santiago43rus.rupoop.util.HtmlTextUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.Request
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.regex.Pattern

data class OkChannelVideosPage(
    val videos: List<SearchResult>,
    val nextLastElement: String? = null,
    val groupId: String? = null,
    val channelUrl: String? = null,
    val hasMore: Boolean = false
)

object OkSearchEngine {

    private const val TAG = "OkSearchEngine"
    private const val DEFAULT_OK_AVATAR = "https://ok.ru/favicon.ico"
    private const val DATA_PROPS_MARKER = "data-props=\""
    private const val TAG_MARKER = "<video-search-result"
    private const val PAGING_BLOCK_MARKER = "AltGroupVideoMoviesPagingBlock"

    private val UTC_ISO_FORMATTER: ThreadLocal<SimpleDateFormat> = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
    }

    private val CARD_PATTERN: Pattern = Pattern.compile(
        """data-movie-id=["'](\d+)["']""",
        Pattern.CASE_INSENSITIVE
    )
    private val POSTER_DATA_SRC_PATTERN: Pattern =
        Pattern.compile("""data-poster-src=["'](https?://[^"']+)["']""", Pattern.CASE_INSENSITIVE)
    private val POSTER_OPTIONS_PATTERN: Pattern =
        Pattern.compile("""&quot;poster&quot;\s*:\s*&quot;(https?://[^&]+(?:&amp;|\\u0026)?[^&]*?)&quot;|"poster"\s*:\s*"(https?://[^"]+)"""", Pattern.CASE_INSENSITIVE)
    private val IMG_VID_CARD_PATTERN: Pattern =
        Pattern.compile("""<img[^>]+class=["'][^"']*vid-card_img[^"']*["'][^>]+src=["'](https?://[^"']+)["']|<img[^>]+src=["'](https?://[^"']+)["'][^>]+class=["'][^"']*vid-card_img[^"']*["']""", Pattern.CASE_INSENSITIVE)
    private val POSTER_SRC_PATTERN: Pattern =
        Pattern.compile("""src=["'](https?://[^"']+)["']""", Pattern.CASE_INSENSITIVE)
    private val DURATION_PATTERN: Pattern = Pattern.compile(
        """class=["'][^"']*(?:vid-card_duration|video-card_duration)[^"']*["'][^>]*>(.*?)<""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )
    private val TITLE_CARD_LINK_ATTR_PATTERN: Pattern = Pattern.compile(
        """<a[^>]*class=["'][^"']*video-card_n[^"']*["'][^>]*title=["']([^"']+)["']""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )
    private val TITLE_CARD_LINK_TEXT_PATTERN: Pattern = Pattern.compile(
        """<a[^>]*class=["'][^"']*video-card_n[^"']*["'][^>]*>(.*?)</a>""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )
    private val TITLE_ATTR_PATTERN: Pattern =
        Pattern.compile("""title=["']([^"']+)["']""", Pattern.CASE_INSENSITIVE)
    private val TITLE_LINK_PATTERN: Pattern = Pattern.compile(
        """class=["'][^"']*video_search_result_link[^"']*["'][^>]*>(.*?)<""",
        Pattern.CASE_INSENSITIVE or Pattern.DOTALL
    )
    private val ALT_ATTR_PATTERN: Pattern =
        Pattern.compile("""alt=["']([^"']+)["']""", Pattern.CASE_INSENSITIVE)
    private val VIEWS_PATTERN: Pattern = Pattern.compile(
        """class=["'][^"']*video-card_info_i[^"']*["'][^>]*>([^<]+)<""",
        Pattern.CASE_INSENSITIVE
    )
    private val PAGING_META_PATTERN: Pattern = Pattern.compile(
        """data-url=["'](/dk\?cmd=AltGroupVideoMoviesPagingBlock[^"']*)["'][^>]*data-last-element=["'](\d+)["']""",
        Pattern.CASE_INSENSITIVE
    )
    private val GROUP_ID_IN_URL_PATTERN: Pattern = Pattern.compile("""st\.groupId=(\d+)""")

    suspend fun search(query: String): List<SearchResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        return@withContext try {
            val searchResults = searchViaOkVideoSearch(trimmed)
            if (searchResults.size <= 1) searchResults else searchResults.distinctBy { it.videoUrl }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "OK search failed for query: $trimmed", e)
            emptyList()
        }
    }

    suspend fun getAuthorVideos(authorName: String): List<SearchResult> =
        getAuthorVideos(Author(name = authorName, platform = "OK"), page = 1).videos

    suspend fun getAuthorVideos(
        author: Author,
        page: Int = 1,
        lastElement: String? = null,
        groupId: String? = null,
        channelUrl: String? = null
    ): OkChannelVideosPage = withContext(Dispatchers.IO) {
        try {
            val resolvedBaseAuthor = author.copy(platform = "OK")

            // Page 2+: POST to OK paging block using lastelem cursor from previous response header
            if (page >= 2 && !groupId.isNullOrBlank() && !lastElement.isNullOrBlank()) {
                val pagingUrl = "https://ok.ru/dk?cmd=AltGroupVideoMoviesPagingBlock&st.cmd=altGroupVideoAll&st.groupId=$groupId"
                val formBody = FormBody.Builder()
                    .add("fetch", "false")
                    .add("st.page", page.toString())
                    .add("st.lastelem", lastElement)
                    .add("gwt.requested", "1")
                    .build()
                val referer = channelUrl?.takeIf { it.startsWith("http") } ?: "https://ok.ru/group/$groupId/video/all"
                val request = Request.Builder()
                    .url(pagingUrl)
                    .header("User-Agent", SearchHttpClient.DESKTOP_USER_AGENT)
                    .header("X-Requested-With", "XMLHttpRequest")
                    .header("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7")
                    .header("Referer", referer)
                    .post(formBody)
                    .build()

                val response = SearchHttpClient.okClient.fetchTextWithHeadersCancellable(request)
                if (!response.isSuccessful || response.body.isEmpty()) {
                    return@withContext OkChannelVideosPage(emptyList(), null, groupId, referer, false)
                }

                val videos = parseChannelVideoCards(response.body, resolvedBaseAuthor, sliceAtPagingBlock = false)
                val nextLast = response.headers["lastelem"]?.takeIf { it.isNotBlank() && it != lastElement }
                return@withContext OkChannelVideosPage(
                    videos = videos,
                    nextLastElement = nextLast,
                    groupId = groupId,
                    channelUrl = referer,
                    hasMore = videos.isNotEmpty() && nextLast != null
                )
            }

            // Page 1: resolve channel URL from author.url, author.id, or fallback search
            var targetUrl = normalizeOkUrl(channelUrl ?: author.url)
            var resolvedAuthor = resolvedBaseAuthor

            if (targetUrl == null && author.id != null) {
                targetUrl = "https://ok.ru/group/${author.id}/video/all"
            }

            if (targetUrl == null && author.name.isNotBlank()) {
                val searchRes = search(author.name)
                val exactMatch = searchRes.firstOrNull {
                    it.author?.name?.equals(author.name, ignoreCase = true) == true &&
                        (it.author.url != null || it.author.id != null)
                }
                val fuzzyMatch = exactMatch ?: searchRes.firstOrNull {
                    val foundName = it.author?.name.orEmpty()
                    (it.author?.url != null || it.author?.id != null) && (
                        foundName.contains(author.name, ignoreCase = true) ||
                            author.name.contains(foundName, ignoreCase = true)
                        )
                }
                val matchedAuthor = fuzzyMatch?.author
                if (matchedAuthor != null) {
                    resolvedAuthor = resolvedAuthor.copy(
                        id = resolvedAuthor.id ?: matchedAuthor.id,
                        avatarUrl = resolvedAuthor.avatarUrl ?: matchedAuthor.avatarUrl,
                        url = resolvedAuthor.url ?: matchedAuthor.url
                    )
                    targetUrl = normalizeOkUrl(matchedAuthor.url)
                        ?: matchedAuthor.id?.let { "https://ok.ru/group/$it/video/all" }
                } else {
                    return@withContext OkChannelVideosPage(
                        videos = filterByAuthor(searchRes, author.name),
                        hasMore = false
                    )
                }
            }

            if (targetUrl == null) {
                return@withContext OkChannelVideosPage(emptyList(), hasMore = false)
            }

            val html = fetchChannelPageHtml(targetUrl)
            if (html.isEmpty()) {
                return@withContext OkChannelVideosPage(emptyList(), channelUrl = targetUrl, hasMore = false)
            }

            var (extractedGroupId, extractedLastElem) = extractPagingMeta(html)
            var videos = parseChannelVideoCards(html, resolvedAuthor, sliceAtPagingBlock = true)

            // If a numeric author.id was actually a user profile (not a group), retry /profile/{id}/video/uploaded
            if (videos.isEmpty() && author.id != null && targetUrl.contains("/group/${author.id}/")) {
                val profileUrl = "https://ok.ru/profile/${author.id}/video/uploaded"
                val profileHtml = fetchChannelPageHtml(profileUrl)
                if (profileHtml.isNotEmpty()) {
                    val profileVideos = parseChannelVideoCards(profileHtml, resolvedAuthor, sliceAtPagingBlock = false)
                    if (profileVideos.isNotEmpty()) {
                        targetUrl = profileUrl
                        videos = profileVideos
                        extractedGroupId = null
                        extractedLastElem = null
                    }
                }
            }

            OkChannelVideosPage(
                videos = videos,
                nextLastElement = extractedLastElem,
                groupId = extractedGroupId,
                channelUrl = targetUrl,
                hasMore = videos.isNotEmpty() && !extractedGroupId.isNullOrBlank() && !extractedLastElem.isNullOrBlank()
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "OK getAuthorVideos failed for ${author.name}", e)
            OkChannelVideosPage(emptyList(), hasMore = false)
        }
    }

    private suspend fun fetchChannelPageHtml(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", SearchHttpClient.DESKTOP_USER_AGENT)
            .header("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7")
            .build()
        val response = SearchHttpClient.okClient.fetchTextCancellable(request)
        return if (response.isSuccessful) response.body else ""
    }

    internal fun extractPagingMeta(html: String): Pair<String?, String?> {
        val matcher = PAGING_META_PATTERN.matcher(html)
        if (!matcher.find()) return null to null
        val rawDataUrl = matcher.group(1)?.let { HtmlTextUtils.decodeEntitiesOnly(it) } ?: return null to null
        val lastElem = matcher.group(2)
        val groupMatcher = GROUP_ID_IN_URL_PATTERN.matcher(rawDataUrl)
        val groupId = if (groupMatcher.find()) groupMatcher.group(1) else null
        return groupId to lastElem
    }

    internal fun parseChannelVideoCards(
        html: String,
        defaultAuthor: Author,
        sliceAtPagingBlock: Boolean = true
    ): List<SearchResult> {
        if (html.isEmpty()) return emptyList()

        if (sliceAtPagingBlock) {
            val pagingIdx = html.indexOf(PAGING_BLOCK_MARKER)
            if (pagingIdx != -1) {
                val pagingVideos = parseCardsFromFragment(html.substring(pagingIdx), defaultAuthor)
                if (pagingVideos.isNotEmpty()) return pagingVideos
            }
        }
        return parseCardsFromFragment(html, defaultAuthor)
    }

    private fun parseCardsFromFragment(fragment: String, defaultAuthor: Author): List<SearchResult> {
        val matcher = CARD_PATTERN.matcher(fragment)
        val matches = ArrayList<Pair<String, Int>>(24)
        while (matcher.find()) {
            val movieId = matcher.group(1) ?: continue
            matches.add(movieId to matcher.start())
        }
        if (matches.isEmpty()) return emptyList()

        val list = ArrayList<SearchResult>(matches.size)
        val seenIds = HashSet<String>(matches.size * 2)

        for (i in matches.indices) {
            val (movieId, startIdx) = matches[i]
            if (!seenIds.add(movieId)) continue
            val endIdx = if (i + 1 < matches.size) matches[i + 1].second else fragment.length
            val block = fragment.substring(startIdx, minOf(endIdx, startIdx + 12000))

            val poster = extractPosterFromCard(block)
            val durationText = matchFirst(DURATION_PATTERN, block)
            val durationSec = HtmlTextUtils.parseDurationSeconds(durationText)

            val rawTitle = matchFirst(TITLE_CARD_LINK_ATTR_PATTERN, block)
                ?: matchFirst(TITLE_CARD_LINK_TEXT_PATTERN, block)
                ?: matchFirst(ALT_ATTR_PATTERN, block)
                ?: matchFirst(TITLE_ATTR_PATTERN, block)
                ?: matchFirst(TITLE_LINK_PATTERN, block)
                ?: continue
            val title = HtmlTextUtils.unescapeHtml(decodeUrlIfNeeded(rawTitle))
            if (title.isBlank()) continue

            val viewsRaw = matchFirst(VIEWS_PATTERN, block)
            val views = parseViewsCount(viewsRaw)

            list.add(
                SearchResult(
                    videoUrl = "https://ok.ru/video/$movieId",
                    title = title,
                    thumbnailUrl = poster,
                    author = defaultAuthor.copy(platform = "OK"),
                    duration = durationSec,
                    hits = views
                )
            )
        }
        return list
    }

    private fun extractPosterFromCard(block: String): String? {
        val optionsMatcher = POSTER_OPTIONS_PATTERN.matcher(block)
        if (optionsMatcher.find()) {
            val raw = optionsMatcher.group(1) ?: optionsMatcher.group(2)
            val cleaned = cleanOkUrl(raw)
            if (cleaned != null) return cleaned
        }

        val imgMatcher = IMG_VID_CARD_PATTERN.matcher(block)
        if (imgMatcher.find()) {
            val raw = imgMatcher.group(1) ?: imgMatcher.group(2)
            val cleaned = cleanOkUrl(raw)
            if (cleaned != null) return cleaned
        }

        return cleanOkUrl(matchFirst(POSTER_DATA_SRC_PATTERN, block) ?: matchFirst(POSTER_SRC_PATTERN, block))
    }

    private fun cleanOkUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw
            .replace("\\u0026", "&")
            .replace("\\/", "/")
            .replace("&amp;", "&")
            .trim()
        return if (cleaned.startsWith("http")) cleaned else normalizeUrlOrNull(cleaned)
    }

    private fun parseViewsCount(raw: String?): Int? {
        if (raw.isNullOrBlank()) return null
        val decoded = HtmlTextUtils.unescapeHtml(raw).lowercase()
        if (!decoded.contains("просмотр") && !decoded.any { it.isDigit() }) return null
        val digitsOnly = buildString {
            for (c in decoded) {
                if (c in '0'..'9') append(c)
            }
        }
        return digitsOnly.toIntOrNull()
    }

    internal fun filterByAuthor(all: List<SearchResult>, authorName: String): List<SearchResult> {
        val matched = all.filter {
            it.author?.name?.contains(authorName, ignoreCase = true) == true ||
                authorName.contains(it.author?.name ?: "", ignoreCase = true)
        }
        return if (matched.isNotEmpty()) matched else all
    }

    private suspend fun searchViaOkVideoSearch(query: String): List<SearchResult> {
        val encodedQuery = withContext(Dispatchers.IO) { URLEncoder.encode(query, "UTF-8") }
        val url = "https://ok.ru/video/search?st.v.sq=$encodedQuery"

        val request = Request.Builder()
            .url(url)
            .header("User-Agent", SearchHttpClient.DESKTOP_USER_AGENT)
            .header("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7")
            .build()

        val response = SearchHttpClient.okClient.fetchTextCancellable(request)
        if (!response.isSuccessful || response.body.isEmpty()) return emptyList()
        return parseSearchHtml(response.body)
    }

    internal fun parseSearchHtml(html: String): List<SearchResult> {
        if (html.isEmpty()) return emptyList()
        val list = ArrayList<SearchResult>(24)

        // 1. Extract and parse data-props from <video-search-result data-props="...">
        val tagStart = html.indexOf(TAG_MARKER)
        if (tagStart != -1) {
            try {
                val propsStart = html.indexOf(DATA_PROPS_MARKER, tagStart)
                if (propsStart != -1) {
                    val jsonStart = propsStart + DATA_PROPS_MARKER.length
                    val endIdx = html.indexOf('"', jsonStart)
                    if (endIdx > jsonStart) {
                        val rawJson = html.substring(jsonStart, endIdx)
                        val cleanJson = HtmlTextUtils.decodeEntitiesOnly(rawJson)

                        val root = RetrofitClient.json.parseToJsonElement(cleanJson).jsonObject
                        val items = root["videos"]?.jsonObject?.get("list")?.jsonArray

                        if (items != null) {
                            list.ensureCapacity(items.size)
                            for (itemElem in items) {
                                val item = itemElem.jsonObject
                                val movie = item["movie"]?.jsonObject
                                val id = movie?.get("id")?.jsonPrimitive?.contentOrNull
                                    ?: item["id"]?.jsonPrimitive?.contentOrNull ?: continue

                                val rawTitle = movie?.get("title")?.jsonPrimitive?.contentOrNull
                                    ?: item["name"]?.jsonPrimitive?.contentOrNull ?: continue
                                val title = decodeUrlIfNeeded(rawTitle)
                                if (title.isBlank()) continue

                                val thumbObj = movie?.get("thumbnail")?.jsonObject
                                val rawThumb = thumbObj?.get("big")?.jsonPrimitive?.contentOrNull
                                    ?: thumbObj?.get("small")?.jsonPrimitive?.contentOrNull
                                    ?: item["imageUrl"]?.jsonPrimitive?.contentOrNull
                                val thumb = normalizeUrlOrNull(rawThumb)

                                val durSec = movie?.get("duration")?.jsonPrimitive?.longOrNull
                                    ?.div(1000L)?.toInt()

                                val totalViews = movie?.get("totalViews")?.jsonPrimitive?.intOrNull
                                    ?: item["viewsCount"]?.jsonPrimitive?.intOrNull

                                val createdMs = movie?.get("createdMs")?.jsonPrimitive?.longOrNull
                                val createdTs = createdMs?.let { formatUtcIso(it) }

                                val ownerObj = item["owner"]?.jsonObject
                                val userObj = ownerObj?.get("user")?.jsonObject
                                val groupObj = ownerObj?.get("group")?.jsonObject
                                val authorName = userObj?.get("name")?.jsonPrimitive?.contentOrNull
                                    ?: groupObj?.get("name")?.jsonPrimitive?.contentOrNull
                                    ?: "Одноклассники"

                                val authorId = userObj?.get("uid")?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                                    ?: groupObj?.get("uid")?.jsonPrimitive?.contentOrNull?.toLongOrNull()
                                    ?: movie?.get("groupId")?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.takeIf { it > 0 }

                                val rawOwnerUrl = when {
                                    groupObj != null -> ownerObj["url"]?.jsonPrimitive?.contentOrNull
                                        ?: groupObj["href"]?.jsonPrimitive?.contentOrNull?.let { "${it.trimEnd('/')}/video/all" }
                                        ?: authorId?.let { "/group/$it/video/all" }
                                    userObj != null -> userObj["href"]?.jsonPrimitive?.contentOrNull?.let { "${it.trimEnd('/')}/video/uploaded" }
                                        ?: authorId?.let { "/profile/$it/video/uploaded" }
                                    else -> ownerObj?.get("url")?.jsonPrimitive?.contentOrNull
                                }
                                val authorUrl = normalizeOkUrl(rawOwnerUrl)

                                val rawAvatar = userObj?.let { obj ->
                                    obj["imageUrl"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["picAvatar"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["picUrl"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["avatar"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["photo"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["pic128x128"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["pic640x640"]?.jsonPrimitive?.contentOrNull
                                } ?: groupObj?.let { obj ->
                                    obj["imageUrl"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["picAvatar"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["picUrl"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["iconUrl"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["avatar"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["photo"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["pic128x128"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["pic640x640"]?.jsonPrimitive?.contentOrNull
                                }
                                val authorAvatar = normalizeUrlOrNull(rawAvatar) ?: DEFAULT_OK_AVATAR

                                list.add(
                                    SearchResult(
                                        videoUrl = "https://ok.ru/video/$id",
                                        title = title,
                                        thumbnailUrl = thumb,
                                        author = Author(
                                            id = authorId,
                                            name = authorName,
                                            avatarUrl = authorAvatar,
                                            platform = "OK",
                                            url = authorUrl
                                        ),
                                        duration = durSec,
                                        hits = totalViews,
                                        createdTs = createdTs,
                                        publicationTs = createdTs
                                    )
                                )
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error parsing OK data-props JSON", e)
            }
        }

        // 2. Fallback regex if data-props layout was changed
        if (list.isEmpty()) {
            return parseChannelVideoCards(
                html,
                Author(name = "Одноклассники", platform = "OK"),
                sliceAtPagingBlock = false
            )
        }

        return list
    }

    private fun decodeUrlIfNeeded(raw: String): String {
        if (raw.indexOf('%') < 0) return raw
        return try {
            URLDecoder.decode(raw, "UTF-8")
        } catch (_: Exception) {
            raw
        }
    }

    private fun normalizeOkUrl(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> "https://ok.ru$trimmed"
            else -> "https://$trimmed"
        }
    }

    private fun normalizeUrlOrNull(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return when {
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            raw.startsWith("//") -> "https:$raw"
            else -> "https://$raw"
        }
    }

    private fun formatUtcIso(epochMs: Long): String? = try {
        UTC_ISO_FORMATTER.get()?.format(Date(epochMs))
    } catch (_: Exception) {
        null
    }

    private fun matchFirst(pattern: Pattern, input: String): String? {
        val matcher = pattern.matcher(input)
        return if (matcher.find()) matcher.group(1) else null
    }
}
