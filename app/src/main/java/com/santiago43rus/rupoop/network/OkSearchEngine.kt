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
import okhttp3.Request
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.regex.Pattern

object OkSearchEngine {

    private const val TAG = "OkSearchEngine"
    private const val DEFAULT_OK_AVATAR = "https://ok.ru/favicon.ico"
    private const val DATA_PROPS_MARKER = "data-props=\""
    private const val TAG_MARKER = "<video-search-result"

    private val UTC_ISO_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(ZoneOffset.UTC)

    private val CARD_PATTERN: Pattern = Pattern.compile(
        """data-movie-id=["'](\d+)["'](.*?)(?=<div[^>]+data-movie-id=|</body>|</html>)""",
        Pattern.DOTALL or Pattern.CASE_INSENSITIVE
    )
    private val POSTER_DATA_SRC_PATTERN: Pattern =
        Pattern.compile("""data-poster-src=["'](https?://[^"']+)["']""", Pattern.CASE_INSENSITIVE)
    private val POSTER_SRC_PATTERN: Pattern =
        Pattern.compile("""src=["'](https?://[^"']+)["']""", Pattern.CASE_INSENSITIVE)
    private val DURATION_PATTERN: Pattern = Pattern.compile(
        """class=["'][^"']*video-card_duration[^"']*["'][^>]*>(.*?)<""",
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

    suspend fun getAuthorVideos(authorName: String): List<SearchResult> = withContext(Dispatchers.IO) {
        return@withContext filterByAuthor(search(authorName), authorName)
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

        val response = SearchHttpClient.baseClient.fetchTextCancellable(request)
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

                                val rawAvatar = userObj?.let { obj ->
                                    obj["picAvatar"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["picUrl"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["avatar"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["photo"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["pic128x128"]?.jsonPrimitive?.contentOrNull
                                        ?: obj["pic640x640"]?.jsonPrimitive?.contentOrNull
                                } ?: groupObj?.let { obj ->
                                    obj["picAvatar"]?.jsonPrimitive?.contentOrNull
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
                                        author = Author(name = authorName, avatarUrl = authorAvatar, platform = "OK"),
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
            val matcher = CARD_PATTERN.matcher(html)
            val seenIds = HashSet<String>(32)

            while (matcher.find()) {
                val movieId = matcher.group(1) ?: continue
                if (!seenIds.add(movieId)) continue

                val block = matcher.group(2) ?: ""
                val posterRaw = matchFirst(POSTER_DATA_SRC_PATTERN, block)
                    ?: matchFirst(POSTER_SRC_PATTERN, block)
                val poster = if (posterRaw != null && posterRaw.indexOf("&amp;") >= 0) {
                    posterRaw.replace("&amp;", "&")
                } else {
                    posterRaw
                }

                val durationText = matchFirst(DURATION_PATTERN, block)
                val durationSec = HtmlTextUtils.parseDurationSeconds(durationText)

                var rawTitle = matchFirst(TITLE_ATTR_PATTERN, block)
                    ?: matchFirst(TITLE_LINK_PATTERN, block)
                    ?: matchFirst(ALT_ATTR_PATTERN, block)
                    ?: "Видео Одноклассники"

                rawTitle = decodeUrlIfNeeded(rawTitle)
                val title = HtmlTextUtils.unescapeHtml(rawTitle)
                if (title.isBlank()) continue

                list.add(
                    SearchResult(
                        videoUrl = "https://ok.ru/video/$movieId",
                        title = title,
                        thumbnailUrl = poster,
                        author = Author(name = "Одноклассники", platform = "OK"),
                        duration = durationSec
                    )
                )
            }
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

    private fun normalizeUrlOrNull(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        return when {
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            raw.startsWith("//") -> "https:$raw"
            else -> "https://$raw"
        }
    }

    private fun formatUtcIso(epochMs: Long): String? = try {
        UTC_ISO_FORMATTER.format(Instant.ofEpochMilli(epochMs))
    } catch (_: Exception) {
        null
    }

    private fun matchFirst(pattern: Pattern, input: String): String? {
        val matcher = pattern.matcher(input)
        return if (matcher.find()) matcher.group(1) else null
    }
}
