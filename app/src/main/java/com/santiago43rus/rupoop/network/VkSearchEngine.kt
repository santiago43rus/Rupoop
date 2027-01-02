package com.santiago43rus.rupoop.network

import android.util.Log
import com.santiago43rus.rupoop.data.Author
import com.santiago43rus.rupoop.data.SearchResult
import com.santiago43rus.rupoop.util.HtmlTextUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.Request
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.regex.Pattern

data class VkChannelVideosPage(
    val videos: List<SearchResult>,
    val totalCount: Int = 0,
    val hasMore: Boolean = false
)

object VkSearchEngine {

    private const val TAG = "VkSearchEngine"
    private const val AL_VIDEO_URL = "https://vk.com/al_video.php"
    private const val VK_LIVE_FLAG = 0x80000 // 524288 — признак трансляции/стрима в ответе al_video.php

    private val UTC_ISO_FORMATTER: ThreadLocal<SimpleDateFormat> = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
    }

    private val OWNER_NAME_PATTERN: Pattern =
        Pattern.compile("""<a[^>]*>(.*?)</a>""", Pattern.CASE_INSENSITIVE or Pattern.DOTALL)
    private val URL_VIDEO_OID_PATTERN: Pattern =
        Pattern.compile("""video(-?\d+)_""")
    private val URL_OID_PARAM_PATTERN: Pattern =
        Pattern.compile("""[?&]oid=(-?\d+)""")
    private val URL_CLUB_PATTERN: Pattern =
        Pattern.compile("""/(?:club|public|event)(\d+)(?:$|[/?#])""", Pattern.CASE_INSENSITIVE)
    private val URL_USER_ID_PATTERN: Pattern =
        Pattern.compile("""/id(\d+)(?:$|[/?#])""", Pattern.CASE_INSENSITIVE)
    private val LIVE_BLOG_BLOCK_PATTERN: Pattern =
        Pattern.compile("""\{[^{}]*"blogUrl":"([^"]+)"[^{}]*"isOnline":true[^{}]*\}""")
    private val LIVE_EMBED_URL_PATTERN: Pattern =
        Pattern.compile(""""embedUrl":"https:\\?/\\?/live\.vkvideo\.ru\\?/app\\?/embed\\?/([^"?#/]+)""")
    private val LIVE_CATEGORY_OBJECT_PATTERN: Pattern =
        Pattern.compile(""""category"\s*:\s*\{[^{}]*\}""")
    private val LIVE_USER_OBJECT_PATTERN: Pattern =
        Pattern.compile(""""user"\s*:\s*\{([^{}]*)\}""")
    private val LIVE_STREAM_PREVIEW_PATTERN: Pattern =
        Pattern.compile(""""previewUrl":"([^"]+)"""")
    private val LIVE_STREAM_TITLE_PATTERN: Pattern =
        Pattern.compile(""""title":"([^"]+)"""")
    private val LIVE_STREAM_VIEWERS_PATTERN: Pattern =
        Pattern.compile(""""viewers":(\d+)""")
    private val LIVE_NICK_PATTERN: Pattern =
        Pattern.compile(""""displayName":"([^"]+)"""")
    private val LIVE_AVATAR_PATTERN: Pattern =
        Pattern.compile(""""avatarUrl":"([^"]+)"""")

    suspend fun search(query: String): List<SearchResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        return@withContext try {
            val ajaxResults = searchViaAlVideo(trimmed)
            if (ajaxResults.size <= 1) ajaxResults else ajaxResults.distinctBy { it.videoUrl }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "VK searchViaAlVideo error", e)
            emptyList()
        }
    }

    /**
     * Поиск активных прямых эфиров VK (live.vkvideo.ru + fallback из al_video.php).
     */
    suspend fun searchLiveStreams(query: String): List<SearchResult> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        val liveFromPlatform = try {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val url = if (trimmed.isEmpty()) "https://live.vkvideo.ru/" else "https://live.vkvideo.ru/search?q=$encoded"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", SearchHttpClient.DESKTOP_USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml")
                .build()
            val resp = SearchHttpClient.vkClient.fetchTextCancellable(req)
            if (resp.isSuccessful && resp.body.isNotEmpty()) {
                parseVkVideoLiveHtml(resp.body, trimmed)
            } else emptyList()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "VK live.vkvideo.ru search error", e)
            emptyList()
        }

        val streamQuery = if (trimmed.isEmpty()) "прямой эфир" else "$trimmed прямой эфир"
        val fromAlVideo = try {
            searchViaAlVideo(streamQuery).filter { it.isActiveLiveStream || it.isStreamRecord }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }

        (liveFromPlatform + fromAlVideo).distinctBy { it.videoUrl }
    }

    /**
     * Извлекает уникальные каналы VK из результатов поиска видео, приоритизируя совпадение с запросом.
     */
    fun extractChannelsFromResults(results: List<SearchResult>, query: String): List<Author> {
        val q = query.trim().lowercase()
        val seen = LinkedHashMap<String, Author>()
        for (item in results) {
            val author = item.author ?: continue
            if (author.name.isBlank() || author.name.equals("VK Видео", ignoreCase = true)) continue
            val key = author.id?.toString() ?: author.name.lowercase()
            if (!seen.containsKey(key)) {
                seen[key] = author.copy(platform = "VK")
            }
        }
        if (q.isEmpty()) return seen.values.toList()
        return seen.values.sortedByDescending { a ->
            val n = a.name.lowercase()
            when {
                n == q -> 3
                n.contains(q) -> 2
                q.contains(n) -> 1
                else -> 0
            }
        }.take(10)
    }

    internal fun parseVkVideoLiveHtml(html: String, query: String): List<SearchResult> {
        val qLower = query.trim().lowercase()
        val result = ArrayList<SearchResult>()
        val seenSlugs = HashSet<String>()

        // Primary SSR format on live.vkvideo.ru: each live stream object has embedUrl + isOnline:true + user{...}
        val embedMatcher = LIVE_EMBED_URL_PATTERN.matcher(html)
        while (embedMatcher.find() && result.size < 30) {
            val blogUrl = embedMatcher.group(1)?.trim()?.takeIf {
                it.isNotBlank() && !it.contains(" ") && it.length <= 64
            } ?: continue

            val objBounds = findEnclosingJsonObjectBounds(html, embedMatcher.start())
            val window = if (objBounds != null) {
                html.substring(objBounds.first, objBounds.second)
            } else {
                val start = (embedMatcher.start() - 1800).coerceAtLeast(0)
                val end = (embedMatcher.end() + 1800).coerceAtMost(html.length)
                html.substring(start, end)
            }

            if (!window.contains("\"isOnline\":true")) continue
            if (!seenSlugs.add(blogUrl.lowercase())) continue

            val withoutCategory = LIVE_CATEGORY_OBJECT_PATTERN.matcher(window).replaceAll("")
            val rawTitle = extractLastMatch(LIVE_STREAM_TITLE_PATTERN, withoutCategory) ?: continue
            val title = HtmlTextUtils.unescapeHtml(unescapeSlashes(rawTitle)).trim()
            if (title.isBlank() || title.contains("поможем стримеру найти название", ignoreCase = true)) continue

            val preview = extractLastMatch(LIVE_STREAM_PREVIEW_PATTERN, withoutCategory)
                ?.let { unescapeSlashes(it) }
                ?.takeIf { it.startsWith("http") }

            val viewers = extractLastMatch(LIVE_STREAM_VIEWERS_PATTERN, withoutCategory)?.toIntOrNull()
            val userMatcher = LIVE_USER_OBJECT_PATTERN.matcher(window)
            val userBlock = if (userMatcher.find()) userMatcher.group(1).orEmpty() else window
            val nick = extractLastMatch(LIVE_NICK_PATTERN, userBlock)
                ?.let { HtmlTextUtils.unescapeHtml(unescapeSlashes(it)) }
                ?.takeIf { it.isNotBlank() }
                ?: blogUrl
            val avatar = extractLastMatch(LIVE_AVATAR_PATTERN, userBlock)
                ?.let { unescapeSlashes(it) }
                ?.takeIf { it.startsWith("http") }

            if (qLower.isNotEmpty() &&
                !title.lowercase().contains(qLower) &&
                !nick.lowercase().contains(qLower) &&
                !blogUrl.lowercase().contains(qLower)
            ) {
                continue
            }

            result.add(
                SearchResult(
                    videoUrl = "https://live.vkvideo.ru/$blogUrl",
                    title = title,
                    thumbnailUrl = preview,
                    author = Author(
                        name = nick,
                        avatarUrl = avatar,
                        platform = "VK",
                        url = "https://live.vkvideo.ru/$blogUrl"
                    ),
                    duration = 0,
                    hits = viewers,
                    isLivestream = true,
                    isOnAir = true,
                    streamType = "broadcast",
                    isLiveOverride = true
                )
            )
        }

        if (result.isNotEmpty()) return result

        // Fallback: scan around "isOnline":true for "blogUrl"
        var searchFrom = 0
        while (searchFrom < html.length && result.size < 20) {
            val idx = html.indexOf("\"isOnline\":true", searchFrom)
            if (idx == -1) break
            searchFrom = idx + 15

            val start = (idx - 1800).coerceAtLeast(0)
            val end = (idx + 1800).coerceAtMost(html.length)
            val window = html.substring(start, end)

            val slugMatch = Pattern.compile(""""blogUrl":"([^"]+)"""").matcher(window)
            val slugs = mutableListOf<String>()
            while (slugMatch.find()) {
                val s = slugMatch.group(1)?.trim() ?: continue
                if (s.isNotBlank() && !s.contains(" ") && s.length <= 64) {
                    slugs.add(s)
                }
            }
            val blogUrl = slugs.lastOrNull() ?: continue
            if (!seenSlugs.add(blogUrl.lowercase())) continue

            val withoutCategory = LIVE_CATEGORY_OBJECT_PATTERN.matcher(window).replaceAll("")
            val rawTitle = extractLastMatch(LIVE_STREAM_TITLE_PATTERN, withoutCategory)
                ?: continue
            val title = HtmlTextUtils.unescapeHtml(unescapeSlashes(rawTitle)).trim()
            if (title.isBlank() || title.contains("поможем стримеру найти название", ignoreCase = true)) continue

            val preview = extractLastMatch(LIVE_STREAM_PREVIEW_PATTERN, withoutCategory)
                ?.let { unescapeSlashes(it) }
                ?.takeIf { it.startsWith("http") }

            val viewers = extractLastMatch(LIVE_STREAM_VIEWERS_PATTERN, withoutCategory)?.toIntOrNull()
            val nick = extractLastMatch(LIVE_NICK_PATTERN, window)
                ?.let { HtmlTextUtils.unescapeHtml(unescapeSlashes(it)) }
                ?.takeIf { it.isNotBlank() }
                ?: blogUrl
            val avatar = extractLastMatch(LIVE_AVATAR_PATTERN, window)
                ?.let { unescapeSlashes(it) }
                ?.takeIf { it.startsWith("http") }

            if (qLower.isNotEmpty() &&
                !title.lowercase().contains(qLower) &&
                !nick.lowercase().contains(qLower) &&
                !blogUrl.lowercase().contains(qLower)
            ) {
                continue
            }

            result.add(
                SearchResult(
                    videoUrl = "https://live.vkvideo.ru/$blogUrl",
                    title = title,
                    thumbnailUrl = preview,
                    author = Author(
                        name = nick,
                        avatarUrl = avatar,
                        platform = "VK",
                        url = "https://live.vkvideo.ru/$blogUrl"
                    ),
                    duration = 0,
                    hits = viewers,
                    isLivestream = true,
                    isOnAir = true,
                    streamType = "broadcast",
                    isLiveOverride = true
                )
            )
        }
        return result
    }

    private fun findEnclosingJsonObjectBounds(text: String, insideIndex: Int): Pair<Int, Int>? {
        val maxScan = 3500
        var depth = 0
        var start = -1
        var i = insideIndex
        while (i >= 0 && insideIndex - i <= maxScan) {
            val c = text[i]
            if (c == '}') depth++
            else if (c == '{') {
                if (depth == 0) {
                    start = i
                    break
                }
                depth--
            }
            i--
        }
        if (start == -1) return null

        depth = 0
        var j = start
        while (j < text.length && j - start <= maxScan * 2) {
            val c = text[j]
            if (c == '{') depth++
            else if (c == '}') {
                depth--
                if (depth == 0) {
                    return start to (j + 1)
                }
            }
            j++
        }
        return null
    }

    private fun extractLastMatch(pattern: Pattern, text: String): String? {
        val m = pattern.matcher(text)
        var last: String? = null
        while (m.find()) {
            last = m.group(1)
        }
        return last
    }

    suspend fun getAuthorVideos(authorName: String): List<SearchResult> =
        getAuthorVideos(Author(name = authorName, platform = "VK"), offset = 0).videos

    suspend fun getAuthorVideos(author: Author, offset: Int = 0): VkChannelVideosPage = withContext(Dispatchers.IO) {
        try {
            var ownerId: Long? = author.id ?: extractOwnerIdFromUrl(author.url)
            var resolvedAuthor = author.copy(platform = "VK")

            // If we don't have ownerId (e.g. from legacy history/subscriptions), resolve it via search
            if (ownerId == null && author.name.isNotBlank()) {
                val searchRes = search(author.name)
                val exactMatch = searchRes.firstOrNull {
                    it.author?.name?.equals(author.name, ignoreCase = true) == true && it.author.id != null
                }
                val fuzzyMatch = exactMatch ?: searchRes.firstOrNull {
                    val foundName = it.author?.name.orEmpty()
                    it.author?.id != null && (
                        foundName.contains(author.name, ignoreCase = true) ||
                            author.name.contains(foundName, ignoreCase = true)
                        )
                }
                val matchedAuthor = fuzzyMatch?.author
                if (matchedAuthor?.id != null) {
                    ownerId = matchedAuthor.id
                    resolvedAuthor = resolvedAuthor.copy(
                        id = matchedAuthor.id,
                        avatarUrl = resolvedAuthor.avatarUrl ?: matchedAuthor.avatarUrl,
                        url = resolvedAuthor.url ?: matchedAuthor.url
                    )
                } else {
                    return@withContext VkChannelVideosPage(
                        videos = filterByAuthor(searchRes, author.name),
                        totalCount = searchRes.size,
                        hasMore = false
                    )
                }
            }

            if (ownerId == null) {
                return@withContext VkChannelVideosPage(emptyList(), 0, false)
            }

            resolvedAuthor = resolvedAuthor.copy(id = ownerId)

            val uploaded = fetchChannelSection(ownerId, section = "uploaded", offset = offset, defaultAuthor = resolvedAuthor)
            if (uploaded.videos.isNotEmpty() || offset > 0) {
                return@withContext uploaded
            }

            // Fallback to "all" section if the channel/user has no items in "uploaded"
            fetchChannelSection(ownerId, section = "all", offset = 0, defaultAuthor = resolvedAuthor)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "VK getAuthorVideos error for ${author.name}", e)
            VkChannelVideosPage(emptyList(), 0, false)
        }
    }

    private suspend fun fetchChannelSection(
        ownerId: Long,
        section: String,
        offset: Int,
        defaultAuthor: Author
    ): VkChannelVideosPage {
        val formBody = FormBody.Builder()
            .add("act", "load_videos_silent")
            .add("al", "1")
            .add("oid", ownerId.toString())
            .add("section", section)
            .add("offset", offset.toString())
            .add("need_albums", "0")
            .build()

        val referer = defaultAuthor.url?.takeIf { it.startsWith("http") } ?: "https://vk.com/video"
        val request = Request.Builder()
            .url(AL_VIDEO_URL)
            .header("User-Agent", SearchHttpClient.DESKTOP_USER_AGENT)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Referer", referer)
            .post(formBody)
            .build()

        val response = SearchHttpClient.vkClient.fetchTextCancellable(request)
        if (!response.isSuccessful || response.body.isEmpty()) {
            return VkChannelVideosPage(emptyList(), 0, false)
        }
        return parseChannelVideosResponse(response.body, offset = offset, defaultAuthor = defaultAuthor)
    }

    internal fun extractOwnerIdFromUrl(url: String?): Long? {
        if (url.isNullOrBlank()) return null
        val videoMatcher = URL_VIDEO_OID_PATTERN.matcher(url)
        if (videoMatcher.find()) return videoMatcher.group(1)?.toLongOrNull()

        val oidMatcher = URL_OID_PARAM_PATTERN.matcher(url)
        if (oidMatcher.find()) return oidMatcher.group(1)?.toLongOrNull()

        val clubMatcher = URL_CLUB_PATTERN.matcher(url)
        if (clubMatcher.find()) {
            val id = clubMatcher.group(1)?.toLongOrNull()
            if (id != null) return -id
        }

        val userMatcher = URL_USER_ID_PATTERN.matcher(url)
        if (userMatcher.find()) return userMatcher.group(1)?.toLongOrNull()

        return null
    }

    internal fun filterByAuthor(all: List<SearchResult>, authorName: String): List<SearchResult> {
        val matched = all.filter {
            it.author?.name?.contains(authorName, ignoreCase = true) == true ||
                authorName.contains(it.author?.name ?: "", ignoreCase = true)
        }
        return if (matched.isNotEmpty()) matched else all
    }

    private suspend fun searchViaAlVideo(query: String): List<SearchResult> {
        val formBody = FormBody.Builder()
            .add("act", "search_video")
            .add("al", "1")
            .add("q", query)
            .add("offset", "0")
            .build()

        val request = Request.Builder()
            .url(AL_VIDEO_URL)
            .header("User-Agent", SearchHttpClient.DESKTOP_USER_AGENT)
            .header("X-Requested-With", "XMLHttpRequest")
            .header("Referer", "https://vk.com/video")
            .post(formBody)
            .build()

        val response = SearchHttpClient.vkClient.fetchTextCancellable(request)
        if (!response.isSuccessful || response.body.isEmpty()) return emptyList()
        return parseAlVideoResponse(response.body)
    }

    internal fun parseAlVideoResponse(body: String): List<SearchResult> {
        val element = parseFirstJsonObject(body) ?: return emptyList()
        return try {
            val itemsArray = element["payload"]?.jsonArray
                ?.getOrNull(1)?.jsonArray
                ?.getOrNull(2)?.jsonObject
                ?.get("list")?.jsonArray
                ?: return emptyList()

            parseVideoItemsArray(itemsArray, defaultAuthor = null)
        } catch (e: Exception) {
            Log.e(TAG, "Failed parsing VK search JSON", e)
            emptyList()
        }
    }

    internal fun parseChannelVideosResponse(
        body: String,
        offset: Int = 0,
        defaultAuthor: Author? = null
    ): VkChannelVideosPage {
        val element = parseFirstJsonObject(body) ?: return VkChannelVideosPage(emptyList(), 0, false)
        return try {
            val sectionsObj = element["payload"]?.jsonArray
                ?.getOrNull(1)?.jsonArray
                ?.getOrNull(0) as? JsonObject
                ?: return VkChannelVideosPage(emptyList(), 0, false)

            val sectionObj = (sectionsObj["uploaded"] as? JsonObject)
                ?.takeIf { (it["list"] as? JsonArray)?.isNotEmpty() == true }
                ?: (sectionsObj["all"] as? JsonObject)
                ?: (sectionsObj["uploaded"] as? JsonObject)
                ?: return VkChannelVideosPage(emptyList(), 0, false)

            val itemsArray = sectionObj["list"] as? JsonArray
                ?: return VkChannelVideosPage(emptyList(), 0, false)
            val serverCount = (sectionObj["count"] as? JsonPrimitive)?.intOrNull ?: itemsArray.size
            val videos = parseVideoItemsArray(itemsArray, defaultAuthor = defaultAuthor)
                .distinctBy { it.videoUrl }
            val hasMore = itemsArray.isNotEmpty() && (offset + itemsArray.size) < serverCount

            VkChannelVideosPage(
                videos = videos,
                totalCount = serverCount,
                hasMore = hasMore
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed parsing VK channel JSON", e)
            VkChannelVideosPage(emptyList(), 0, false)
        }
    }

    private fun itemField(itemElem: JsonElement, index: Int): JsonElement? {
        return when (itemElem) {
            is JsonArray -> itemElem.getOrNull(index)
            is JsonObject -> itemElem[index.toString()]
            else -> null
        }
    }

    private fun parseVideoItemsArray(
        itemsArray: JsonArray,
        defaultAuthor: Author?
    ): List<SearchResult> {
        val list = ArrayList<SearchResult>(itemsArray.size)
        for (itemElem in itemsArray) {
            val isArrayOrObj = itemElem is JsonArray || itemElem is JsonObject
            if (!isArrayOrObj) continue

            val ownerId = (itemField(itemElem, 0) as? JsonPrimitive)?.longOrNull ?: continue
            val videoId = (itemField(itemElem, 1) as? JsonPrimitive)?.longOrNull ?: continue
            val rawTitle = (itemField(itemElem, 3) as? JsonPrimitive)?.contentOrNull ?: continue
            val title = HtmlTextUtils.unescapeHtml(rawTitle)
            if (title.isBlank()) continue

            val rawThumb = (itemField(itemElem, 2) as? JsonPrimitive)?.contentOrNull ?: ""
            val flags = (itemField(itemElem, 4) as? JsonPrimitive)?.intOrNull ?: 0
            val durationText = (itemField(itemElem, 5) as? JsonPrimitive)?.contentOrNull
            val rawOwner = (itemField(itemElem, 8) as? JsonPrimitive)?.contentOrNull ?: ""
            val timestampSec = (itemField(itemElem, 9) as? JsonPrimitive)?.longOrNull
            val viewsCount = (itemField(itemElem, 10) as? JsonPrimitive)?.intOrNull
            val rawDurationSec = (itemField(itemElem, 19) as? JsonPrimitive)?.intOrNull
            val rawItemUrl = (itemField(itemElem, 20) as? JsonPrimitive)?.contentOrNull
                ?.let { unescapeSlashes(it) }
            val rawLiveUrl = (itemField(itemElem, 46) as? JsonPrimitive)?.contentOrNull
                ?.let { unescapeSlashes(it) }

            val thumb = unescapeSlashes(rawThumb).takeIf { it.startsWith("http") }

            val fallbackName = defaultAuthor?.name?.takeIf { it.isNotBlank() } ?: "VK Видео"
            val authorName = if (rawOwner.isNotEmpty()) {
                val m = OWNER_NAME_PATTERN.matcher(rawOwner)
                if (m.find()) {
                    HtmlTextUtils.unescapeHtml(m.group(1) ?: "").ifBlank { fallbackName }
                } else {
                    fallbackName
                }
            } else {
                fallbackName
            }

            // Prefer userapi/ava=1 URL, falling back to index 35, then defaultAuthor.avatarUrl
            var rawAvatar: String? = null
            val iterElems: Collection<JsonElement> = when (itemElem) {
                is JsonArray -> itemElem
                is JsonObject -> itemElem.values
            }
            for (elem in iterElems) {
                if (elem is JsonPrimitive && elem.isString) {
                    val c = elem.content
                    if (c.startsWith("http") && (c.contains("ava=1") || (c.contains("userapi.com") && c.contains("crop=")))) {
                        rawAvatar = c
                        break
                    }
                }
            }
            if (rawAvatar == null) {
                rawAvatar = (itemField(itemElem, 35) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            }
            val avatarUrl = rawAvatar?.let { unescapeSlashes(it) }?.takeIf { it.startsWith("http") }
                ?: defaultAuthor?.avatarUrl

            val rawOwnerUrl = (itemField(itemElem, 39) as? JsonPrimitive)?.contentOrNull
            val ownerUrl = rawOwnerUrl?.let { unescapeSlashes(it) }?.takeIf { it.startsWith("http") }
                ?: defaultAuthor?.url

            val durationSec = rawDurationSec ?: HtmlTextUtils.parseDurationSeconds(durationText)
            val createdTs = timestampSec?.let { formatUtcIsoSec(it) }

            val hasLiveFlag = (flags and VK_LIVE_FLAG) != 0
            val hasLiveUrl = (!rawItemUrl.isNullOrBlank() && rawItemUrl.contains("/live", ignoreCase = true)) ||
                (!rawLiveUrl.isNullOrBlank() && rawLiveUrl.contains("/live", ignoreCase = true))
            val durLower = durationText?.lowercase().orEmpty()
            val durLooksLive = durLower.contains("live") || durLower.contains("эфир") || durLower.contains("сейчас")
            val isLiveNow = (hasLiveFlag || hasLiveUrl || durLooksLive) && ((durationSec ?: 0) == 0 || durLooksLive)
            val isRecordedStream = !isLiveNow && (hasLiveFlag || hasLiveUrl) && (durationSec ?: 0) > 0

            val resolvedVideoUrl = when {
                hasLiveUrl && !rawLiveUrl.isNullOrBlank() && rawLiveUrl.startsWith("http") -> rawLiveUrl
                hasLiveUrl && !rawItemUrl.isNullOrBlank() && rawItemUrl.startsWith("http") -> rawItemUrl
                else -> "https://vk.com/video${ownerId}_$videoId"
            }

            list.add(
                SearchResult(
                    videoUrl = resolvedVideoUrl,
                    title = title,
                    thumbnailUrl = thumb,
                    author = Author(
                        id = ownerId,
                        name = authorName,
                        avatarUrl = avatarUrl,
                        platform = "VK",
                        url = ownerUrl
                    ),
                    duration = durationSec,
                    hits = viewsCount,
                    createdTs = createdTs,
                    publicationTs = createdTs,
                    isLivestream = isLiveNow || isRecordedStream,
                    isOnAir = isLiveNow,
                    streamType = when {
                        isLiveNow -> "broadcast"
                        isRecordedStream -> "record"
                        else -> null
                    },
                    isLiveOverride = if (isLiveNow) true else null,
                    isStreamRecordOverride = if (isRecordedStream) true else null
                )
            )
        }
        return list
    }

    private fun parseFirstJsonObject(body: String): JsonObject? {
        val jsonStart = body.indexOf('{')
        if (jsonStart == -1) return null

        // First try full slice up to last '}' (fast path for single JSON response)
        val jsonEnd = body.lastIndexOf('}')
        if (jsonEnd > jsonStart) {
            try {
                return RetrofitClient.json.parseToJsonElement(body.substring(jsonStart, jsonEnd + 1)).jsonObject
            } catch (_: Exception) {
                // Fall through to balanced-brace extraction (when VK appends a second JSON line)
            }
        }

        // Balanced-brace scan ignoring string literals
        var depth = 0
        var inString = false
        var escaped = false
        for (i in jsonStart until body.length) {
            val c = body[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (inString) {
                if (c == '\\') escaped = true
                else if (c == '"') inString = false
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        return try {
                            RetrofitClient.json.parseToJsonElement(body.substring(jsonStart, i + 1)).jsonObject
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }
        }
        return null
    }

    private fun unescapeSlashes(input: String): String {
        return if (input.indexOf("\\/") >= 0) input.replace("\\/", "/") else input
    }

    private fun formatUtcIsoSec(epochSec: Long): String? = try {
        UTC_ISO_FORMATTER.get()?.format(Date(epochSec * 1000L))
    } catch (_: Exception) {
        null
    }
}
