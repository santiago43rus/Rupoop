package com.santiago43rus.rupoop.parser

import android.util.Log
import com.santiago43rus.rupoop.network.LordfilmSearchEngine
import com.santiago43rus.rupoop.network.PlatformSearchEngineResolver
import com.santiago43rus.rupoop.network.RetrofitClient
import com.santiago43rus.rupoop.network.SearchHttpClient
import com.santiago43rus.rupoop.util.Base64Compat
import com.santiago43rus.rupoop.util.HtmlTextUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern

object UnifiedWebVideoParser {

    private const val TAG = "UnifiedWebVideoParser"
    private const val USER_AGENT = SearchHttpClient.DESKTOP_USER_AGENT

    private val httpClient: OkHttpClient = SearchHttpClient.parserClient
    private val patternCache = ConcurrentHashMap<String, Pattern>()

    private fun cachedPattern(regex: String, flags: Int): Pattern {
        val key = "$flags:$regex"
        patternCache[key]?.let { return it }
        val compiled = Pattern.compile(regex, flags)
        return patternCache.putIfAbsent(key, compiled) ?: compiled
    }

    suspend fun parse(
        url: String,
        allowCrossMirrorFallback: Boolean = true
    ): ParsedVideo? = withContext(Dispatchers.IO) {
        try {
            val normalizedUrl = normalizeUrl(url)

            // Direct check for specific dedicated platforms
            if (UniversalVideoParser.isRutubeUrl(normalizedUrl)) {
                val rutubeId = UniversalVideoParser.extractRutubeId(normalizedUrl)
                if (!rutubeId.isNullOrEmpty()) {
                    try {
                        val resp = RetrofitClient.api.getVideoOptions(rutubeId)
                        val m3u8 = resp.videoBalancer?.m3u8
                        if (!m3u8.isNullOrEmpty()) {
                            return@withContext ParsedVideo(
                                videoUrl = normalizedUrl,
                                streamUrl = m3u8,
                                title = "Rutube Видео",
                                thumbnailUrl = resp.thumbnailUrl,
                                authorName = "Rutube",
                                durationSeconds = resp.duration?.toLong(),
                                sourceName = "Rutube"
                            )
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Rutube parse in UnifiedWeb failed", e)
                    }
                }
            }

            if (VkVideoParser.isVkUrl(normalizedUrl)) {
                val vkResult = VkVideoParser.parse(normalizedUrl)
                if (vkResult != null) return@withContext vkResult
            }

            if (OkVideoParser.isOkUrl(normalizedUrl)) {
                val okResult = OkVideoParser.parse(normalizedUrl)
                if (okResult != null) return@withContext okResult
            }

            val request = Request.Builder()
                .url(normalizedUrl)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "ru-RU,ru;q=0.9,en-US;q=0.8,en;q=0.7")
                .build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) {
                Log.w(TAG, "Web page request failed: HTTP ${response.code}")
                return@withContext null
            }

            val rawHtml = response.body.string()
            val html = JsPackerUnpacker.unpack(rawHtml)
            val hostName = getHost(normalizedUrl) ?: "Фильм / Видео"

            // 1. Extract metadata
            var title = extractMetaContent(html, "og:title")
                ?: extractTagContent(html, "h1")
                ?: extractTagContent(html, "title")
                ?: "Онлайн видео"
            title = cleanTitle(title)

            var thumbnail = extractMetaContent(html, "og:image")
                ?: extractMetaContent(html, "og:thumbnail")
                ?: extractRegex(html, """<img[^>]+(?:class|id)=["'][^"']*(?:poster|thumb|cover)[^"']*["'][^>]+src=["']([^"']+)["']""")
                ?: extractRegex(html, """poster=["']([^"']+)["']""")
            if (thumbnail != null) {
                thumbnail = resolveUrl(normalizedUrl, thumbnail)
            }

            // 2. Direct stream in current HTML
            val directStream = extractDirectStream(html, normalizedUrl)
            if (directStream != null) {
                val resolvedStream = resolveUrl(normalizedUrl, directStream)
                return@withContext ParsedVideo(
                    videoUrl = url,
                    streamUrl = resolvedStream,
                    title = title,
                    thumbnailUrl = thumbnail,
                    authorName = hostName,
                    headers = buildHeaders(normalizedUrl),
                    sourceName = hostName
                )
            }

            // 3. Special handling for Kodik / Aniboom embeds directly on page
            val aniboomStream = extractAniboomStream(html, normalizedUrl)
            if (aniboomStream != null) {
                return@withContext ParsedVideo(
                    videoUrl = url,
                    streamUrl = aniboomStream,
                    title = title,
                    thumbnailUrl = thumbnail,
                    authorName = hostName,
                    headers = buildHeaders(normalizedUrl),
                    sourceName = hostName
                )
            }

            // 4. Special handling for CdnVideoHub player (Lordfilm modern player component)
            val cdnVideoHubResult = parseCdnVideoHub(html, normalizedUrl, title, thumbnail, hostName)
            if (cdnVideoHubResult != null) {
                return@withContext cdnVideoHubResult.copy(videoUrl = url)
            }

            // 4.5. Lordfilm player-relay (data-player-anime-id / data-player-slot via mod=player)
            val foundPlayerVideos = mutableListOf<ParsedVideo>()
            val relayIframes = mutableListOf<String>()
            val relaySlots = extractPlayerRelayRequests(html)
            if (relaySlots.isNotEmpty()) {
                val origin = getOrigin(normalizedUrl)
                for (slot in relaySlots) {
                    val relayResp = fetchPlayerRelaySlot(origin, slot.animeId, slot.slot) ?: continue
                    when (relayResp.kind) {
                        "cvh" -> {
                            val tId = relayResp.titleId
                            if (!tId.isNullOrBlank()) {
                                val cvhRes = resolveCdnVideoHubParams(
                                    titleId = tId,
                                    pubId = relayResp.publisherId ?: "1580",
                                    aggr = relayResp.aggregator ?: "kp",
                                    pageUrl = normalizedUrl,
                                    fallbackTitle = title,
                                    fallbackThumbnail = thumbnail,
                                    sourceName = "CdnVideoHub"
                                )
                                if (cvhRes != null) {
                                    foundPlayerVideos.add(cvhRes.copy(videoUrl = url))
                                }
                            }
                        }
                        "iframe" -> {
                            val src = relayResp.src
                            if (!src.isNullOrBlank() && !isTrailerOrAdFrame(src)) {
                                relayIframes.add(resolveUrl(normalizedUrl, src))
                            }
                        }
                    }
                }
            }

            // 5. Find iframes and balancer links on page
            val iframes = prioritizePlayerUrls(relayIframes + extractPotentialPlayerUrls(html, normalizedUrl))

            for (iframeUrl in iframes) {
                // If iframe is Rutube
                if (iframeUrl.contains("rutube.ru")) {
                    val rutubeId = UniversalVideoParser.extractRutubeId(iframeUrl)
                    if (!rutubeId.isNullOrEmpty()) {
                        try {
                            val rutubeResp = RetrofitClient.api.getVideoOptions(rutubeId)
                            val m3u8 = rutubeResp.videoBalancer?.m3u8
                                ?: rutubeResp.liveStreams?.hls?.firstOrNull { !it.url.isNullOrEmpty() }?.url
                            if (!m3u8.isNullOrEmpty()) {
                                foundPlayerVideos.add(
                                    ParsedVideo(
                                        videoUrl = url,
                                        streamUrl = m3u8,
                                        title = title,
                                        thumbnailUrl = thumbnail ?: rutubeResp.thumbnailUrl,
                                        authorName = "Rutube",
                                        sourceName = "Rutube"
                                    )
                                )
                                continue
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Rutube embed parse error: $iframeUrl", e)
                        }
                    }
                }

                // If iframe is VK
                if (VkVideoParser.isVkUrl(iframeUrl)) {
                    val vkResult = VkVideoParser.parse(iframeUrl)
                    if (vkResult != null) {
                        foundPlayerVideos.add(
                            vkResult.copy(
                                videoUrl = url,
                                title = if (title.isNotBlank() && title != "Онлайн видео") title else vkResult.title,
                                thumbnailUrl = thumbnail ?: vkResult.thumbnailUrl
                            )
                        )
                        continue
                    }
                }

                // If iframe is OK.ru / Odnoklassniki
                if (OkVideoParser.isOkUrl(iframeUrl)) {
                    val okResult = OkVideoParser.parse(iframeUrl)
                    if (okResult != null) {
                        foundPlayerVideos.add(
                            okResult.copy(
                                videoUrl = url,
                                title = if (title.isNotBlank() && title != "Онлайн видео") title else okResult.title,
                                thumbnailUrl = thumbnail ?: okResult.thumbnailUrl
                            )
                        )
                        continue
                    }
                }

                // Generic web player iframe (Collaps, Lumex, VideoCDN, Kodik, Alloha, Voidboost, Aniboom, Ashdi, Bazon, Vibix, etc.)
                val balancerName = detectBalancerName(iframeUrl, hostName)
                var playerVideo = parsePlayerIframe(iframeUrl, normalizedUrl, title, thumbnail, balancerName)
                if (playerVideo != null) {
                    if (playerVideo.episodes.isEmpty()) {
                        val pageEpisodes = extractEpisodesFromHtml(html, normalizedUrl)
                        if (pageEpisodes.isNotEmpty()) {
                            playerVideo = playerVideo.copy(episodes = pageEpisodes)
                        }
                    }
                    foundPlayerVideos.add(playerVideo.copy(videoUrl = url))
                }
            }

            if (foundPlayerVideos.isNotEmpty()) {
                val cleanVideos = foundPlayerVideos.filterNot { isCollapsAdProne(it) }
                val candidateVideos = if (cleanVideos.isNotEmpty()) cleanVideos else foundPlayerVideos
                val primary = candidateVideos.first()

                // Collaps (*.interkh.com) performs server-side ad substitution (e.g. Lift promo clip)
                // into HLS segments. If this Lordfilm page only exposes Collaps, try another healthy
                // mirror (CdnVideoHub / ShizaHD / Balancer-API) for the same title before falling back.
                if (allowCrossMirrorFallback && isCollapsAdProne(primary) && PlatformSearchEngineResolver.isLordfilmUrl(normalizedUrl)) {
                    val altUrls = runCatching {
                        LordfilmSearchEngine.findCleanAlternativeUrls(title, normalizedUrl)
                    }.getOrDefault(emptyList())
                    for (altUrl in altUrls) {
                        val altParsed = parse(altUrl, allowCrossMirrorFallback = false)
                        if (altParsed != null && altParsed.streamUrl.isNotBlank() && !isCollapsAdProne(altParsed)) {
                            Log.i(TAG, "Switched ad-prone Collaps stream on $normalizedUrl to clean ${altParsed.sourceName} from $altUrl")
                            return@withContext altParsed.copy(
                                videoUrl = url,
                                title = if (title.isNotBlank() && title != "Онлайн видео") title else altParsed.title,
                                thumbnailUrl = thumbnail ?: altParsed.thumbnailUrl
                            )
                        }
                    }
                }

                val multiPlayerTracks = mutableListOf<AudioTrackSource>()

                candidateVideos.forEachIndexed { pIdx, pv ->
                    val pName = pv.sourceName.ifBlank { "Плеер ${pIdx + 1}" }
                    if (pv.audioTracks.isNotEmpty()) {
                        pv.audioTracks.forEach { tr ->
                            multiPlayerTracks.add(
                                tr.copy(
                                    id = "${tr.id}_p$pIdx",
                                    playerName = pName
                                )
                            )
                        }
                    } else if (pv.streamUrl.isNotBlank()) {
                        multiPlayerTracks.add(
                            AudioTrackSource(
                                id = "player_track_$pIdx",
                                name = "Основная ($pName)",
                                streamUrl = pv.streamUrl,
                                playerName = pName
                            )
                        )
                    }
                }

                return@withContext primary.copy(
                    audioTracks = (primary.audioTracks + multiPlayerTracks).distinctBy { it.id }
                )
            }

            Log.w(TAG, "No video stream found for web URL: $url")
            null
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing web video URL: $url", e)
            null
        }
    }

