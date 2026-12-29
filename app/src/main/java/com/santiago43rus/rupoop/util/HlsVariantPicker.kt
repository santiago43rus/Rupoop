package com.santiago43rus.rupoop.util

import okhttp3.OkHttpClient
import okhttp3.Request

object HlsVariantPicker {
    private val client = OkHttpClient()
    private val bandwidth = Regex("BANDWIDTH=(\\d+)")
    private val resolution = Regex("RESOLUTION=(\\d+)x(\\d+)")
    private val audioRendition = Regex("#EXT-X-MEDIA:[^\\n]*TYPE=AUDIO[^\\n]*URI=\"([^\"]+)\"")
    private val audioName = Regex("NAME=\"([^\"]+)\"")
    private val audioLang = Regex("LANGUAGE=\"([^\"]+)\"")

    private fun fetch(url: String): String =
        client.newCall(Request.Builder().url(url).build()).execute().use { it.body.string() }

    private fun absolute(masterUrl: String, uri: String): String =
        if (uri.startsWith("http")) uri else masterUrl.substringBeforeLast("/") + "/" + uri

    fun audioOnlyUrl(masterUrl: String): String? {
        val body = fetch(masterUrl)
        if (!body.contains("#EXT-X-STREAM-INF")) return masterUrl
        audioRendition.find(body)?.let { return absolute(masterUrl, it.groupValues[1]) }

        val lines = body.lines()
        val variants = lines.indices.mapNotNull { i ->
            if (!lines[i].startsWith("#EXT-X-STREAM-INF")) return@mapNotNull null
            val uri = lines.getOrNull(i + 1)?.trim().orEmpty()
            if (uri.isEmpty() || uri.startsWith("#")) return@mapNotNull null
            val bw = bandwidth.find(lines[i])?.groupValues?.get(1)?.toLongOrNull() ?: Long.MAX_VALUE
            bw to absolute(masterUrl, uri)
        }
        return variants.minByOrNull { it.first }?.second
    }

    fun listVideoHeights(masterUrl: String): List<Int> {
        return runCatching {
            val body = fetch(masterUrl)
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

    fun listAudioRenditions(masterUrl: String): List<HlsAudioOption> {
        return runCatching {
            val body = fetch(masterUrl)
            body.lines()
                .filter { it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO") }
                .mapNotNull { line ->
                    val uri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.get(1) ?: return@mapNotNull null
                    val name = audioName.find(line)?.groupValues?.get(1)
                    val lang = audioLang.find(line)?.groupValues?.get(1)
                    val label = name ?: lang?.uppercase() ?: "Аудио"
                    HlsAudioOption(label = label, language = lang, url = absolute(masterUrl, uri))
                }
        }.getOrDefault(emptyList())
    }
}
