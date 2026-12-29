package com.santiago43rus.rupoop.parser

import android.util.Log
import com.santiago43rus.rupoop.network.SearchHttpClient
import com.santiago43rus.rupoop.network.fetchTextCancellable
import com.santiago43rus.rupoop.network.resolveRedirectUrlCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

object VkVideoParser {

    private const val TAG = "VkVideoParser"
    private const val USER_AGENT = SearchHttpClient.DESKTOP_USER_AGENT

    private val OID_ID_PATTERN = Pattern.compile("""video(-?\d+)_(\d+)""")
    private val CLIP_PATTERN = Pattern.compile("""clip(-?\d+)_(\d+)""")
    private val patternCache = ConcurrentHashMap<String, Pattern>()

    private fun cachedPattern(regex: String, flags: Int): Pattern {
        val key = "$flags:$regex"
        return patternCache.computeIfAbsent(key) { Pattern.compile(regex, flags) }
    }

    fun isVkUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("vk.com") ||
                lower.contains("vk.ru") ||
                lower.contains("vkvideo.ru") ||
                lower.contains("vksport.vk.com") ||
                lower.contains("vkclips.ru") ||
                lower.contains("multiqr.ru") ||
                lower.contains("vk.cc")
    }

    internal fun isAgeRestrictedPayload(body: String): Boolean {
        val lower = body.lowercase()
        return lower.contains("adult_content") ||
                lower.contains("\"is_adult\":true") ||
                lower.contains("\"is_adult\":1") ||
                lower.contains("\"adult\":1") ||
                lower.contains("\"age_restriction\":18") ||
                lower.contains("для взрослых") ||
                lower.contains("возрастное ограничение") ||
                lower.contains("подтвердите, что вам исполнилось 18") ||
                lower.contains("18+ для просмотра")
    }

    private suspend fun resolveShortUrlIfNeeded(url: String): String {
        val lower = url.lowercase()
        if (!lower.contains("vk.cc") && !lower.contains("multiqr.ru")) return url
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .head()
                .build()
            SearchHttpClient.vkClient.resolveRedirectUrlCancellable(req)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            url
        }
    }

    suspend fun parse(url: String, ageConfirmed: Boolean = false): ParsedVideo? = withContext(Dispatchers.IO) {
        try {
            val normalizedUrl = resolveShortUrlIfNeeded(normalizeVkUrl(url))
            val (oid, id, hash) = extractVkVideoParams(normalizedUrl)
            var sawAgeGate = false

            // Method 1: Use VK AJAX API (al_video.php) - the most reliable method
            if (oid != null && id != null) {
                val (ajaxResult, ageGate) = fetchFromAlVideo(oid, id, normalizedUrl, ageConfirmed)
                if (ageGate) sawAgeGate = true
                if (ajaxResult != null) return@withContext ajaxResult
            }

            // Method 2: Use VK Video Ext Embed
            if (oid != null && id != null) {
                val confirmParam = if (ageConfirmed) "&confirm=1&adult=1&age_confirmed=1" else ""
                val embedUrl = "https://vk.com/video_ext.php?oid=$oid&id=$id" +
                        (if (!hash.isNullOrEmpty()) "&hash=$hash" else "") +
                        confirmParam
                val (embedResult, ageGate) = fetchFromHtml(embedUrl, normalizedUrl, ageConfirmed)
                if (ageGate) sawAgeGate = true
                if (embedResult != null) return@withContext embedResult
            }

            // Method 3: Load page HTML directly
            val (pageResult, ageGate) = fetchFromHtml(normalizedUrl, normalizedUrl, ageConfirmed)
            if (ageGate) sawAgeGate = true
            if (pageResult != null) return@withContext pageResult

            if (sawAgeGate && !ageConfirmed) {
                return@withContext ParsedVideo(
                    videoUrl = normalizedUrl,
                    streamUrl = "",
                    title = "Видео 18+ (Для взрослых)",
                    authorName = "VK Видео",
                    sourceName = "VK",
                    isAgeRestricted = true
                )
            }

            Log.w(TAG, "All VK parsing methods failed for $url")
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing VK video: $url", e)
            null
        }
    }

    private suspend fun fetchFromAlVideo(
        oid: String,
        id: String,
        originalUrl: String,
        ageConfirmed: Boolean
    ): Pair<ParsedVideo?, Boolean> {
        try {
            val formBuilder = FormBody.Builder()
                .add("act", "show")
                .add("al", "1")
                .add("video", "${oid}_$id")
            if (ageConfirmed) {
                formBuilder.add("confirm", "1")
                formBuilder.add("adult", "1")
                formBuilder.add("age_confirmed", "1")
                formBuilder.add("module", "video")
            }

            val reqBuilder = Request.Builder()
                .url("https://vk.com/al_video.php")
                .header("User-Agent", USER_AGENT)
                .header("X-Requested-With", "XMLHttpRequest")
                .header("Referer", "https://vk.com/")
            if (ageConfirmed) {
                reqBuilder.header("Cookie", "remixage_confirmed=1; remixadult=1")
            }
            val request = reqBuilder.post(formBuilder.build()).build()

            val response = SearchHttpClient.vkClient.fetchTextCancellable(request)
            if (!response.isSuccessful || response.body.isEmpty()) return null to false
            val body = response.body

            val ageRestricted = isAgeRestrictedPayload(body)
            val streamUrl = extractStreamUrl(body) ?: return null to ageRestricted

            var title = extractRegex(body, """["']md_title["']\s*:\s*["']([^"']+)["']""")
                ?: extractRegex(body, """<!title>(.*?)<!>""")
                ?: "VK Видео"
            title = cleanTitle(unescapeJson(title))

            val thumbnail = extractRegex(body, """["']thumb["']\s*:\s*["']([^"']+)["']""")
                ?.let { unescapeJson(it) }

            val author = extractRegex(body, """["']md_author["']\s*:\s*["']([^"']+)["']""")
                ?.let { unescapeJson(it) }
                ?: "VK Видео"

            val durationStr = extractRegex(body, """["']duration["']\s*:\s*(\d+)""")
            val duration = durationStr?.toLongOrNull()

            val viewsStr = extractRegex(body, """["']views["']\s*:\s*(\d+)""")
                ?: extractRegex(body, """["']views_count["']\s*:\s*(\d+)""")
                ?: extractRegex(body, """(\d+[\d\s]*)\s+просмотр""")?.replace(Regex("""\s+"""), "")
            val views = viewsStr?.toIntOrNull()

            val authorAvatar = extractRegex(body, """["']author_photo["']\s*:\s*["']([^"']+)["']""")
                ?: extractRegex(body, """["']author_thumb["']\s*:\s*["']([^"']+)["']""")
                ?: extractRegex(body, """["']author_img["']\s*:\s*["']([^"']+)["']""")
                ?: extractRegex(body, """["']author_image["']\s*:\s*["']([^"']+)["']""")
                ?: extractRegex(body, """(https?:\\\/\\\/[^\s"'\\]+?(?:userapi\.com)[^\s"'\\]+)""")
            val cleanAvatar = authorAvatar?.let { unescapeJson(it).replace("\\/", "/") }

            return ParsedVideo(
                videoUrl = originalUrl,
                streamUrl = streamUrl,
                title = title,
                thumbnailUrl = thumbnail,
                authorName = author,
                authorAvatarUrl = cleanAvatar,
                durationSeconds = duration,
                viewsCount = views,
                headers = mapOf(
                    "User-Agent" to USER_AGENT,
                    "Referer" to "https://vk.com/"
                ),
                sourceName = "VK",
                isAgeRestricted = ageRestricted
            ) to ageRestricted
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "al_video.php failed for ${oid}_$id", e)
            return null to false
        }
    }

    private suspend fun fetchFromHtml(
        targetUrl: String,
        originalUrl: String,
        ageConfirmed: Boolean
    ): Pair<ParsedVideo?, Boolean> {
        try {
            val reqBuilder = Request.Builder()
                .url(targetUrl)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7")
            if (ageConfirmed) {
                reqBuilder.header("Cookie", "remixage_confirmed=1; remixadult=1")
            }
            val request = reqBuilder.build()

            val response = SearchHttpClient.vkClient.fetchTextCancellable(request)
            if (!response.isSuccessful || response.body.isEmpty()) return null to false
            val html = response.body

            val ageRestricted = isAgeRestrictedPayload(html)
            val streamUrl = extractStreamUrl(html) ?: return null to ageRestricted

            var title = extractMetaContent(html, "og:title")
                ?: extractTagContent(html, "title")
                ?: extractRegex(html, """["']md_title["']\s*:\s*["']([^"']+)["']""")
                ?: "VK Видео"
            title = cleanTitle(unescapeHtml(unescapeJson(title)))

            val thumbnail = extractMetaContent(html, "og:image")
                ?: extractRegex(html, """["']thumb["']\s*:\s*["']([^"']+)["']""")?.let { unescapeJson(it) }

            val author = extractRegex(html, """["']md_author["']\s*:\s*["']([^"']+)["']""")?.let { unescapeJson(it) }
                ?: extractRegex(html, """["']author_name["']\s*:\s*["']([^"']+)["']""")?.let { unescapeJson(it) }
                ?: extractMetaContent(html, "og:site_name")
                ?: "VK Видео"

            val viewsStr = extractRegex(html, """["']views["']\s*:\s*(\d+)""")
                ?: extractRegex(html, """["']views_count["']\s*:\s*(\d+)""")
                ?: extractRegex(html, """(\d+[\d\s]*)\s+просмотр""")?.replace(Regex("""\s+"""), "")
            val views = viewsStr?.toIntOrNull()

            val authorAvatar = extractRegex(html, """["']author_photo["']\s*:\s*["']([^"']+)["']""")
                ?: extractRegex(html, """["']author_thumb["']\s*:\s*["']([^"']+)["']""")
                ?: extractRegex(html, """(https?:\\\/\\\/[^\s"'\\]+?(?:userapi\.com)[^\s"'\\]+)""")
            val cleanAvatar = authorAvatar?.let { unescapeJson(it).replace("\\/", "/") }

            return ParsedVideo(
                videoUrl = originalUrl,
                streamUrl = streamUrl,
                title = title,
                thumbnailUrl = thumbnail,
                authorName = author,
                authorAvatarUrl = cleanAvatar,
                viewsCount = views,
                headers = mapOf(
                    "User-Agent" to USER_AGENT,
                    "Referer" to "https://vk.com/"
                ),
                sourceName = "VK",
                isAgeRestricted = ageRestricted
            ) to ageRestricted
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "fetchFromHtml failed for $targetUrl", e)
            return null to false
        }
    }

    private fun extractVkVideoParams(url: String): Triple<String?, String?, String?> {
        var oid: String? = null
        var id: String? = null
        var hash: String? = null

        val oidIdMatcher = OID_ID_PATTERN.matcher(url)
        if (oidIdMatcher.find()) {
            oid = oidIdMatcher.group(1)
            id = oidIdMatcher.group(2)
        }

        val clipMatcher = CLIP_PATTERN.matcher(url)
        if (clipMatcher.find()) {
            oid = clipMatcher.group(1)
            id = clipMatcher.group(2)
        }

        val queryOid = extractQueryParam(url, "oid")
        val queryId = extractQueryParam(url, "id")
        val queryHash = extractQueryParam(url, "hash")

        if (queryOid != null) oid = queryOid
        if (queryId != null) id = queryId
        if (queryHash != null) hash = queryHash

        return Triple(oid, id, hash)
    }

    private fun extractQueryParam(url: String, paramName: String): String? {
        val pattern = cachedPattern("""[?&]$paramName=([^&#]+)""", 0)
        val matcher = pattern.matcher(url)
        return if (matcher.find()) matcher.group(1) else null
    }

    private fun extractStreamUrl(htmlOrJson: String): String? {
        // Priority 1: HLS in params or json
        val hlsRegexes = listOf(
            """(?:["']hls["']|hls)\s*:\s*["']([^"']+)["']""",
            """(?:["']hls_live["']|hls_live)\s*:\s*["']([^"']+)["']""",
            """["']manifest["']\s*:\s*["']([^"']+)["']"""
        )
        for (rgx in hlsRegexes) {
            val match = extractRegex(htmlOrJson, rgx)
            if (!match.isNullOrBlank()) {
                val cleaned = unescapeJson(match)
                if (cleaned.startsWith("http")) return cleaned
            }
        }

        // Priority 2: Direct MP4 resolutions (2160p, 1440p, 1080p, 720p, 480p, 360p, 240p)
        val qualities = listOf("url2160", "url1440", "url1080", "url720", "url480", "url360", "url240")
        for (q in qualities) {
            val qRegex = """(?:["']$q["']|$q)\s*:\s*["']([^"']+)["']"""
            val match = extractRegex(htmlOrJson, qRegex)
            if (!match.isNullOrBlank()) {
                val cleaned = unescapeJson(match)
                if (cleaned.startsWith("http")) return cleaned
            }
        }

        // Priority 3: Direct .m3u8 link in scripts or html attributes
        val generalHls = extractRegex(htmlOrJson, """(https?:\\\/\\\/[^"'\s<>\\]+?\.m3u8[^"'\s<>\\]*)""")
            ?: extractRegex(htmlOrJson, """(https?:\/\/[^"'\s<>\\]+?\.m3u8[^"'\s<>\\]*)""")
        if (generalHls != null) {
            val cleaned = unescapeJson(generalHls)
            if (cleaned.startsWith("http")) return cleaned
        }

        // Priority 4: Direct .mp4 link
        val generalMp4 = extractRegex(htmlOrJson, """(https?:\\\/\\\/[^"'\s<>\\]+?\.mp4[^"'\s<>\\]*)""")
            ?: extractRegex(htmlOrJson, """(https?:\/\/[^"'\s<>\\]+?\.mp4[^"'\s<>\\]*)""")
        if (generalMp4 != null) {
            val cleaned = unescapeJson(generalMp4)
            if (cleaned.startsWith("http")) return cleaned
        }

        return null
    }

    private fun normalizeVkUrl(url: String): String {
        var cleanUrl = url.trim()
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            cleanUrl = "https://$cleanUrl"
        }
        return cleanUrl
    }

    private fun unescapeJson(text: String): String {
        return text
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("&amp;", "&")
            .replace("&#38;", "&")
            .replace("&quot;", "")
            .replace("\\\"", "\"")
            .replace("\\n", " ")
            .trim()
    }

    private fun extractMetaContent(html: String, property: String): String? {
        val pattern = cachedPattern(
            """<meta\s+[^>]*property=["']${Pattern.quote(property)}["'][^>]*content=["']([^"']*)["']""",
            Pattern.CASE_INSENSITIVE
        )
        var matcher = pattern.matcher(html)
        if (matcher.find()) return matcher.group(1)

        val namePattern = cachedPattern(
            """<meta\s+[^>]*name=["']${Pattern.quote(property)}["'][^>]*content=["']([^"']*)["']""",
            Pattern.CASE_INSENSITIVE
        )
        matcher = namePattern.matcher(html)
        if (matcher.find()) return matcher.group(1)

        return null
    }

    private fun extractTagContent(html: String, tag: String): String? {
        val pattern = cachedPattern(
            """<$tag[^>]*>(.*?)</$tag>""",
            Pattern.CASE_INSENSITIVE or Pattern.DOTALL
        )
        val matcher = pattern.matcher(html)
        return if (matcher.find()) matcher.group(1)?.trim() else null
    }

    private fun extractRegex(html: String, regex: String): String? {
        val pattern = cachedPattern(regex, Pattern.CASE_INSENSITIVE)
        val matcher = pattern.matcher(html)
        return if (matcher.find()) matcher.group(1) else null
    }

    private fun cleanTitle(rawTitle: String): String {
        return rawTitle
            .replace(" | ВКонтакте", "")
            .replace(" | VK Видео", "")
            .replace(" | VK", "")
            .replace(" - Смотреть видео онлайн", "")
            .trim()
    }

    private fun unescapeHtml(text: String): String {
        return text
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&ndash;", "–")
            .replace("&mdash;", "—")
            .replace("&#160;", " ")
            .replace("&nbsp;", " ")
    }
}