    private suspend fun parsePlayerIframe(
        iframeUrl: String,
        referrerUrl: String,
        fallbackTitle: String,
        fallbackThumbnail: String?,
        sourceName: String,
        depth: Int = 0
    ): ParsedVideo? = withContext(Dispatchers.IO) {
        if (depth > 3) return@withContext null
        if (isTrailerOrAdFrame(iframeUrl)) return@withContext null

        try {
            // Kodik specific handling
            if (isKodikDomain(iframeUrl)) {
                val kodikResult = parseKodikIframe(iframeUrl, referrerUrl, fallbackTitle, fallbackThumbnail, sourceName)
                if (kodikResult != null) return@withContext kodikResult
            }

            // Aniboom specific handling
            if (iframeUrl.contains("aniboom.one")) {
                val aniboomResult = parseAniboomIframe(iframeUrl, referrerUrl, fallbackTitle, fallbackThumbnail, sourceName)
                if (aniboomResult != null) return@withContext aniboomResult
            }

            val request = Request.Builder()
                .url(iframeUrl)
                .header("User-Agent", USER_AGENT)
                .header("Referer", referrerUrl)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) return@withContext null
            val rawHtml = response.body.string()
            val html = JsPackerUnpacker.unpack(rawHtml)

            // 0. ShizaHD player (window.SHZ = { file: "/api/m/.../list.txt?key=..." })
            if (html.contains("window.SHZ") || iframeUrl.contains("shizahd.pro", ignoreCase = true)) {
                val shzResult = parseShizaHdPlayer(html, iframeUrl, referrerUrl, fallbackTitle, fallbackThumbnail, sourceName)
                if (shzResult != null) return@withContext shzResult
            }

            // 0.5. Balancer-API player (window.ENV_BASE_URL + window.REQUEST_HEADERS)
            if (html.contains("ENV_BASE_URL") && html.contains("DLE-API-TOKEN")) {
                val balancerResult = parseBalancerApiPlayer(html, iframeUrl, referrerUrl, fallbackTitle, fallbackThumbnail, sourceName)
                if (balancerResult != null) return@withContext balancerResult
            }

            // 1. Direct stream in player HTML (with Collaps lok suffix & seasons support)
            val lokToken = extractCollapsLokToken(html)
            val episodes = extractEpisodesFromHtml(html, iframeUrl)
            val rawStreamUrl = extractStreamFromPlayerHtml(html, iframeUrl)
                ?: episodes.firstOrNull()?.streamUrl
            if (rawStreamUrl != null) {
                val resolvedStream = appendCollapsLokToken(resolveUrl(iframeUrl, rawStreamUrl), lokToken)
                return@withContext ParsedVideo(
                    videoUrl = referrerUrl,
                    streamUrl = resolvedStream,
                    title = fallbackTitle,
                    thumbnailUrl = fallbackThumbnail,
                    authorName = sourceName,
                    headers = buildStreamHeaders(resolvedStream, iframeUrl),
                    sourceName = sourceName,
                    episodes = episodes
                )
            }

            // 2. Nested iframe in player (e.g. wrapper player -> balancer)
            val nestedIframes = extractPotentialPlayerUrls(html, iframeUrl)
            for (nested in nestedIframes) {
                if (nested != iframeUrl) {
                    val nestedResult = parsePlayerIframe(nested, iframeUrl, fallbackTitle, fallbackThumbnail, sourceName, depth + 1)
                    if (nestedResult != null) return@withContext nestedResult
                }
            }

            null
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing player iframe: $iframeUrl", e)
            null
        }
    }

    internal fun extractEpisodesFromHtml(html: String, baseUrl: String): List<Episode> {
        val lokToken = extractCollapsLokToken(html)
        val collapsEpisodes = extractCollapsEpisodesFromHtml(html, baseUrl, lokToken)
        if (collapsEpisodes.isNotEmpty()) {
            return collapsEpisodes
        }

        val list = mutableListOf<Episode>()
        val seen = mutableSetOf<String>()

        // 1. JSON folder / playlist / episodes pattern: { ... "title": "1 серия", ... "file": "...m3u8" ... }
        val p1 = Pattern.compile(
            """\{[^}]*?["']title["']\s*:\s*["']([^"']+)["'][^}]*?["'](?:file|hls|url|stream|src)["']\s*:\s*["']([^"']+\.m3u8[^"']*)["'][^}]*\}""",
            Pattern.CASE_INSENSITIVE
        )
        val m1 = p1.matcher(html)
        while (m1.find()) {
            val title = m1.group(1)?.trim() ?: continue
            val rawFile = m1.group(2)?.trim() ?: continue
            val streamUrl = resolveUrl(baseUrl, rawFile.replace("\\/", "/").replace("\\u0026", "&"))
            if (seen.add(streamUrl)) {
                val epNum = Regex("""\d+""").find(title)?.value?.toIntOrNull() ?: (list.size + 1)
                val seasonNum = if (title.contains("сезон", ignoreCase = true)) {
                    Regex("""(\d+)\s*сезон""").find(title.lowercase())?.groupValues?.get(1)?.toIntOrNull() ?: 1
                } else 1
                list.add(Episode(title = title, seasonNumber = seasonNum, episodeNumber = epNum, streamUrl = streamUrl))
            }
        }

        // 2. Reverse JSON pattern: { ... "file": "...m3u8", ... "title": "1 серия" ... }
        val p2 = Pattern.compile(
            """\{[^}]*?["'](?:file|hls|url|stream|src)["']\s*:\s*["']([^"']+\.m3u8[^"']*)["'][^}]*?["']title["']\s*:\s*["']([^"']+)["'][^}]*\}""",
            Pattern.CASE_INSENSITIVE
        )
        val m2 = p2.matcher(html)
        while (m2.find()) {
            val rawFile = m2.group(1)?.trim() ?: continue
            val title = m2.group(2)?.trim() ?: continue
            val streamUrl = resolveUrl(baseUrl, rawFile.replace("\\/", "/").replace("\\u0026", "&"))
            if (seen.add(streamUrl)) {
                val epNum = Regex("""\d+""").find(title)?.value?.toIntOrNull() ?: (list.size + 1)
                val seasonNum = if (title.contains("сезон", ignoreCase = true)) {
                    Regex("""(\d+)\s*сезон""").find(title.lowercase())?.groupValues?.get(1)?.toIntOrNull() ?: 1
                } else 1
                list.add(Episode(title = title, seasonNumber = seasonNum, episodeNumber = epNum, streamUrl = streamUrl))
            }
        }

        // 3. Kodik or Collaps format: "1": "https://...m3u8", "2": "https://...m3u8"
        if (list.isEmpty()) {
            val p3 = Pattern.compile(
                """["'](\d+)["']\s*:\s*["'](https?:\/\/[^"'\s<>\\]+?\.m3u8[^"'\s<>\\]*)["']""",
                Pattern.CASE_INSENSITIVE
            )
            val m3 = p3.matcher(html)
            while (m3.find()) {
                val epStr = m3.group(1) ?: continue
                val rawFile = m3.group(2) ?: continue
                val streamUrl = resolveUrl(baseUrl, rawFile.replace("\\/", "/").replace("\\u0026", "&"))
                if (seen.add(streamUrl)) {
                    val epNum = epStr.toIntOrNull() ?: (list.size + 1)
                    list.add(Episode(title = "$epNum серия", seasonNumber = 1, episodeNumber = epNum, streamUrl = streamUrl))
                }
            }
        }

        // 4. HTML links / buttons on Lordfilm and DLE serial pages (e.g., <a href="...-1-seriya.html">1 серия</a>)
        if (list.isEmpty()) {
            val p4 = Pattern.compile(
                """<a[^>]+href=["']([^"']+)["'][^>]*>(?:(\d+)\s*сезон[,\s]*)?(\d+)\s*серия<\/a>""",
                Pattern.CASE_INSENSITIVE
            )
            val m4 = p4.matcher(html)
            while (m4.find()) {
                val rawHref = m4.group(1) ?: continue
                val seasonNum = m4.group(2)?.toIntOrNull() ?: 1
                val epNum = m4.group(3)?.toIntOrNull() ?: (list.size + 1)
                val resolvedEpUrl = resolveUrl(baseUrl, rawHref)
                if (seen.add(resolvedEpUrl)) {
                    list.add(Episode(title = "$epNum серия", seasonNumber = seasonNum, episodeNumber = epNum, streamUrl = resolvedEpUrl))
                }
            }
        }

        // 5. Secondary HTML links pattern: href="...-season-(\d+)-episode-(\d+)..."
        if (list.isEmpty()) {
            val p5 = Pattern.compile(
                """<a[^>]+href=["']([^"']*(?:seriya|episode|serii)[^"']*)["'][^>]*>([^<]+)<\/a>""",
                Pattern.CASE_INSENSITIVE
            )
            val m5 = p5.matcher(html)
            while (m5.find()) {
                val rawHref = m5.group(1) ?: continue
                val linkText = m5.group(2)?.trim() ?: ""
                val epNum = Regex("""\d+""").find(linkText)?.value?.toIntOrNull() ?: continue
                val seasonNum = if (linkText.contains("сезон", ignoreCase = true)) {
                    Regex("""(\d+)\s*сезон""").find(linkText.lowercase())?.groupValues?.get(1)?.toIntOrNull() ?: 1
                } else 1
                val resolvedEpUrl = resolveUrl(baseUrl, rawHref)
                if (seen.add(resolvedEpUrl)) {
                    list.add(Episode(title = linkText.ifEmpty { "$epNum серия" }, seasonNumber = seasonNum, episodeNumber = epNum, streamUrl = resolvedEpUrl))
                }
            }
        }

        return list.sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber }))
    }

    private fun extractStreamFromPlayerHtml(html: String, baseUrl: String): String? {
        // Priority 1: .m3u8 links in JS variables (file, video, hls, src, playlist, url, stream, source)
        val m3u8Regexes = listOf(
            """(?:["']file["']|file)\s*:\s*["']([^"']+\.m3u8[^"']*)["']""",
            """(?:["']video["']|video)\s*:\s*["']([^"']+\.m3u8[^"']*)["']""",
            """(?:["']hls["']|hls)\s*:\s*["']([^"']+\.m3u8[^"']*)["']""",
            """(?:["']src["']|src)\s*:\s*["']([^"']+\.m3u8[^"']*)["']""",
            """(?:["']source["']|source)\s*:\s*["']([^"']+\.m3u8[^"']*)["']""",
            """(?:["']url["']|url)\s*:\s*["']([^"']+\.m3u8[^"']*)["']""",
            """(?:["']stream["']|stream)\s*:\s*["']([^"']+\.m3u8[^"']*)["']""",
            """(?:["']playlist["']|playlist)\s*:\s*["']([^"']+\.m3u8[^"']*)["']""",
            """(https?:\/\/[^"'\s<>\\]+?\.m3u8(?:\?[^"'\s<>\\]*)?)""",
            """(https?:\\\/\\\/[^"'\s<>\\]+?\.m3u8(?:\?[^"'\s<>\\]*)?)"""
        )

        for (regex in m3u8Regexes) {
            val match = extractRegex(html, regex)
            if (!match.isNullOrBlank()) {
                val clean = match.replace("\\/", "/").replace("\\u0026", "&")
                return resolveUrl(baseUrl, clean)
            }
        }

        // Priority 2: Base64 / Encoded strings (Common in pirate balancers like Collaps / Alloha / ShizaHD / Voidboost)
        val encodedPatterns = listOf(
            Pattern.compile("""(?:["']file["']|file)\s*:\s*["'](#2[a-zA-Z0-9+/=_/-]+|[a-zA-Z0-9+/=]{40,})["']"""),
            Pattern.compile("""(?:["']file["']|file)\s*:\s*["'](#3[a-zA-Z0-9+/=_/-]+|#0[a-zA-Z0-9+/=_/-]+)["']"""),
            Pattern.compile("""window\.atob\(["']([a-zA-Z0-9+/=]+)["']\)""")
        )

        for (encodedPattern in encodedPatterns) {
            val encodedMatcher = encodedPattern.matcher(html)
            if (encodedMatcher.find()) {
                val rawEncoded = encodedMatcher.group(1) ?: ""
                val decodedStream = decodePlayerJsEncodedFile(rawEncoded, baseUrl)
                if (decodedStream != null) {
                    return decodedStream
                }
            }
        }

        // Priority 3: MP4 quality patterns like [2160p]..., [1440p]..., [1080p]https://... or [720p]https://... or direct MP4
        val mp4QualityRegex = """\[(?:2160p|1440p|1080p|720p|480p|360p)\](https?:\/\/[^,\s"']+)"""
        val mp4QualityMatch = extractRegex(html, mp4QualityRegex)
        if (!mp4QualityMatch.isNullOrBlank()) {
            return resolveUrl(baseUrl, mp4QualityMatch)
        }

        // Priority 4: Bracketed quality template like [480p,720p,1080p]https://domain.com/path/,480,720,1080,.mp4.m3u8
        val bracketTemplatePattern = Pattern.compile("""\[([0-9p,\s]+)](https?:\/\/[^"'\s]+)""")
        val bracketMatcher = bracketTemplatePattern.matcher(html)
        if (bracketMatcher.find()) {
            val qualities = bracketMatcher.group(1)?.split(",")?.map { it.trim() } ?: emptyList()
            val rawTemplate = bracketMatcher.group(2) ?: ""
            val bestQuality = listOf("2160p", "2160", "4k", "1440p", "1440", "1080p", "1080", "720p", "720", "480p", "480", "360p", "360")
                .firstOrNull { q -> qualities.any { it.equals(q, ignoreCase = true) } }
            if (bestQuality != null && rawTemplate.contains(",${bestQuality.removeSuffix("p")},")) {
                val clean = rawTemplate.replace(Regex(""",[0-9,\s]+,"""), bestQuality.removeSuffix("p"))
                return resolveUrl(baseUrl, clean)
            }
        }

        // Priority 5: Direct MP4 URLs
        val directMp4 = extractRegex(html, """(https?:\/\/[^"'\s<>\\]+?\.mp4(?:\?[^"'\s<>\\]*)?)""")
        if (directMp4 != null) {
            return resolveUrl(baseUrl, directMp4)
        }

        return null
    }

    private fun extractDirectStream(html: String, baseUrl: String): String? {
        val unpacked = JsPackerUnpacker.unpack(html)

        // 1. Direct <video> or <source> tags with highest resolution
        val sourcePattern = Pattern.compile(
            """<source[^>]+src=["']([^"']+)["'][^>]*(?:res=["'](\d+)["']|label=["'](\d+p?)["'])?""",
            Pattern.CASE_INSENSITIVE
        )
        val sourceMatcher = sourcePattern.matcher(unpacked)
        var bestSourceUrl: String? = null
        var bestSourceRes = -1

        while (sourceMatcher.find()) {
            val src = sourceMatcher.group(1) ?: continue
            if (!src.contains(".mp4") && !src.contains(".m3u8")) continue

            val resStr = sourceMatcher.group(2) ?: sourceMatcher.group(3)?.removeSuffix("p")
            val res = resStr?.toIntOrNull() ?: if (src.contains("1080")) 1080 else if (src.contains("720")) 720 else 480

            if (res > bestSourceRes) {
                bestSourceRes = res
                bestSourceUrl = src
            }
        }
        if (bestSourceUrl != null) {
            return resolveUrl(baseUrl, bestSourceUrl)
        }

        val directVideoTag = extractRegex(unpacked, """<video[^>]+src=["']([^"']+)["']""")
        if (directVideoTag != null && (directVideoTag.contains(".m3u8") || directVideoTag.contains(".mp4"))) {
            return resolveUrl(baseUrl, directVideoTag)
        }

        val m3u8InScript = extractRegex(unpacked, """["'](https?:\/\/[^"'\s<>\\]+?\.m3u8(?:\?[^"'\s<>\\]*)?)["']""")
        if (m3u8InScript != null) {
            return resolveUrl(baseUrl, m3u8InScript)
        }

        return null
    }

    private fun extractAniboomStream(html: String, baseUrl: String): String? {
        val dataParamsPattern = Pattern.compile("""data-parameters=["'](.*?)["']""", Pattern.DOTALL)
        val matcher = dataParamsPattern.matcher(html)
        if (matcher.find()) {
            val raw = unescapeHtml(matcher.group(1)) ?: ""
            val hlsSrc = extractRegex(raw, """(?:hls|src|file)["']?\s*:\s*["']?(\{.*?\})""")
                ?: extractRegex(raw, """["'](https?:\\\/\\\/[^"'\s<>]+\.m3u8[^"'\s<>]*)["']""")
                ?: extractRegex(raw, """["'](https?:\/\/[^"'\s<>]+\.m3u8[^"'\s<>]*)""")
            if (hlsSrc != null) {
                val clean = hlsSrc.replace("\\/", "/").replace("\\\"", "\"")
                val streamUrl = extractRegex(clean, """(https?:\/\/[^"'\s<>]+\.m3u8[^"'\s<>]*)""") ?: clean
                return resolveUrl(baseUrl, streamUrl)
            }
        }
        return null
    }

    private fun parseAniboomIframe(
        iframeUrl: String,
        referrerUrl: String,
        fallbackTitle: String,
        fallbackThumbnail: String?,
        sourceName: String
    ): ParsedVideo? {
        return try {
            val request = Request.Builder()
                .url(iframeUrl)
                .header("User-Agent", USER_AGENT)
                .header("Referer", referrerUrl)
                .build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) return null
            val html = response.body.string()

            val stream = extractAniboomStream(html, iframeUrl)
                ?: extractStreamFromPlayerHtml(html, iframeUrl)
            if (stream != null) {
                ParsedVideo(
                    videoUrl = referrerUrl,
                    streamUrl = stream,
                    title = fallbackTitle,
                    thumbnailUrl = fallbackThumbnail,
                    authorName = sourceName,
                    headers = buildHeaders(iframeUrl),
                    sourceName = sourceName
                )
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private fun isKodikDomain(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("kodik.") || lower.contains("aniqit.") ||
                lower.contains("anivod.") || lower.contains("playkodik.")
    }

    private fun parseKodikIframe(
        iframeUrl: String,
        referrerUrl: String,
        fallbackTitle: String,
        fallbackThumbnail: String?,
        sourceName: String
    ): ParsedVideo? {
        return try {
            val request = Request.Builder()
                .url(iframeUrl)
                .header("User-Agent", USER_AGENT)
                .header("Referer", referrerUrl)
                .build()

            val response = httpClient.newCall(request).execute()
            if (!response.isSuccessful) return null
            val html = response.body.string()
            val unpacked = JsPackerUnpacker.unpack(html)

            // Try direct extraction from Kodik HTML
            var streamUrl = extractStreamFromPlayerHtml(unpacked, iframeUrl)

            // Kodik /gvi API request if available
            if (streamUrl == null) {
                val domain = URI(iframeUrl).host ?: "kodik.info"
                val urlParamsMatch = extractRegex(unpacked, """urlParams\s*=\s*['"](\{.*?\})['"]""")
                    ?: extractRegex(unpacked, """videoInfo\s*=\s*(\{.*?\})""")
                if (urlParamsMatch != null) {
                    val paramsJson = JSONObject(urlParamsMatch.replace("\\\"", "\""))
                    val formBuilder = FormBody.Builder()
                        .add("bad_user", "true")
                        .add("info", "{}")

                    val keys = paramsJson.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        formBuilder.add(key, paramsJson.optString(key))
                    }

                    val gviReq = Request.Builder()
                        .url("https://$domain/gvi")
                        .header("User-Agent", USER_AGENT)
                        .header("Referer", iframeUrl)
                        .header("X-Requested-With", "XMLHttpRequest")
                        .post(formBuilder.build())
                        .build()

                    val gviResp = httpClient.newCall(gviReq).execute()
                    if (gviResp.isSuccessful) {
                        val gviBody = gviResp.body.string()
                        val gviJson = JSONObject(gviBody)
                        val links = gviJson.optJSONObject("links")
                        if (links != null) {
                            val qualityPriority = listOf("2160", "1440", "1080", "720", "480", "360", "240")
                            for (q in qualityPriority) {
                                val arr = links.optJSONArray(q)
                                if (arr != null && arr.length() > 0) {
                                    val linkObj = arr.optJSONObject(0)
                                    val src = linkObj?.optString("src")
                                    if (!src.isNullOrBlank()) {
                                        streamUrl = resolveUrl(iframeUrl, src)
                                        break
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (streamUrl != null) {
                ParsedVideo(
                    videoUrl = referrerUrl,
                    streamUrl = streamUrl,
                    title = fallbackTitle,
                    thumbnailUrl = fallbackThumbnail,
                    authorName = if (sourceName.isNotBlank() && sourceName != "Фильм / Видео") sourceName else "Kodik",
                    headers = buildHeaders(iframeUrl),
                    sourceName = if (sourceName.isNotBlank() && sourceName != "Фильм / Видео") sourceName else "Kodik"
                )
            } else null
        } catch (_: Exception) {
            null
        }
    }

    private fun extractPotentialPlayerUrls(html: String, baseUrl: String): List<String> {
        val results = mutableListOf<String>()

        // 1. Iframes (src, data-src, data-player, data-frame, data-url, data-iframe)
        val iframePattern = Pattern.compile(
            """<iframe[^>]+(?:src|data-src|data-player|data-frame|data-url|data-iframe)=["']([^"']+)["']""",
            Pattern.CASE_INSENSITIVE
        )
        val iframeMatcher = iframePattern.matcher(html)
        while (iframeMatcher.find()) {
            val rawSrc = iframeMatcher.group(1) ?: continue
            if (isTrailerOrAdFrame(rawSrc)) continue
            val resolved = resolveUrl(baseUrl, rawSrc)
            if (resolved.startsWith("http://") || resolved.startsWith("https://")) {
                results.add(resolved)
            }
        }

        // 2. Player container elements with data-src, data-player, data-url, data-iframe, data-video, data-embed
        val playerContainerPattern = Pattern.compile(
            """<(?:div|section|span|a|button|li)[^>]+(?:data-src|data-player|data-url|data-balancer|data-iframe|data-video|data-embed|data-link)=["']([^"']+)["']""",
            Pattern.CASE_INSENSITIVE
        )
        val containerMatcher = playerContainerPattern.matcher(html)
        while (containerMatcher.find()) {
            val rawSrc = containerMatcher.group(1) ?: continue
            if (isTrailerOrAdFrame(rawSrc)) continue
            val resolved = resolveUrl(baseUrl, rawSrc)
            if (resolved.startsWith("http://") || resolved.startsWith("https://")) {
                results.add(resolved)
            }
        }

        // 3. Balancer embeds in script variables (supports https:// and protocol-relative // URLs)
        val jsEmbedPattern = Pattern.compile(
            """(?:src|url|link|player|balancer|iframe|embed|file|["']\d+["'])\s*[:=]\s*["']((?:https?:)?\\?/\\?/[^"'\s]+(?:embed|player|video|movie|ladoni|collaps|lumex|alloha|kodik|voidboost|bazon|vibix|ashdi|aniboom|lordfilm|lordserial|kinogo|rezka|seasonvar|filmix|zetflix|shizahd|shortener|balancer|mediafilm|ortified|initem|variyt|namy|datavex|nextembed)[^"'\s]*)["']""",
            Pattern.CASE_INSENSITIVE
        )
        val jsEmbedMatcher = jsEmbedPattern.matcher(html)
        while (jsEmbedMatcher.find()) {
            val rawSrc = jsEmbedMatcher.group(1)?.replace("\\/", "/") ?: continue
            if (isTrailerOrAdFrame(rawSrc)) continue
            val resolved = resolveUrl(baseUrl, rawSrc)
            if (resolved.startsWith("http://") || resolved.startsWith("https://")) {
                results.add(resolved)
            }
        }

        return prioritizePlayerUrls(results)
    }

    internal fun isCollapsAdProne(video: ParsedVideo): Boolean {
        return video.sourceName.equals("Collaps", ignoreCase = true) ||
            video.streamUrl.contains("interkh.com", ignoreCase = true)
    }

    internal fun prioritizePlayerUrls(urls: List<String>): List<String> {
        return urls.distinct().sortedByDescending { url ->
            val lower = url.lowercase()
            when {
                lower.contains("bd.shizahd") -> 7
                lower.contains("shortener") || lower.contains("balancer-api") -> 6
                lower.contains("kodik") || lower.contains("aniqit") || lower.contains("aniboom") -> 5
                lower.contains("ladoni") || lower.contains("lumex") || lower.contains("voidboost") ||
                        lower.contains("ashdi") || lower.contains("bazon") || lower.contains("vibix") ||
                        lower.contains("ok.ru") || lower.contains("vk.com") || lower.contains("vkvideo.ru") -> 4
                lower.contains("shizahd") -> 4
                lower.contains("embed") || lower.contains("player") || lower.contains("video") -> {
                    // Collaps mirrors often serve ad-replaced HLS segments on *.interkh.com
                    if (lower.contains("nextembed") || lower.contains("datavex") || lower.contains("collaps") ||
                        lower.contains("apicollaps") || lower.contains("svetacdn") ||
                        lower.contains("ortified") || lower.contains("initem") ||
                        lower.contains("variyt") || lower.contains("namy")) {
                        1
                    } else {
                        3
                    }
                }
                lower.contains("nextembed") || lower.contains("datavex") || lower.contains("collaps") ||
                        lower.contains("apicollaps") || lower.contains("svetacdn") ||
                        lower.contains("ortified") || lower.contains("initem") ||
                        lower.contains("variyt") || lower.contains("namy") -> 1
                lower.contains("alocdn") || lower.contains("alloha") || lower.contains("algonoew") ||
                        lower.contains("stravers") -> 2
                else -> 1
            }
        }
    }

    internal fun detectBalancerName(url: String, fallback: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains("bd.shizahd") -> "ShizaHD"
            lower.contains("shortener") || lower.contains("balancer-api") -> "Balancer"
            lower.contains("alocdn") || lower.contains("algonoew") || lower.contains("alloha") || lower.contains("stravers") -> "Alloha"
            lower.contains("nextembed") || lower.contains("datavex") || lower.contains("collaps") ||
                    lower.contains("apicollaps") || lower.contains("ortified") || lower.contains("initem") ||
                    lower.contains("variyt") || lower.contains("namy") -> "Collaps"
            lower.contains("shizahd") || lower.contains("lumex") -> "Lumex"
            lower.contains("kodik") || lower.contains("aniqit") -> "Kodik"
            lower.contains("aniboom") -> "Aniboom"
            lower.contains("cdnvideohub") -> "CdnVideoHub"
            else -> fallback
        }
    }

    internal fun isTrailerOrAdFrame(src: String): Boolean {
        val lower = src.lowercase()
        return lower.contains("youtube.com") || lower.contains("youtu.be") || lower.contains("youtube.html") ||
                lower.contains("/t?token_movie=") || lower.contains("trailer") ||
                lower.contains("vimeo.com") ||
                lower.contains("google") || lower.contains("yandex") || lower.contains("banner") ||
                lower.contains("counter") || lower.contains("adriver") || lower.contains("tbn") ||
                lower.contains("top100") || lower.contains("analytics") || lower.contains("partner") ||
                lower.contains("reklama") || lower.contains("adv")
    }

    private fun resolveUrl(baseUrl: String, relativeUrl: String): String {
        val cleanRel = cleanStreamUrl(relativeUrl)
        if (cleanRel.startsWith("//")) {
            return "https:$cleanRel"
        }
        if (cleanRel.startsWith("http://") || cleanRel.startsWith("https://")) {
            return cleanRel
        }
        return try {
            val base = URI(baseUrl)
            base.resolve(cleanRel).toString()
        } catch (_: Exception) {
            cleanRel
        }
    }

    private fun cleanStreamUrl(url: String): String {
        return url
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("&amp;", "&")
            .replace("&#38;", "&")
            .replace("&quot;", "")
            .replace("\"", "")
            .replace("'", "")
            .trim()
    }

    private fun normalizeUrl(url: String): String {
        var cleanUrl = url.trim()
        if (!cleanUrl.startsWith("http://") && !cleanUrl.startsWith("https://")) {
            cleanUrl = "https://$cleanUrl"
        }
        return cleanUrl
    }

    private fun getHost(url: String): String? {
        return try {
            val host = URI(url).host ?: return null
            host.removePrefix("www.")
        } catch (_: Exception) {
            null
        }
    }

    fun buildHeaders(targetUrl: String): Map<String, String> {
        val host = getHost(targetUrl) ?: ""
        return mapOf(
            "User-Agent" to USER_AGENT,
            "Referer" to targetUrl,
            "Origin" to if (host.isNotEmpty()) "https://$host" else targetUrl
        )
    }

    /**
     * OK.ru / VK Video CDN edges (`okcdn.ru`, `vkuser.net`, `vkuservideo.net`) reject segment requests
     * with HTTP 400 when a third-party `Origin`/`Referer` (such as a Lordfilm mirror or ShizaHD) is sent.
     */
    internal fun requiresCleanCdnHeaders(streamUrl: String): Boolean {
        val lower = streamUrl.lowercase()
        return lower.contains("okcdn.ru") ||
            lower.contains("vkuser.net") ||
            lower.contains("vkuservideo.net") ||
            lower.contains("vkuseraudio.net") ||
            lower.contains("bd.shizahd.pro/api/play/")
    }

    fun buildStreamHeaders(streamUrl: String, pageUrl: String): Map<String, String> {
        return if (requiresCleanCdnHeaders(streamUrl)) {
            mapOf("User-Agent" to USER_AGENT)
        } else {
            buildHeaders(pageUrl)
        }
    }

    fun sanitizePlaybackHeaders(streamUrl: String, existingHeaders: Map<String, String>): Map<String, String> {
        val ua = existingHeaders["User-Agent"] ?: USER_AGENT
        return if (requiresCleanCdnHeaders(streamUrl)) {
            mapOf("User-Agent" to ua)
        } else {
            existingHeaders
        }
    }

    private fun extractMetaContent(html: String, property: String): String? {
        val pattern = cachedPattern(
            """<meta\s+[^>]*property=["']${Pattern.quote(property)}["'][^>]*content=["']([^"']*)["']""",
            Pattern.CASE_INSENSITIVE
        )
        val matcher = pattern.matcher(html)
        if (matcher.find()) return unescapeHtml(matcher.group(1))

        val namePattern = cachedPattern(
            """<meta\s+[^>]*name=["']${Pattern.quote(property)}["'][^>]*content=["']([^"']*)["']""",
            Pattern.CASE_INSENSITIVE
        )
        val nameMatcher = namePattern.matcher(html)
        if (nameMatcher.find()) return unescapeHtml(nameMatcher.group(1))

        return null
    }

    private fun extractTagContent(html: String, tag: String): String? {
        val pattern = cachedPattern("""<$tag[^>]*>(.*?)</$tag>""", Pattern.CASE_INSENSITIVE or Pattern.DOTALL)
        val matcher = pattern.matcher(html)
        return if (matcher.find()) unescapeHtml(matcher.group(1)?.trim()) else null
    }

    private fun extractRegex(html: String, regex: String): String? {
        val pattern = cachedPattern(regex, Pattern.CASE_INSENSITIVE or Pattern.DOTALL)
        val matcher = pattern.matcher(html)
        return if (matcher.find()) matcher.group(1) else null
    }

    private fun getOrigin(pageUrl: String): String {
        return try {
            val uri = URI(pageUrl)
            "${uri.scheme}://${uri.host}"
        } catch (_: Exception) {
            "https://lordfilm.top"
        }
    }

    internal data class PlayerRelaySlot(
        val animeId: String,
        val slot: String,
        val title: String? = null
    )

    internal data class PlayerRelayResponse(
        val kind: String,
        val src: String? = null,
        val titleId: String? = null,
        val publisherId: String? = null,
        val aggregator: String? = null
    )

    internal fun extractPlayerRelayRequests(html: String): List<PlayerRelaySlot> {
        val animeId = extractRegex(html, """data-player-anime-id=["'](\d+)["']""") ?: return emptyList()
        val slots = mutableListOf<PlayerRelaySlot>()
        val seenSlots = mutableSetOf<String>()
        val slotPattern = Pattern.compile("""<[^>]+data-player-slot=["'](\d+)["'][^>]*>""", Pattern.CASE_INSENSITIVE)
        val m = slotPattern.matcher(html)
        while (m.find()) {
            val tag = m.group(0) ?: ""
            val slot = m.group(1) ?: continue
            if (seenSlots.add(slot)) {
                val title = extractRegex(tag, """data-player-title=["']([^"']+)["']""")
                slots.add(PlayerRelaySlot(animeId = animeId, slot = slot, title = title))
            }
        }
        if (slots.isEmpty()) {
            slots.add(PlayerRelaySlot(animeId, "0"))
            slots.add(PlayerRelaySlot(animeId, "1"))
        }
        return slots
    }

    internal fun parsePlayerRelayJson(jsonStr: String): PlayerRelayResponse? {
        return try {
            val root = Json.parseToJsonElement(jsonStr).jsonObject
            val status = root["status"]?.jsonPrimitive?.booleanOrNull ?: false
            if (!status) return null
            val data = root["data"]?.jsonObject ?: return null
            val kind = data["kind"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
            when (kind) {
                "iframe" -> {
                    val src = data["src"]?.jsonPrimitive?.contentOrNull?.replace("\\/", "/")?.trim() ?: ""
                    if (src.isBlank()) null else PlayerRelayResponse(kind = "iframe", src = src)
                }
                "cvh" -> {
                    val tId = data["titleId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: data["id"]?.jsonPrimitive?.contentOrNull
                    val pId = data["publisherId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: data["pub"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        ?: "1580"
                    val aggr = data["aggregator"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "kp"
                    PlayerRelayResponse(kind = "cvh", titleId = tId, publisherId = pId, aggregator = aggr)
                }
                else -> null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchPlayerRelaySlot(origin: String, animeId: String, slot: String): PlayerRelayResponse? {
        return try {
            val url = "$origin/engine/ajax/controller.php?mod=player&id=$animeId&slot=$slot"
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json, text/javascript, */*; q=0.01")
                .header("Referer", "$origin/engine/ajax/controller.php?mod=xfp")
                .header("X-Requested-With", "XMLHttpRequest")
                .get()
                .build()
            val resp = httpClient.newCall(req).execute()
            if (!resp.isSuccessful) return null
            parsePlayerRelayJson(resp.body.string())
        } catch (e: Exception) {
            Log.w(TAG, "fetchPlayerRelaySlot failed id=$animeId slot=$slot", e)
            null
        }
    }

    internal fun extractCollapsLokToken(html: String): String? {
        return extractRegex(html, """\bvar\s+lok\s*=\s*1\s*,\s*[a-zA-Z0-9_]+\s*=\s*["']([a-zA-Z0-9_-]+)["']""")
    }

    internal fun appendCollapsLokToken(url: String, lokToken: String?): String {
        if (lokToken.isNullOrBlank()) return url
        val trimmed = url.trim()
        if (trimmed.endsWith("&$lokToken") || trimmed.endsWith("?$lokToken") || trimmed.contains("&$lokToken&")) {
            return trimmed
        }
        return if (trimmed.contains("?")) "$trimmed&$lokToken" else "$trimmed?$lokToken"
    }

    internal fun extractCollapsEpisodesFromHtml(html: String, baseUrl: String, lokToken: String?): List<Episode> {
        val seasonsKeyIdx = html.indexOf("seasons:")
        if (seasonsKeyIdx == -1) return emptyList()
        val arrayStart = html.indexOf('[', seasonsKeyIdx)
        if (arrayStart == -1) return emptyList()

        // Extract balanced JSON array [...] handling strings & escapes
        var depth = 0
        var inString = false
        var escaped = false
        var arrayEnd = -1
        for (i in arrayStart until html.length) {
            val c = html[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (c == '\\' && inString) {
                escaped = true
                continue
            }
            if (c == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (c == '[') depth++
                else if (c == ']') {
                    depth--
                    if (depth == 0) {
                        arrayEnd = i
                        break
                    }
                }
            }
        }
        if (arrayEnd == -1) return emptyList()

        return try {
            val seasonsJson = html.substring(arrayStart, arrayEnd + 1)
            val seasonsArr = Json.parseToJsonElement(seasonsJson).jsonArray
            val result = mutableListOf<Episode>()
            val seen = mutableSetOf<String>()

            for ((si, seasonEl) in seasonsArr.withIndex()) {
                val seasonObj = runCatching { seasonEl.jsonObject }.getOrNull() ?: continue
                val seasonNum = seasonObj["season"]?.jsonPrimitive?.intOrNull ?: (si + 1)
                val episodesArr = runCatching { seasonObj["episodes"]?.jsonArray }.getOrNull() ?: continue
                for ((ei, epEl) in episodesArr.withIndex()) {
                    val epObj = runCatching { epEl.jsonObject }.getOrNull() ?: continue
                    val rawHls = epObj["hls"]?.jsonPrimitive?.contentOrNull
                        ?.replace("\\/", "/")?.replace("\\u0026", "&")?.trim() ?: ""
                    if (rawHls.isBlank()) continue
                    val epStream = appendCollapsLokToken(resolveUrl(baseUrl, rawHls), lokToken)
                    val epNumStr = epObj["episode"]?.jsonPrimitive?.contentOrNull ?: ""
                    val epNum = epNumStr.toIntOrNull() ?: (ei + 1)
                    val key = "$seasonNum-$epNum"
                    if (!seen.add(key)) continue

                    val epLabel = if (seasonNum > 1) "$epNum серия ($seasonNum сезон)" else "$epNum серия"
                    val audioNames = runCatching { epObj["audio"]?.jsonObject?.get("names")?.jsonArray }.getOrNull()
                    val tracks = if (audioNames != null && audioNames.isNotEmpty()) {
                        audioNames.mapIndexedNotNull { ai, nameEl ->
                            val voiceName = nameEl.jsonPrimitive.contentOrNull?.takeIf { it.isNotBlank() } ?: return@mapIndexedNotNull null
                            AudioTrackSource(
                                id = "collaps_${seasonNum}_${epNum}_$ai",
                                name = voiceName,
                                streamUrl = epStream,
                                playerName = "Collaps"
                            )
                        }
                    } else {
                        emptyList()
                    }
                    result.add(
                        Episode(
                            title = epLabel,
                            seasonNumber = seasonNum,
                            episodeNumber = epNum,
                            streamUrl = epStream,
                            audioTracks = tracks
                        )
                    )
                }
            }
            result.sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber }))
        } catch (e: Exception) {
            Log.w(TAG, "Error parsing Collaps seasons JSON", e)
            emptyList()
        }
    }

    internal fun cleanTitle(rawTitle: String): String {
        return rawTitle
            .replace(Regex("""(?i)\s*(?:смотреть\s+онлайн|смотреть\s+на\s+\S+|смотреть\s+бесплатно|в хорошем качестве|hd\s*\d+|1080p|720p|бесплатно|все серии).*"""), "")
            .replace(Regex("""(?i)\s*(?:на\s+)?(?:лордфильм|лордсериалс?|lordfilm|lordserials?).*"""), "")
            .replace(" - Смотреть онлайн", "")
            .replace(" | Lordfilm", "")
            .replace(" | Лордфильм", "")
            .replace(" | Киного", "")
            .replace(" | HDRezka", "")
            .replace(" | Rezka", "")
            .replace(" | Jut.su", "")
            .replace(" | AnimeGo", "")
            .trim()
    }

    private fun unescapeHtml(text: String?): String? {
        if (text == null) return null
        return HtmlTextUtils.decodeEntitiesOnly(text)
    }

    private suspend fun parseCdnVideoHub(
        html: String,
        pageUrl: String,
        fallbackTitle: String,
        fallbackThumbnail: String?,
        sourceName: String
    ): ParsedVideo? = withContext(Dispatchers.IO) {
        try {
            val playerTagMatch = extractRegex(html, """(<video-player[^>]+id=["']cdnvideohubvideoplayer["'][^>]*>)""")
                ?: extractRegex(html, """(<video-player[^>]+data-title-id=["'][^"']+["'][^>]*>)""")
                ?: return@withContext null

            val titleId = extractRegex(playerTagMatch, """data-title-id=["']([^"']+)["']""") ?: return@withContext null
            val pubId = extractRegex(playerTagMatch, """data-publisher-id=["']([^"']+)["']""") ?: "1580"
            val aggr = extractRegex(playerTagMatch, """data-aggregator=["']([^"']+)["']""") ?: "kp"

            resolveCdnVideoHubParams(
                titleId = titleId,
                pubId = pubId,
                aggr = aggr,
                pageUrl = pageUrl,
                fallbackTitle = fallbackTitle,
                fallbackThumbnail = fallbackThumbnail,
                sourceName = sourceName
            )
        } catch (e: Exception) {
            Log.w(TAG, "parseCdnVideoHub failed", e)
            null
        }
    }

    private suspend fun resolveCdnVideoHubParams(
        titleId: String,
        pubId: String,
        aggr: String,
        pageUrl: String,
        fallbackTitle: String,
        fallbackThumbnail: String?,
        sourceName: String
    ): ParsedVideo? = withContext(Dispatchers.IO) {
        try {
            val origin = getOrigin(pageUrl)

            val playlistUrl = "https://plapi.cdnvideohub.com/api/v1/player/sv/playlist?pub=$pubId&id=$titleId&aggr=$aggr"
            val playlistReq = Request.Builder()
                .url(playlistUrl)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Origin", origin)
                .header("Referer", "$origin/")
                .build()

            val playlistResp = httpClient.newCall(playlistReq).execute()
            if (!playlistResp.isSuccessful) return@withContext null
            val playlistJsonStr = playlistResp.body.string()

            val titleName = extractRegex(playlistJsonStr, """"titleName"\s*:\s*"([^"]+)"""")?.let { unescapeHtml(it) } ?: fallbackTitle

            val episodesList = mutableListOf<Episode>()
            val globalAudioTracks = mutableListOf<AudioTrackSource>()
            val candidateVkIds = mutableListOf<String>()
            try {
                val playlistJson = JSONObject(playlistJsonStr)
                val itemsArr = playlistJson.optJSONArray("items")
                if (itemsArr != null && itemsArr.length() > 0) {
                    val epMap = mutableMapOf<String, MutableList<AudioTrackSource>>()
                    val epDetails = mutableMapOf<String, Pair<Int, Int>>()

                    for (i in 0 until itemsArr.length()) {
                        val itemObj = itemsArr.getJSONObject(i)
                        val sNum = itemObj.optInt("season", 1)
                        val epNum = itemObj.optInt("episode", 1)
                        val vId = itemObj.optString("vkId")
                        val studio = itemObj.optString("voiceStudio").takeIf { it.isNotBlank() }
                            ?: itemObj.optString("voiceType").takeIf { it.isNotBlank() } ?: "Стандартная"

                        if (vId.isNotBlank()) {
                            if (vId !in candidateVkIds) candidateVkIds.add(vId)
                            val epStream = "https://plapi.cdnvideohub.com/api/v1/player/sv/video/$vId"
                            val track = AudioTrackSource(
                                id = vId,
                                name = studio,
                                streamUrl = epStream,
                                playerName = "CdnVideoHub"
                            )
                            val key = "$sNum-$epNum"
                            epMap.getOrPut(key) { mutableListOf() }.add(track)
                            epDetails[key] = Pair(sNum, epNum)

                            if (globalAudioTracks.none { it.name.equals(studio, ignoreCase = true) }) {
                                globalAudioTracks.add(track)
                            }
                        }
                    }

                    for ((key, tracks) in epMap) {
                        val (sNum, epNum) = epDetails[key] ?: Pair(1, 1)
                        val epLabel = if (sNum > 1) "$epNum серия ($sNum сезон)" else "$epNum серия"
                        episodesList.add(
                            Episode(
                                title = epLabel,
                                seasonNumber = sNum,
                                episodeNumber = epNum,
                                streamUrl = tracks.first().streamUrl,
                                audioTracks = tracks
                            )
                        )
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error parsing CdnVideoHub episodes and audio tracks", e)
            }

            if (candidateVkIds.isEmpty()) {
                extractRegex(playlistJsonStr, """"vkId"\s*:\s*"([^"]+)"""")?.let { candidateVkIds.add(it) }
            }
            if (candidateVkIds.isEmpty()) return@withContext null

            var resolvedStream: String? = null
            var resolvedThumb: String? = fallbackThumbnail
            var resolvedDuration: Long? = null

            for (vkId in candidateVkIds.take(4)) {
                val videoUrl = "https://plapi.cdnvideohub.com/api/v1/player/sv/video/$vkId"
                val videoReq = Request.Builder()
                    .url(videoUrl)
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .header("Origin", origin)
                    .header("Referer", "$origin/")
                    .build()

                val videoResp = httpClient.newCall(videoReq).execute()
                if (!videoResp.isSuccessful) continue
                val videoJsonStr = videoResp.body.string()

                val rawStreamUrl = extractRegex(videoJsonStr, """"hlsUrl"\s*:\s*"([^"]+)"""")?.takeIf { it.isNotBlank() }
                    ?: extractRegex(videoJsonStr, """"mpegFullHdUrl"\s*:\s*"([^"]+)"""")?.takeIf { it.isNotBlank() }
                    ?: extractRegex(videoJsonStr, """"mpegHighUrl"\s*:\s*"([^"]+)"""")?.takeIf { it.isNotBlank() }
                    ?: extractRegex(videoJsonStr, """"mpegMediumUrl"\s*:\s*"([^"]+)"""")?.takeIf { it.isNotBlank() }
                    ?: extractRegex(videoJsonStr, """"mpegLowUrl"\s*:\s*"([^"]+)"""")?.takeIf { it.isNotBlank() }
                    ?: continue

                resolvedStream = rawStreamUrl.replace("\\/", "/").replace("\\u0026", "&")
                resolvedThumb = extractRegex(videoJsonStr, """"thumbUrl"\s*:\s*"([^"]+)"""")?.replace("\\/", "/") ?: fallbackThumbnail
                resolvedDuration = extractRegex(videoJsonStr, """"duration"\s*:\s*([0-9]+)""")?.toLongOrNull()
                break
            }

            val streamUrl = resolvedStream ?: return@withContext null

            ParsedVideo(
                videoUrl = pageUrl,
                streamUrl = streamUrl,
                title = titleName,
                thumbnailUrl = resolvedThumb,
                authorName = sourceName,
                durationSeconds = if (resolvedDuration != null && resolvedDuration > 0) resolvedDuration else null,
                headers = if (requiresCleanCdnHeaders(streamUrl)) {
                    mapOf("User-Agent" to USER_AGENT)
                } else {
                    mapOf(
                        "User-Agent" to USER_AGENT,
                        "Referer" to "$origin/",
                        "Origin" to origin
                    )
                },
                sourceName = sourceName,
                episodes = episodesList.sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber })),
                audioTracks = globalAudioTracks
            )
        } catch (e: Exception) {
            Log.w(TAG, "resolveCdnVideoHubParams exception", e)
            null
        }
    }

    internal fun decodePlayerJsEncodedFile(rawEncoded: String, baseUrl: String): String? {
        var encoded = rawEncoded.trim()
        if (encoded.isEmpty()) return null
        if (encoded.startsWith("#2") || encoded.startsWith("#3") || encoded.startsWith("#0")) {
            encoded = encoded.substring(2)
        }
        // Iteratively strip ShizaHD/PlayerJS salt tokens (they can be nested like /sh/shiza/dWFKSVJsiza/YWY1UEZR)
        val shizaSaltRegex = Regex("""/(?:s/)?shiza/[A-Za-z0-9]{8}""")
        var cleaned = encoded
        repeat(20) {
            val next = cleaned.replace(shizaSaltRegex, "")
            if (next == cleaned) return@repeat
            cleaned = next
        }
        cleaned = cleaned.replace(Regex("""\s+"""), "")

        val candidates = listOf(
            cleaned,
            cleaned.replace(Regex("""//[^/]{4,16}"""), "")
        ).distinct()

        for (candidate in candidates) {
            try {
                val padded = when (candidate.length % 4) {
                    2 -> "$candidate=="
                    3 -> "$candidate="
                    else -> candidate
                }
                val bytes = try {
                    Base64Compat.decode(padded)
                } catch (_: IllegalArgumentException) {
                    Base64Compat.decode(padded, ignoreInvalid = true)
                }
                val decoded = String(bytes, Charsets.UTF_8)
                val picked = pickBestPlayerJsStream(decoded, baseUrl)
                if (picked != null) return picked
            } catch (_: Exception) {
                // try next candidate
            }
        }
        return null
    }

    internal fun pickBestPlayerJsStream(decoded: String, baseUrl: String): String? {
        if (decoded.isBlank()) return null
        val qualityMatcher = Pattern.compile("""\[([^\]]+)\]((?:https?:)?//[^,\s"'<>]+)""", Pattern.CASE_INSENSITIVE).matcher(decoded)
        val variants = mutableListOf<Pair<String, String>>()
        while (qualityMatcher.find()) {
            val label = qualityMatcher.group(1)?.trim() ?: ""
            val url = qualityMatcher.group(2)?.trim() ?: continue
            variants.add(label to resolveUrl(baseUrl, url))
        }
        if (variants.isNotEmpty()) {
            // Prefer [Auto] adaptive master m3u8 first, then highest numeric quality
            val autoVariant = variants.firstOrNull { (label, url) ->
                label.equals("Auto", ignoreCase = true) && url.contains(".m3u8", ignoreCase = true)
            }
            if (autoVariant != null) return autoVariant.second

            val priorityLabels = listOf("2160p", "4k", "1440p", "1080p", "720p", "480p", "360p")
            for (pref in priorityLabels) {
                val found = variants.firstOrNull { it.first.equals(pref, ignoreCase = true) }
                if (found != null) return found.second
            }
            return variants.first().second
        }

        val direct = extractRegex(decoded, """(https?:\/\/[^"'\s<>]+\.m3u8[^"'\s<>]*)""")
            ?: extractRegex(decoded, """(https?:\/\/[^"'\s<>]+\.mp4[^"'\s<>]*)""")
            ?: extractRegex(decoded, """(//[^"'\s<>]+\.m3u8[^"'\s<>]*)""")
        return direct?.let { resolveUrl(baseUrl, it) }
    }

    private fun parseShizaHdPlayer(
        html: String,
        iframeUrl: String,
        referrerUrl: String,
        fallbackTitle: String,
        fallbackThumbnail: String?,
        sourceName: String
    ): ParsedVideo? {
        return try {
            val fileValue = extractRegex(html, """file\s*:\s*["']([^"']+)["']""") ?: return null
            if (fileValue.startsWith("#")) {
                val streamUrl = decodePlayerJsEncodedFile(fileValue, iframeUrl) ?: return null
                return ParsedVideo(
                    videoUrl = referrerUrl,
                    streamUrl = streamUrl,
                    title = fallbackTitle,
                    thumbnailUrl = fallbackThumbnail,
                    authorName = sourceName,
                    headers = buildStreamHeaders(streamUrl, iframeUrl),
                    sourceName = sourceName
                )
            }

            val listUrl = resolveUrl(iframeUrl, fileValue)
            val req = Request.Builder()
                .url(listUrl)
                .header("User-Agent", USER_AGENT)
                .header("Referer", iframeUrl)
                .header("Accept", "*/*")
                .build()
            val resp = httpClient.newCall(req).execute()
            if (!resp.isSuccessful) return null
            val body = resp.body.string().trim()
            if (body.isBlank()) return null

            if (body.startsWith("#")) {
                val streamUrl = decodePlayerJsEncodedFile(body, iframeUrl) ?: return null
                return ParsedVideo(
                    videoUrl = referrerUrl,
                    streamUrl = streamUrl,
                    title = fallbackTitle,
                    thumbnailUrl = fallbackThumbnail,
                    authorName = sourceName,
                    headers = buildStreamHeaders(streamUrl, iframeUrl),
                    sourceName = sourceName
                )
            }

            val episodes = mutableListOf<Episode>()
            val topAudioTracks = mutableListOf<AudioTrackSource>()
            parseShizaHdPlaylist(body, iframeUrl, sourceName, episodes, topAudioTracks)

            val sortedEpisodes = episodes.sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber }))
            val primaryStream = sortedEpisodes.firstOrNull()?.streamUrl
                ?: topAudioTracks.firstOrNull()?.streamUrl
                ?: return null

            val resolvedTitle = extractRegex(html, """title\s*:\s*["']([^"']+)["']""")
                ?.takeIf { it.isNotBlank() && fallbackTitle == "Онлайн видео" }
                ?: fallbackTitle

            ParsedVideo(
                videoUrl = referrerUrl,
                streamUrl = primaryStream,
                title = resolvedTitle,
                thumbnailUrl = fallbackThumbnail,
                authorName = sourceName,
                headers = buildStreamHeaders(primaryStream, iframeUrl),
                sourceName = sourceName,
                episodes = sortedEpisodes,
                audioTracks = sortedEpisodes.firstOrNull()?.audioTracks?.takeIf { it.isNotEmpty() } ?: topAudioTracks
            )
        } catch (e: Exception) {
            Log.w(TAG, "parseShizaHdPlayer failed for $iframeUrl", e)
            null
        }
    }

    internal fun parseShizaHdPlaylist(
        jsonBody: String,
        baseUrl: String,
        sourceName: String,
        outEpisodes: MutableList<Episode>,
        outTopAudioTracks: MutableList<AudioTrackSource>
    ) {
        val rootArr = Json.parseToJsonElement(jsonBody).jsonArray
        val seenEpKeys = mutableSetOf<String>()

        fun extractVoices(arr: kotlinx.serialization.json.JsonArray, prefixId: String): List<AudioTrackSource> {
            val voices = mutableListOf<AudioTrackSource>()
            arr.forEachIndexed { idx, el ->
                val obj = runCatching { el.jsonObject }.getOrNull() ?: return@forEachIndexed
                val rawFile = obj["file"]?.jsonPrimitive?.contentOrNull?.trim() ?: return@forEachIndexed
                val decoded = if (rawFile.startsWith("#")) {
                    decodePlayerJsEncodedFile(rawFile, baseUrl)
                } else {
                    resolveUrl(baseUrl, rawFile)
                } ?: return@forEachIndexed
                val voiceTitle = obj["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
                    ?: "Озвучка ${idx + 1}"
                val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "${prefixId}_$idx"
                voices.add(
                    AudioTrackSource(
                        id = id,
                        name = voiceTitle,
                        streamUrl = decoded,
                        playerName = sourceName
                    )
                )
            }
            return voices
        }

        fun extractEpisodesFromArr(arr: kotlinx.serialization.json.JsonArray, seasonNum: Int) {
            arr.forEachIndexed { eIdx, epEl ->
                val epObj = runCatching { epEl.jsonObject }.getOrNull() ?: return@forEachIndexed
                val epTitleRaw = epObj["title"]?.jsonPrimitive?.contentOrNull?.trim() ?: ""
                val epNum = Regex("""\d+""").find(epTitleRaw)?.value?.toIntOrNull() ?: (eIdx + 1)
                val folder = runCatching { epObj["folder"]?.jsonArray }.getOrNull()
                if (folder != null && folder.isNotEmpty()) {
                    val voices = extractVoices(folder, "shz_${seasonNum}_${epNum}")
                    if (voices.isNotEmpty() && seenEpKeys.add("$seasonNum-$epNum")) {
                        val label = if (seasonNum > 1) "$epNum серия ($seasonNum сезон)" else "$epNum серия"
                        outEpisodes.add(
                            Episode(
                                title = label,
                                seasonNumber = seasonNum,
                                episodeNumber = epNum,
                                streamUrl = voices.first().streamUrl,
                                audioTracks = voices
                            )
                        )
                    }
                } else {
                    val rawFile = epObj["file"]?.jsonPrimitive?.contentOrNull?.trim()
                    if (!rawFile.isNullOrBlank()) {
                        val decoded = if (rawFile.startsWith("#")) {
                            decodePlayerJsEncodedFile(rawFile, baseUrl)
                        } else {
                            resolveUrl(baseUrl, rawFile)
                        }
                        if (decoded != null && seenEpKeys.add("$seasonNum-$epNum")) {
                            val label = if (seasonNum > 1) "$epNum серия ($seasonNum сезон)" else (epTitleRaw.ifBlank { "$epNum серия" })
                            outEpisodes.add(
                                Episode(
                                    title = label,
                                    seasonNumber = seasonNum,
                                    episodeNumber = epNum,
                                    streamUrl = decoded
                                )
                            )
                        }
                    }
                }
            }
        }

        if (rootArr.isEmpty()) return
        val firstObj = runCatching { rootArr[0].jsonObject }.getOrNull() ?: return
        val firstFolder = runCatching { firstObj["folder"]?.jsonArray }.getOrNull()
        if (firstFolder == null) {
            // Movie: flat list of voiceovers
            outTopAudioTracks.addAll(extractVoices(rootArr, "shz_m"))
            return
        }

        val firstNested = firstFolder.firstOrNull()?.let { runCatching { it.jsonObject["folder"]?.jsonArray }.getOrNull() }
        if (firstNested != null) {
            // Multi-season serial: Season -> Episode -> Voiceover
            rootArr.forEachIndexed { sIdx, sEl ->
                val sObj = runCatching { sEl.jsonObject }.getOrNull() ?: return@forEachIndexed
                val sTitle = sObj["title"]?.jsonPrimitive?.contentOrNull ?: ""
                val seasonNum = Regex("""\d+""").find(sTitle)?.value?.toIntOrNull() ?: (sIdx + 1)
                val epsArr = runCatching { sObj["folder"]?.jsonArray }.getOrNull() ?: return@forEachIndexed
                extractEpisodesFromArr(epsArr, seasonNum)
            }
        } else {
            // Single-season serial: Episode -> Voiceover
            extractEpisodesFromArr(rootArr, 1)
        }
    }

    private fun parseBalancerApiPlayer(
        html: String,
        iframeUrl: String,
        referrerUrl: String,
        fallbackTitle: String,
        fallbackThumbnail: String?,
        sourceName: String
    ): ParsedVideo? {
        return try {
            val envBaseUrl = extractRegex(html, """window\.ENV_BASE_URL\s*=\s*['"]([^'"]+)['"]""")?.trimEnd('/') ?: return null
            val dleToken = extractRegex(html, """['"]DLE-API-TOKEN['"]\s*:\s*['"]([^'"]+)['"]""") ?: return null
            val requestId = extractRegex(html, """['"]Iframe-Request-Id['"]\s*:\s*['"]([^'"]+)['"]""")
            val movieId = extractRegex(iframeUrl, """[?&]movie_id=(\d+)""")
                ?: extractRegex(html, """window\.MOVIE_ID\s*=\s*(\d+)""")
                ?: return null

            val origin = getOrigin(iframeUrl)
            val apiUrl = "$envBaseUrl/catalog-api/episodes?content-id=$movieId"
            val reqBuilder = Request.Builder()
                .url(apiUrl)
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .header("Referer", "$origin/")
                .header("DLE-API-TOKEN", dleToken)
            if (!requestId.isNullOrBlank()) {
                reqBuilder.header("Iframe-Request-Id", requestId)
            }

            val resp = httpClient.newCall(reqBuilder.build()).execute()
            if (!resp.isSuccessful) return null
            val jsonStr = resp.body.string()
            val episodesArr = Json.parseToJsonElement(jsonStr).jsonArray
            if (episodesArr.isEmpty()) return null

            val playbackHeaders = buildHeaders(iframeUrl)
            val parsedEpisodes = mutableListOf<Episode>()
            val movieTracks = mutableListOf<AudioTrackSource>()

            val isMovie = episodesArr.size == 1 && (runCatching {
                episodesArr[0].jsonObject["order"]?.jsonPrimitive?.intOrNull
            }.getOrNull() ?: 1) == 0

            for ((idx, epEl) in episodesArr.withIndex()) {
                val epObj = runCatching { epEl.jsonObject }.getOrNull() ?: continue
                val seasonNum = (runCatching { epObj["season"]?.jsonObject?.get("order")?.jsonPrimitive?.intOrNull }.getOrNull() ?: 1).coerceAtLeast(1)
                val epNum = (epObj["order"]?.jsonPrimitive?.intOrNull ?: (idx + 1)).coerceAtLeast(1)
                val variantsArr = runCatching { epObj["episodeVariants"]?.jsonArray }.getOrNull() ?: continue

                val tracks = mutableListOf<AudioTrackSource>()
                for ((vIdx, vEl) in variantsArr.withIndex()) {
                    val vObj = runCatching { vEl.jsonObject }.getOrNull() ?: continue
                    val filepath = vObj["filepath"]?.jsonPrimitive?.contentOrNull?.replace("\\/", "/")?.trim() ?: continue
                    if (filepath.isBlank()) continue
                    val vId = vObj["id"]?.jsonPrimitive?.contentOrNull ?: "${seasonNum}_${epNum}_$vIdx"
                    val vTitle = vObj["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: "Озвучка ${vIdx + 1}"
                    tracks.add(
                        AudioTrackSource(
                            id = vId,
                            name = vTitle,
                            streamUrl = filepath,
                            playerName = sourceName
                        )
                    )
                }

                if (tracks.isEmpty()) continue
                if (isMovie) {
                    movieTracks.addAll(tracks)
                } else {
                    val label = if (seasonNum > 1) "$epNum серия ($seasonNum сезон)" else "$epNum серия"
                    parsedEpisodes.add(
                        Episode(
                            title = label,
                            seasonNumber = seasonNum,
                            episodeNumber = epNum,
                            streamUrl = tracks.first().streamUrl,
                            audioTracks = tracks
                        )
                    )
                }
            }

            val sortedEpisodes = parsedEpisodes.sortedWith(compareBy({ it.seasonNumber }, { it.episodeNumber }))
            val rawFirstStream = sortedEpisodes.firstOrNull()?.streamUrl
                ?: movieTracks.firstOrNull()?.streamUrl
                ?: return null

            val resolvedFirstStream = if (rawFirstStream.contains("parsed.json", ignoreCase = true)) {
                resolveBalancerParsedJson(rawFirstStream, iframeUrl) ?: return null
            } else {
                rawFirstStream
            }

            // Replace first episode/track URL if it was parsed.json so initial playback & UI match
            val finalEpisodes = if (sortedEpisodes.isNotEmpty() && rawFirstStream != resolvedFirstStream) {
                sortedEpisodes.mapIndexed { i, ep ->
                    if (i == 0) {
                        val updatedTracks = ep.audioTracks.mapIndexed { ti, tr ->
                            if (ti == 0) tr.copy(streamUrl = resolvedFirstStream) else tr
                        }
                        ep.copy(streamUrl = resolvedFirstStream, audioTracks = updatedTracks)
                    } else ep
                }
            } else sortedEpisodes

            val finalMovieTracks = if (movieTracks.isNotEmpty() && rawFirstStream != resolvedFirstStream) {
                movieTracks.mapIndexed { ti, tr ->
                    if (ti == 0) tr.copy(streamUrl = resolvedFirstStream) else tr
                }
            } else movieTracks

            ParsedVideo(
                videoUrl = referrerUrl,
                streamUrl = resolvedFirstStream,
                title = fallbackTitle,
                thumbnailUrl = fallbackThumbnail,
                authorName = sourceName,
                headers = playbackHeaders,
                sourceName = sourceName,
                episodes = finalEpisodes,
                audioTracks = finalEpisodes.firstOrNull()?.audioTracks?.takeIf { it.isNotEmpty() } ?: finalMovieTracks
            )
        } catch (e: Exception) {
            Log.w(TAG, "parseBalancerApiPlayer failed for $iframeUrl", e)
            null
        }
    }

    internal fun resolveBalancerParsedJson(parsedJsonUrl: String, referrerUrl: String): String? {
        return try {
            val req = Request.Builder()
                .url(parsedJsonUrl)
                .header("User-Agent", USER_AGENT)
                .header("Referer", referrerUrl)
                .header("Accept", "application/json")
                .build()
            val resp = httpClient.newCall(req).execute()
            if (!resp.isSuccessful) return null
            val body = resp.body.string()
            val root = Json.parseToJsonElement(body).jsonObject
            val sources = root["sources"]?.jsonArray ?: return null
            if (sources.isEmpty()) return null
            val firstSource = sources[0].jsonObject
            val grouped = firstSource["link"]?.jsonPrimitive?.contentOrNull?.replace("\\/", "/")?.trim()
            if (!grouped.isNullOrBlank()) return grouped
            val linksArr = firstSource["links"]?.jsonArray ?: return null
            val best = linksArr.maxByOrNull {
                it.jsonObject["quality"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0
            }
            best?.jsonObject?.get("src")?.jsonPrimitive?.contentOrNull?.replace("\\/", "/")?.trim()
        } catch (_: Exception) {
            null
        }
    }
}
