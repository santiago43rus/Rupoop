package com.santiago43rus.rupoop.parser

import android.util.Log
import com.santiago43rus.rupoop.network.RetrofitClient
import com.santiago43rus.rupoop.network.SearchHttpClient
import com.santiago43rus.rupoop.network.fetchTextCancellable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.regex.Pattern

object UniversalVideoParser {

    private const val TAG = "UniversalVideoParser"
    private val CDN_HLS_REGEX = Regex(""""hlsUrl"\s*:\s*"([^"]+)"""")
    private val CDN_FHD_REGEX = Regex(""""mpegFullHdUrl"\s*:\s*"([^"]+)"""")
    private val CDN_HIGH_REGEX = Regex(""""mpegHighUrl"\s*:\s*"([^"]+)"""")
    private val CDN_MED_REGEX = Regex(""""mpegMediumUrl"\s*:\s*"([^"]+)"""")

    private val DOMAIN_URL_PATTERN = Pattern.compile(
        """^[a-zA-Z0-9][-a-zA-Z0-9.]*\.[a-zA-Z]{2,}(?:/[^\s]*)?$""",
        Pattern.CASE_INSENSITIVE
    )

    fun isHttpUrl(queryOrUrl: String): Boolean {
        val trimmed = queryOrUrl.trim()
        if (trimmed.isEmpty() || trimmed.contains(" ")) return false
        if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) return true
        val lower = trimmed.lowercase()
        val knownPrefixes = listOf(
            "vk.com/", "m.vk.com/", "www.vk.com/", "vksport.vk.com/",
            "vk.ru/", "m.vk.ru/", "www.vk.ru/",
            "vkvideo.ru/", "m.vkvideo.ru/", "www.vkvideo.ru/",
            "vkclips.ru/", "www.vkclips.ru/", "multiqr.ru/", "www.multiqr.ru/", "vk.cc/",
            "rutube.ru/", "m.rutube.ru/", "www.rutube.ru/",
            "ok.ru/", "m.ok.ru/", "www.ok.ru/",
            "odnoklassniki.ru/", "m.odnoklassniki.ru/", "www.odnoklassniki.ru/",
            "dzen.ru/", "yandex.ru/", "jut.su/", "animego."
        )
        if (knownPrefixes.any { lower.startsWith(it) }) return true

        return DOMAIN_URL_PATTERN.matcher(trimmed).matches()
    }

    fun isRutubeUrl(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("rutube.ru")
    }

    fun extractRutubeId(url: String): String? {
        val clean = url.trim()
        if (clean.contains("/live/video/")) {
            return clean.substringAfter("/live/video/").substringBefore("/").substringBefore("?")
        }
        if (clean.contains("/live/")) {
            return clean.substringAfter("/live/").substringBefore("/").substringBefore("?")
        }
        if (clean.contains("/video/")) {
            return clean.substringAfter("/video/").substringBefore("/").substringBefore("?")
        }
        if (clean.contains("/shorts/")) {
            return clean.substringAfter("/shorts/").substringBefore("/").substringBefore("?")
        }
        if (clean.contains("/play/embed/")) {
            return clean.substringAfter("/play/embed/").substringBefore("/").substringBefore("?")
        }
        return clean.split("/").lastOrNull { it.isNotEmpty() }?.substringBefore("?")
    }

    fun isDirectMediaUrl(url: String): Boolean {
        val clean = url.substringBefore("?").lowercase()
        return clean.endsWith(".m3u8") || clean.endsWith(".mp4") || clean.endsWith(".mkv") || clean.endsWith(".webm")
    }

    suspend fun parse(
        rawUrl: String,
        extraHeaders: Map<String, String> = emptyMap(),
        ageConfirmed: Boolean = false
    ): ParsedVideo? = withContext(Dispatchers.IO) {
        var url = rawUrl.trim()
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            url = "https://$url"
        }

        try {
            // 1. Direct stream link
            if (isDirectMediaUrl(url)) {
                val fileName = url.substringBefore("?").split("/").lastOrNull() ?: "Медиа поток"
                return@withContext ParsedVideo(
                    videoUrl = url,
                    streamUrl = url,
                    title = fileName,
                    authorName = "Прямой поток",
                    sourceName = "Direct"
                )
            }

            // 2. Rutube link
            if (isRutubeUrl(url)) {
                val rutubeId = extractRutubeId(url)
                if (!rutubeId.isNullOrEmpty()) {
                    try {
                        val resp = RetrofitClient.api.getVideoOptions(rutubeId)
                        val m3u8 = resp.videoBalancer?.m3u8
                            ?: resp.liveStreams?.hls?.firstOrNull { !it.url.isNullOrEmpty() }?.url
                        if (!m3u8.isNullOrEmpty()) {
                            return@withContext ParsedVideo(
                                videoUrl = url,
                                streamUrl = m3u8,
                                title = "Rutube Видео",
                                thumbnailUrl = resp.thumbnailUrl,
                                authorName = "Rutube",
                                durationSeconds = resp.duration?.toLong(),
                                sourceName = "Rutube"
                            )
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error fetching Rutube options for $rutubeId", e)
                    }
                }
            }

            // 3. VK video link
            if (VkVideoParser.isVkUrl(url)) {
                val vkResult = VkVideoParser.parse(url, ageConfirmed = ageConfirmed)
                if (vkResult != null) {
                    return@withContext vkResult
                }
            }

            // 4. Odnoklassniki (OK.ru) link
            if (OkVideoParser.isOkUrl(url)) {
                val okResult = OkVideoParser.parse(url)
                if (okResult != null) {
                    return@withContext okResult
                }
            }

            // 5. CdnVideoHub direct video API endpoint
            if (url.contains("plapi.cdnvideohub.com/api/v1/player/sv/video/")) {
                try {
                    val ua = extraHeaders["User-Agent"] ?: SearchHttpClient.DESKTOP_USER_AGENT
                    val candidateOrigins = listOfNotNull(
                        extraHeaders["Origin"]?.takeIf { it.isNotBlank() && !it.contains("player.cdnvideohub.com") },
                        "https://lordserials.fan",
                        "https://lordserials.online",
                        "https://lordserials.bz"
                    ).distinct()

                    for (origin in candidateOrigins) {
                        val req = okhttp3.Request.Builder()
                            .url(url)
                            .header("User-Agent", ua)
                            .header("Accept", "application/json")
                            .header("Origin", origin)
                            .header("Referer", "$origin/")
                            .build()
                        val resp = SearchHttpClient.parserClient.fetchTextCancellable(req)
                        if (!resp.isSuccessful || resp.body.isEmpty()) continue
                        val body = resp.body
                        val hls = CDN_HLS_REGEX.find(body)?.groupValues?.get(1)
                            ?: CDN_FHD_REGEX.find(body)?.groupValues?.get(1)
                            ?: CDN_HIGH_REGEX.find(body)?.groupValues?.get(1)
                            ?: CDN_MED_REGEX.find(body)?.groupValues?.get(1)
                        if (!hls.isNullOrBlank()) {
                            val cleanHls = hls.replace("\\/", "/").replace("\\u0026", "&")
                            return@withContext ParsedVideo(
                                videoUrl = url,
                                streamUrl = cleanHls,
                                title = "Серия",
                                authorName = "Lordfilm",
                                headers = UnifiedWebVideoParser.sanitizePlaybackHeaders(
                                    cleanHls,
                                    mapOf(
                                        "User-Agent" to ua,
                                        "Referer" to "$origin/",
                                        "Origin" to origin
                                    )
                                ),
                                sourceName = "Lordfilm"
                            )
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Error parsing direct CdnVideoHub video API: $url", e)
                }
            }

            // 5.5 Balancer parsed.json lazy episode/track resolution
            if (url.contains("parsed.json", ignoreCase = true)) {
                val resolvedM3u8 = UnifiedWebVideoParser.resolveBalancerParsedJson(
                    url,
                    extraHeaders["Referer"] ?: url
                )
                if (!resolvedM3u8.isNullOrBlank()) {
                    return@withContext ParsedVideo(
                        videoUrl = url,
                        streamUrl = resolvedM3u8,
                        title = "Серия",
                        authorName = "Lordfilm",
                        headers = extraHeaders.ifEmpty { UnifiedWebVideoParser.buildHeaders(url) },
                        sourceName = "Lordfilm"
                    )
                }
            }

            // 6. Web page (Lordfilm, pirate balancers, generic video sites, anime sites, etc.)
            val webResult = UnifiedWebVideoParser.parse(url)
            if (webResult != null) {
                return@withContext webResult
            }

            Log.w(TAG, "UniversalVideoParser: could not extract video from $url")
            null
        } catch (e: Exception) {
            Log.e(TAG, "UniversalVideoParser error parsing: $url", e)
            null
        }
    }
}
