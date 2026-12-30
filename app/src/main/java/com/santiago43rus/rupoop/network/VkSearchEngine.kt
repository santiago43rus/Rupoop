package com.santiago43rus.rupoop.network

import android.util.Log
import com.santiago43rus.rupoop.data.Author
import com.santiago43rus.rupoop.data.SearchResult
import com.santiago43rus.rupoop.util.HtmlTextUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.Request
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.regex.Pattern

data class VkChannelVideosPage(
    val videos: List<SearchResult>,
    val totalCount: Int = 0,
    val hasMore: Boolean = false
)

object VkSearchEngine {

    private const val TAG = "VkSearchEngine"
    private const val AL_VIDEO_URL = "https://vk.com/al_video.php"

    private val UTC_ISO_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(ZoneOffset.UTC)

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

    private fun parseVideoItemsArray(
        itemsArray: JsonArray,
        defaultAuthor: Author?
    ): List<SearchResult> {
        val list = ArrayList<SearchResult>(itemsArray.size)
        for (itemElem in itemsArray) {
            val item = itemElem as? JsonArray ?: continue
            if (item.size < 4) continue

            val ownerId = (item[0] as? JsonPrimitive)?.longOrNull ?: continue
            val videoId = (item[1] as? JsonPrimitive)?.longOrNull ?: continue
            val rawTitle = (item[3] as? JsonPrimitive)?.contentOrNull ?: continue
            val title = HtmlTextUtils.unescapeHtml(rawTitle)
            if (title.isBlank()) continue

            val rawThumb = (item[2] as? JsonPrimitive)?.contentOrNull ?: ""
            val durationText = (item.getOrNull(5) as? JsonPrimitive)?.contentOrNull
            val rawOwner = (item.getOrNull(8) as? JsonPrimitive)?.contentOrNull ?: ""
            val timestampSec = (item.getOrNull(9) as? JsonPrimitive)?.longOrNull
            val viewsCount = (item.getOrNull(10) as? JsonPrimitive)?.intOrNull
            val rawDurationSec = (item.getOrNull(19) as? JsonPrimitive)?.intOrNull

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
            for (i in 0 until item.size) {
                val elem = item[i]
                if (elem is JsonPrimitive && elem.isString) {
                    val c = elem.content
                    if (c.startsWith("http") && (c.contains("ava=1") || (c.contains("userapi.com") && c.contains("crop=")))) {
                        rawAvatar = c
                        break
                    }
                }
            }
            if (rawAvatar == null) {
                rawAvatar = (item.getOrNull(35) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            }
            val avatarUrl = rawAvatar?.let { unescapeSlashes(it) }?.takeIf { it.startsWith("http") }
                ?: defaultAuthor?.avatarUrl

            val rawOwnerUrl = (item.getOrNull(39) as? JsonPrimitive)?.contentOrNull
            val ownerUrl = rawOwnerUrl?.let { unescapeSlashes(it) }?.takeIf { it.startsWith("http") }
                ?: defaultAuthor?.url

            val durationSec = rawDurationSec ?: HtmlTextUtils.parseDurationSeconds(durationText)
            val createdTs = timestampSec?.let { formatUtcIsoSec(it) }

            list.add(
                SearchResult(
                    videoUrl = "https://vk.com/video${ownerId}_$videoId",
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
                    publicationTs = createdTs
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
        UTC_ISO_FORMATTER.format(Instant.ofEpochSecond(epochSec))
    } catch (_: Exception) {
        null
    }
}
