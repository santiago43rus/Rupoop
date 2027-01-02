package com.santiago43rus.rupoop.util

import com.santiago43rus.rupoop.network.SearchHttpClient
import okhttp3.HttpUrl
import okhttp3.Request

object HlsVariantPicker {
    private val bandwidth = Regex("BANDWIDTH=(\\d+)")
    private val resolution = Regex("RESOLUTION=(\\d+)x(\\d+)")
    private val audioRendition = Regex("#EXT-X-MEDIA:[^\\n]*TYPE=AUDIO[^\\n]*URI=\"([^\"]+)\"")
    private val audioName = Regex("NAME=\"([^\"]+)\"")
    private val audioLang = Regex("LANGUAGE=\"([^\"]+)\"")
    private val directMediaExtensions = listOf(".mp4", ".mkv", ".webm", ".m4a", ".mp3", ".mov", ".avi")

    fun isDirectMediaFileUrl(url: String): Boolean {
        val path = url.substringBefore("?").substringBefore("#").lowercase()
        return directMediaExtensions.any { path.endsWith(it) } && !path.contains(".m3u8")
    }

    private data class PlaylistFetchResult(val finalUrl: HttpUrl, val body: String)

    private fun fetchPlaylist(url: String, headers: Map<String, String> = emptyMap()): PlaylistFetchResult? {
        if (isDirectMediaFileUrl(url)) return null
        val reqBuilder = Request.Builder().url(url)
        var hasUa = false
        headers.forEach { (k, v) ->
            if (k.equals("User-Agent", ignoreCase = true)) hasUa = true
            reqBuilder.header(k, v)
        }
        if (!hasUa) {
            reqBuilder.header("User-Agent", SearchHttpClient.DESKTOP_USER_AGENT)
        }
        val client = when {
            url.contains("vk", ignoreCase = true) || url.contains("userapi", ignoreCase = true) -> SearchHttpClient.vkClient
            url.contains("okcdn", ignoreCase = true) || url.contains("ok.ru", ignoreCase = true) -> SearchHttpClient.okClient
            else -> SearchHttpClient.parserClient
        }
        return client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val contentType = resp.header("Content-Type")?.lowercase().orEmpty()
            if ((contentType.startsWith("video/") || contentType.startsWith("audio/") || contentType.startsWith("application/octet-stream"))
                && !contentType.contains("mpegurl")
            ) {
                return@use null
            }
            val body = resp.body.string()
            if (!body.contains("#EXTM3U") && !body.contains("#EXT-X-")) return@use null
            PlaylistFetchResult(resp.request.url, body)
        }
    }

    fun resolveRelativeUrl(baseUrl: HttpUrl, uri: String): String {
        val trimmed = uri.trim()
        return baseUrl.resolve(trimmed)?.toString()
            ?: if (trimmed.startsWith("http")) trimmed else baseUrl.toString().substringBeforeLast("/") + "/" + trimmed
    }

    fun audioOnlyUrl(masterUrl: String, headers: Map<String, String> = emptyMap()): String? {
        if (isDirectMediaFileUrl(masterUrl)) return masterUrl
        val fetched = runCatching { fetchPlaylist(masterUrl, headers) }.getOrNull() ?: return null
        val body = fetched.body
        if (!body.contains("#EXT-X-STREAM-INF")) return fetched.finalUrl.toString()
        audioRendition.find(body)?.let { return resolveRelativeUrl(fetched.finalUrl, it.groupValues[1]) }

        val lines = body.lines().map { it.trim() }
        val variants = mutableListOf<Pair<Long, String>>()
        for (i in lines.indices) {
            if (!lines[i].startsWith("#EXT-X-STREAM-INF")) continue
            val uri = lines.drop(i + 1).firstOrNull { it.isNotEmpty() && !it.startsWith("#") } ?: continue
            val bw = bandwidth.find(lines[i])?.groupValues?.get(1)?.toLongOrNull() ?: Long.MAX_VALUE
            variants.add(bw to resolveRelativeUrl(fetched.finalUrl, uri))
        }
        return variants.minByOrNull { it.first }?.second
    }

    fun listVideoHeights(masterUrl: String, headers: Map<String, String> = emptyMap()): List<Int> {
        return runCatching {
            val fetched = fetchPlaylist(masterUrl, headers) ?: return emptyList()
            val body = fetched.body
            if (!body.contains("#EXT-X-STREAM-INF")) return emptyList()
            resolution.findAll(body)
                .mapNotNull { it.groupValues.getOrNull(2)?.toIntOrNull() }
                .filter { it > 0 }
                .distinct()
                .sortedDescending()
                .toList()
        }.getOrDefault(emptyList())
    }

    data class HlsAudioOption(val label: String, val language: String?, val url: String)

    fun listAudioRenditions(masterUrl: String, headers: Map<String, String> = emptyMap()): List<HlsAudioOption> {
        return runCatching {
            val fetched = fetchPlaylist(masterUrl, headers) ?: return emptyList()
            fetched.body.lines()
                .map { it.trim() }
                .filter { it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO") }
                .mapNotNull { line ->
                    val uri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.get(1) ?: return@mapNotNull null
                    val name = audioName.find(line)?.groupValues?.get(1)
                    val lang = audioLang.find(line)?.groupValues?.get(1)
                    val label = name ?: lang?.uppercase() ?: "Аудио"
                    HlsAudioOption(label = label, language = lang, url = resolveRelativeUrl(fetched.finalUrl, uri))
                }
        }.getOrDefault(emptyList())
    }
}
