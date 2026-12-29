package com.santiago43rus.rupoop.network

import android.util.Log
import com.santiago43rus.rupoop.data.Author
import com.santiago43rus.rupoop.data.SearchResult
import com.santiago43rus.rupoop.util.HtmlTextUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.Request
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.regex.Pattern

object VkSearchEngine {

    private const val TAG = "VkSearchEngine"
    private const val AL_VIDEO_URL = "https://vk.com/al_video.php"

    private val UTC_ISO_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss").withZone(ZoneOffset.UTC)

    private val OWNER_NAME_PATTERN: Pattern =
        Pattern.compile("""<a[^>]*>(.*?)</a>""", Pattern.CASE_INSENSITIVE or Pattern.DOTALL)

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
        val jsonStart = body.indexOf('{')
        val jsonEnd = body.lastIndexOf('}')
        if (jsonStart == -1 || jsonEnd <= jsonStart) return emptyList()

        return try {
            val jsonStr = body.substring(jsonStart, jsonEnd + 1)
            val element = RetrofitClient.json.parseToJsonElement(jsonStr).jsonObject
            val itemsArray = element["payload"]?.jsonArray
                ?.getOrNull(1)?.jsonArray
                ?.getOrNull(2)?.jsonObject
                ?.get("list")?.jsonArray
                ?: return emptyList()

            val list = ArrayList<SearchResult>(itemsArray.size)
            for (itemElem in itemsArray) {
                val item = itemElem.jsonArray
                if (item.size < 4) continue

                val ownerId = item[0].jsonPrimitive.longOrNull ?: continue
                val videoId = item[1].jsonPrimitive.longOrNull ?: continue
                val rawTitle = item[3].jsonPrimitive.contentOrNull ?: continue
                val title = HtmlTextUtils.unescapeHtml(rawTitle)
                if (title.isBlank()) continue

                val rawThumb = item[2].jsonPrimitive.contentOrNull ?: ""
                val durationText = item.getOrNull(5)?.jsonPrimitive?.contentOrNull
                val rawOwner = item.getOrNull(8)?.jsonPrimitive?.contentOrNull ?: ""
                val timestampSec = item.getOrNull(9)?.jsonPrimitive?.longOrNull
                val viewsCount = item.getOrNull(10)?.jsonPrimitive?.intOrNull
                val rawDurationSec = item.getOrNull(19)?.jsonPrimitive?.intOrNull

                val thumb = unescapeSlashes(rawThumb).takeIf { it.startsWith("http") }

                val authorName = if (rawOwner.isNotEmpty()) {
                    val m = OWNER_NAME_PATTERN.matcher(rawOwner)
                    if (m.find()) {
                        HtmlTextUtils.unescapeHtml(m.group(1) ?: "").ifBlank { "VK Видео" }
                    } else {
                        "VK Видео"
                    }
                } else {
                    "VK Видео"
                }

                // Prefer userapi/ava=1 URL, falling back to index 35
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
                    rawAvatar = item.getOrNull(35)?.jsonPrimitive?.contentOrNull
                }
                val avatarUrl = rawAvatar?.let { unescapeSlashes(it) }?.takeIf { it.startsWith("http") }

                val durationSec = rawDurationSec ?: HtmlTextUtils.parseDurationSeconds(durationText)
                val createdTs = timestampSec?.let { formatUtcIsoSec(it) }

                list.add(
                    SearchResult(
                        videoUrl = "https://vk.com/video${ownerId}_$videoId",
                        title = title,
                        thumbnailUrl = thumb,
                        author = Author(name = authorName, avatarUrl = avatarUrl, platform = "VK"),
                        duration = durationSec,
                        hits = viewsCount,
                        createdTs = createdTs,
                        publicationTs = createdTs
                    )
                )
            }
            list
        } catch (e: Exception) {
            Log.e(TAG, "Failed parsing VK JSON", e)
            emptyList()
        }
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
