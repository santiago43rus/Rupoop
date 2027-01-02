package com.santiago43rus.rupoop

import com.santiago43rus.rupoop.parser.JsPackerUnpacker
import com.santiago43rus.rupoop.parser.OkVideoParser
import com.santiago43rus.rupoop.parser.UnifiedWebVideoParser
import com.santiago43rus.rupoop.parser.UniversalVideoParser
import com.santiago43rus.rupoop.parser.VkVideoParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UniversalVideoParserTest {

    @Test
    fun testIsHttpUrl() {
        assertTrue(UniversalVideoParser.isHttpUrl("https://rutube.ru/video/123/"))
        assertTrue(UniversalVideoParser.isHttpUrl("http://vk.com/video-123_456"))
        assertTrue(UniversalVideoParser.isHttpUrl("vk.ru/video-123_456"))
        assertTrue(UniversalVideoParser.isHttpUrl("https://lordfilm.cx/film/123.html"))
        assertTrue(UniversalVideoParser.isHttpUrl("ok.ru/video/1234567890"))
        assertTrue(UniversalVideoParser.isHttpUrl("https://ok.ru/videoembed/9876543210"))
        assertTrue(UniversalVideoParser.isHttpUrl("jut.su/naruto/season-1/episode-1.html"))
        assertTrue(UniversalVideoParser.isHttpUrl("hdrezka.ag/films/12345.html"))
        assertTrue(UniversalVideoParser.isHttpUrl("aniqit.com/video/54321"))
        assertFalse(UniversalVideoParser.isHttpUrl("аниме приколы 2024"))
        assertFalse(UniversalVideoParser.isHttpUrl("рутуб видео поиск"))
    }

    @Test
    fun testIsRutubeUrl() {
        assertTrue(UniversalVideoParser.isRutubeUrl("https://rutube.ru/video/abcdef123456/"))
        assertFalse(UniversalVideoParser.isRutubeUrl("https://vk.ru/video-123_456"))
        assertFalse(UniversalVideoParser.isRutubeUrl("https://ok.ru/video/123456"))
    }

    @Test
    fun testExtractRutubeId() {
        assertEquals("abcdef123456", UniversalVideoParser.extractRutubeId("https://rutube.ru/video/abcdef123456/"))
        assertEquals("abcdef123456", UniversalVideoParser.extractRutubeId("https://rutube.ru/play/embed/abcdef123456/"))
    }

    @Test
    fun testIsVkUrl() {
        assertTrue(VkVideoParser.isVkUrl("https://vk.com/video-123_456"))
        assertTrue(VkVideoParser.isVkUrl("https://vk.ru/video-123_456"))
        assertTrue(VkVideoParser.isVkUrl("https://vkvideo.ru/video-123_456"))
        assertFalse(VkVideoParser.isVkUrl("https://rutube.ru/video/123"))
        assertFalse(VkVideoParser.isVkUrl("https://ok.ru/video/123"))
    }

    @Test
    fun testIsOkUrlAndExtractId() {
        assertTrue(OkVideoParser.isOkUrl("https://ok.ru/video/1234567890"))
        assertTrue(OkVideoParser.isOkUrl("http://odnoklassniki.ru/video/1234567890"))
        assertTrue(OkVideoParser.isOkUrl("https://ok.ru/videoembed/1234567890"))
        assertTrue(OkVideoParser.isOkUrl("https://ok.ru/live/1234567890"))
        assertFalse(OkVideoParser.isOkUrl("https://vk.com/video-123_456"))

        assertEquals("1234567890", OkVideoParser.extractOkVideoId("https://ok.ru/video/1234567890"))
        assertEquals("1234567890", OkVideoParser.extractOkVideoId("https://ok.ru/videoembed/1234567890"))
        assertEquals("1234567890", OkVideoParser.extractOkVideoId("https://ok.ru/live/1234567890"))
        assertEquals("1234567890", OkVideoParser.extractOkVideoId("https://ok.ru/dk?cmd=videoPlayerMetadata&mid=1234567890"))
    }

    @Test
    fun testDirectMediaUrl() {
        assertTrue(UniversalVideoParser.isDirectMediaUrl("https://example.com/live/stream.m3u8"))
        assertTrue(UniversalVideoParser.isDirectMediaUrl("https://example.com/video.mp4?token=abc"))
        assertFalse(UniversalVideoParser.isDirectMediaUrl("https://vk.ru/video-123_456"))
        assertFalse(UniversalVideoParser.isDirectMediaUrl("https://ok.ru/video/123"))
    }

    @Test
    fun testJsPackerUnpacker() {
        val packed = """eval(function(p,a,c,k,e,d){e=function(c){return c.toString(36)};if(!''.replace(/^/,String)){while(c--){d[c.toString(a)]=k[c]||c.toString(a)}k=[function(e){return d[e]}];e=function(){return'\\w+'};c=1};while(c--){if(k[c]){p=p.replace(new RegExp('\\b'+e(c)+'\\b','g'),k[c])}}return p}('0 2="1";',3,3,'var|hello|world'.split('|'),0,{}))"""
        val unpacked = JsPackerUnpacker.unpack(packed)
        assertTrue("Unpacked code should contain variables", unpacked.contains("var world=\"hello\""))
    }

    @Test
    fun testMockLordfilmExtraction() {
        val mockHtmlWithIframe = """
            <!DOCTYPE html>
            <html>
            <head><title>Интерстеллар (2014) смотреть онлайн</title></head>
            <body>
                <meta property="og:title" content="Интерстеллар (2014)">
                <meta property="og:image" content="https://example.com/poster.jpg">
                <div class="player">
                    <iframe src="https://cdnvideohub.org/embed/12345" width="100%" height="100%"></iframe>
                </div>
            </body>
            </html>
        """.trimIndent()

        val mockPlayerHtml = """
            <!DOCTYPE html>
            <html>
            <head><title>Player</title></head>
            <body>
                <script>
                    var file = "https://cdn.example.com/hls/interstellar/index.m3u8";
                    var player = new Playerjs({file: file});
                </script>
            </body>
            </html>
        """.trimIndent()

        val iframeMatcher = java.util.regex.Pattern.compile("""<iframe[^>]+src=["']([^"']+)["']""", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(mockHtmlWithIframe)
        assertTrue(iframeMatcher.find())
        val iframeUrl = iframeMatcher.group(1)
        assertEquals("https://cdnvideohub.org/embed/12345", iframeUrl)

        val streamMatcher = java.util.regex.Pattern.compile("""(?:file|hls|src|url)\s*[:=]\s*["']([^"']+\.m3u8[^"']*)["']""", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(mockPlayerHtml)
        assertTrue(streamMatcher.find())
        val streamUrl = streamMatcher.group(1)
        assertEquals("https://cdn.example.com/hls/interstellar/index.m3u8", streamUrl)
    }

    @Test
    fun testMockSerialEpisodesExtraction() {
        val mockPlayerHtmlWithEpisodes = """
            <script>
            var playlist = [
                {"title": "1 серия (1 сезон)", "file": "https://cdn.example.com/s1e1.m3u8"},
                {"title": "2 серия (1 сезон)", "file": "https://cdn.example.com/s1e2.m3u8"},
                {"title": "3 серия (1 сезон)", "file": "https://cdn.example.com/s1e3.m3u8"}
            ];
            </script>
        """.trimIndent()

        val pattern = java.util.regex.Pattern.compile(
            """\{[^}]*?["']title["']\s*:\s*["']([^"']+)["'][^}]*?["'](?:file|hls|url|stream|src)["']\s*:\s*["']([^"']+\.m3u8[^"']*)["'][^}]*\}""",
            java.util.regex.Pattern.CASE_INSENSITIVE
        )
        val matcher = pattern.matcher(mockPlayerHtmlWithEpisodes)
        val episodes = mutableListOf<Pair<String, String>>()
        while (matcher.find()) {
            val title = matcher.group(1) ?: continue
            val file = matcher.group(2) ?: continue
            episodes.add(title to file)
        }

        assertEquals(3, episodes.size)
        assertEquals("1 серия (1 сезон)", episodes[0].first)
        assertEquals("https://cdn.example.com/s1e1.m3u8", episodes[0].second)
        assertEquals("2 серия (1 сезон)", episodes[1].first)
        assertEquals("https://cdn.example.com/s1e2.m3u8", episodes[1].second)
    }

    @Test
    fun testLordfilmHtmlEpisodesExtraction() {
        val mockLordfilmHtml = """
            <div class="episodes-list">
                <a href="https://lordfilm.top/123-devochka-kozochka-1-sezon-1-seriya.html">1 серия</a>
                <a href="https://lordfilm.top/123-devochka-kozochka-1-sezon-2-seriya.html">2 серия</a>
                <a href="https://lordfilm.top/123-devochka-kozochka-1-sezon-3-seriya.html">3 серия</a>
            </div>
        """.trimIndent()

        val p = java.util.regex.Pattern.compile(
            """<a[^>]+href=["']([^"']+)["'][^>]*>(?:(\d+)\s*сезон[,\s]*)?(\d+)\s*серия</a>""",
            java.util.regex.Pattern.CASE_INSENSITIVE
        )
        val m = p.matcher(mockLordfilmHtml)
        val episodes = mutableListOf<Triple<String, Int, String>>()
        while (m.find()) {
            val href = m.group(1) ?: continue
            val seasonNum = m.group(2)?.toIntOrNull() ?: 1
            val epNum = m.group(3)?.toIntOrNull() ?: (episodes.size + 1)
            episodes.add(Triple("$epNum серия", seasonNum, href))
        }

        assertEquals(3, episodes.size)
        assertEquals("1 серия", episodes[0].first)
        assertEquals(1, episodes[0].second)
        assertEquals("https://lordfilm.top/123-devochka-kozochka-1-sezon-1-seriya.html", episodes[0].third)
        assertEquals("2 серия", episodes[1].first)
        assertEquals(1, episodes[1].second)
        assertEquals("https://lordfilm.top/123-devochka-kozochka-1-sezon-2-seriya.html", episodes[1].third)
    }

    @Test
    fun testPlayerRelayExtractionAndJson() {
        val relayHtml = """
            <div class="page__player tabs-block" data-player-anime-id="6348">
                <div class="player-slot" data-player-slot="0" data-player-title="Плеер Alloha"></div>
                <div class="player-slot" data-player-slot="1" data-player-title="Плеер Collaps"></div>
            </div>
        """.trimIndent()

        val slots = UnifiedWebVideoParser.extractPlayerRelayRequests(relayHtml)
        assertEquals(2, slots.size)
        assertEquals("6348", slots[0].animeId)
        assertEquals("0", slots[0].slot)
        assertEquals("1", slots[1].slot)

        val iframeJson = """{"status":true,"data":{"kind":"iframe","src":"https:\/\/api.nextembed.ws\/embed\/movie\/93499"}}"""
        val parsedIframe = UnifiedWebVideoParser.parsePlayerRelayJson(iframeJson)
        assertNotNull(parsedIframe)
        assertEquals("iframe", parsedIframe?.kind)
        assertEquals("https://api.nextembed.ws/embed/movie/93499", parsedIframe?.src)

        val cvhJson = """{"status":true,"data":{"kind":"cvh","titleId":"401","publisherId":"10624","aggregator":"kp"}}"""
        val parsedCvh = UnifiedWebVideoParser.parsePlayerRelayJson(cvhJson)
        assertNotNull(parsedCvh)
        assertEquals("cvh", parsedCvh?.kind)
        assertEquals("401", parsedCvh?.titleId)
        assertEquals("10624", parsedCvh?.publisherId)
    }

    @Test
    fun testCollapsLokTokenAndSeasonsParsing() {
        val collapsHtml = """
            <script>
                var lok = 1, d5f973445064= "5eb7c50a";
                makePlayer({
                    playlist: {
                        seasons: [
                            {
                                "season": 1,
                                "episodes": [
                                    {"episode": "1", "hls": "https:\/\/cdn.example.com\/s1e1\/master.m3u8?t=123", "audio": {"names": ["Syncmer", "Original"]}},
                                    {"episode": "2", "hls": "https:\/\/cdn.example.com\/s1e2\/master.m3u8?t=123", "audio": {"names": ["Syncmer"]}}
                                ]
                            },
                            {
                                "season": 2,
                                "episodes": [
                                    {"episode": "1", "hls": "https:\/\/cdn.example.com\/s2e1\/master.m3u8?t=456"}
                                ]
                            }
                        ]
                    }
                });
            </script>
        """.trimIndent()

        val lok = UnifiedWebVideoParser.extractCollapsLokToken(collapsHtml)
        assertEquals("5eb7c50a", lok)

        val episodes = UnifiedWebVideoParser.extractEpisodesFromHtml(collapsHtml, "https://api.nextembed.ws/embed/serial/123")
        assertEquals(3, episodes.size)
        assertEquals("https://cdn.example.com/s1e1/master.m3u8?t=123&5eb7c50a", episodes[0].streamUrl)
        assertEquals(2, episodes[0].audioTracks.size)
        assertEquals("Syncmer", episodes[0].audioTracks[0].name)
        assertEquals(2, episodes[2].seasonNumber)
        assertEquals("https://cdn.example.com/s2e1/master.m3u8?t=456&5eb7c50a", episodes[2].streamUrl)
    }

    @Test
    fun testTrailerFramesFiltered() {
        assertTrue(UnifiedWebVideoParser.isTrailerOrAdFrame("/youtube.html?file=https://www.youtube.com/embed/abc"))
        assertTrue(UnifiedWebVideoParser.isTrailerOrAdFrame("https://absciss.algonoew.online/t?token_movie=abc"))
        assertFalse(UnifiedWebVideoParser.isTrailerOrAdFrame("https://api.nextembed.ws/embed/movie/93499"))
        assertFalse(UnifiedWebVideoParser.isTrailerOrAdFrame("https://absciss.algonoew.online/?token_movie=abc"))
    }

    @Test
    fun testShizaHdDecodingAndPlaylist() {
        val plain = "[Auto]https://bd.shizahd.pro/api/m/179fc2f5ec6d44fd/hls.m3u8?s=1&e=1&v=0&key=53d46822927ac5016c1d8394,[1080p]https://bd.shizahd.pro/api/m/179fc2f5ec6d44fd/hls.m3u8?s=1&e=1&v=0&key=53d46822927ac5016c1d8394&q=1080"
        val b64 = java.util.Base64.getEncoder().encodeToString(plain.toByteArray(Charsets.UTF_8))
        val sampleEncoded = "#2" + b64.substring(0, 64) + "/shiza/YWY1UEZR" + b64.substring(64, 128) + "/s/shiza/dWFKSVJs" + b64.substring(128)
        val decodedUrl = UnifiedWebVideoParser.decodePlayerJsEncodedFile(sampleEncoded, "https://bd.shizahd.pro/iframe/179fc2f5ec6d44fd")
        assertNotNull("Decoded ShizaHD URL should not be null", decodedUrl)
        assertTrue("Expected Auto adaptive m3u8 URL, got $decodedUrl", decodedUrl!!.contains("hls.m3u8") && !decodedUrl.contains("&q="))

        val serialJson = """
            [
              {"title":"1 серия","folder":[{"title":"оригинальный","file":"$sampleEncoded"}]},
              {"title":"2 серия","folder":[{"title":"оригинальный","file":"$sampleEncoded"}]}
            ]
        """.trimIndent()
        val episodes = mutableListOf<com.santiago43rus.rupoop.parser.Episode>()
        val tracks = mutableListOf<com.santiago43rus.rupoop.parser.AudioTrackSource>()
        UnifiedWebVideoParser.parseShizaHdPlaylist(serialJson, "https://bd.shizahd.pro/iframe/179fc2f5ec6d44fd", "ShizaHD", episodes, tracks)
        assertEquals(2, episodes.size)
        assertEquals(1, episodes[0].seasonNumber)
        assertEquals(1, episodes[0].episodeNumber)
        assertEquals("оригинальный", episodes[0].audioTracks.first().name)
    }

    @Test
    fun testVkEcosystemAndMobileSubdomainsRecognized() {
        assertTrue(VkVideoParser.isVkUrl("https://m.vk.com/video-123_456"))
        assertTrue(VkVideoParser.isVkUrl("https://m.vkvideo.ru/video-123_456"))
        assertTrue(VkVideoParser.isVkUrl("https://m.vk.ru/video-123_456"))
        assertTrue(VkVideoParser.isVkUrl("https://vksport.vk.com/video-123_456"))
        assertTrue(VkVideoParser.isVkUrl("https://vkclips.ru/clip-123_456"))
        assertTrue(VkVideoParser.isVkUrl("https://multiqr.ru/abc123"))
        assertTrue(VkVideoParser.isVkUrl("https://vk.cc/abc123"))
        assertTrue(OkVideoParser.isOkUrl("https://m.ok.ru/video/1234567890"))
        assertTrue(OkVideoParser.isOkUrl("https://www.ok.ru/live/1234567890"))
        assertTrue(UniversalVideoParser.isRutubeUrl("https://m.rutube.ru/video/abcdef123456/"))
        assertTrue(UniversalVideoParser.isRutubeUrl("https://www.rutube.ru/video/abcdef123456/"))
    }

    @Test
    fun testDirectMediaUrlParsingOffline() = runBlocking {
        val parsed = UniversalVideoParser.parse("https://example.com/hls/movie/master.m3u8")
        assertNotNull(parsed)
        assertEquals("https://example.com/hls/movie/master.m3u8", parsed?.streamUrl)
        assertEquals("Direct", parsed?.sourceName)
    }

    @Test
    fun testShizaHdNestedSaltDecoding() {
        val raw = "#2aHR0cHM6Ly9iZC5za/shiza/S2N4UlN0Gl6YWhkLnByby9hcGkvc/shiza/SUlOOEZBGx/sh/shiza/dWFKSVJsiza/YWY1UEZRheS8yM2Y0ODlhMWJlN2VjYTAzL3NyYy5tcDQ/aXRlbT0zNjk1MjAma2V5PTUzZDQ2ODIyOTI3YWM1MDE2YzFkODM5NCZ0PWF6aDJHUVNYZ/shiza/SVdkbjdxWpzeW5UeWc1MjR3dTdwaw=="
        val decoded = UnifiedWebVideoParser.decodePlayerJsEncodedFile(raw, "https://bd.shizahd.pro/iframe/23f489a1be7eca03")
        assertEquals(
            "https://bd.shizahd.pro/api/play/23f489a1be7eca03/src.mp4?item=369520&key=53d46822927ac5016c1d8394&t=azh2GQSXejsynTyg524wu7pk",
            decoded
        )
    }

    @Test
    fun testPrioritizeAndSanitizeHeadersAvoidsCollapsAdsAndOkCdn400() {
        val ordered = UnifiedWebVideoParser.prioritizePlayerUrls(
            listOf(
                "https://api.nextembed.ws/embed/movie/60888",
                "https://api.datavex.ws/embed/movie/60888?host=lordfilm.org",
                "https://kurolesya.link/balancer-api/iframe?movie_id=2229",
                "https://bd.shizahd.pro/iframe/23f489a1be7eca03"
            )
        )
        assertEquals("https://bd.shizahd.pro/iframe/23f489a1be7eca03", ordered[0])
        assertEquals("https://kurolesya.link/balancer-api/iframe?movie_id=2229", ordered[1])
        assertTrue(ordered[2].contains("nextembed") || ordered[2].contains("datavex"))

        val dirtyHeaders = mapOf(
            "User-Agent" to "TestUA",
            "Referer" to "https://lordserials.fan/",
            "Origin" to "https://lordserials.fan"
        )
        val okCdnHeaders = UnifiedWebVideoParser.sanitizePlaybackHeaders(
            "https://ok1-8.vkuser.net/video.m3u8?cmd=videoPlayerCdn",
            dirtyHeaders
        )
        assertEquals(mapOf("User-Agent" to "TestUA"), okCdnHeaders)
        assertEquals(
            mapOf("User-Agent" to "TestUA"),
            UnifiedWebVideoParser.sanitizePlaybackHeaders(
                "https://bd.shizahd.pro/api/play/abc/src.mp4?item=1",
                dirtyHeaders
            )
        )
        assertEquals(
            dirtyHeaders,
            UnifiedWebVideoParser.sanitizePlaybackHeaders(
                "https://kurolesya.link/content-router/r/123/video.m3u8",
                dirtyHeaders
            )
        )
    }

    @Test
    fun testCollapsAdProneDetection() {
        val collaps = com.santiago43rus.rupoop.parser.ParsedVideo(
            videoUrl = "https://lordfilm.top/184.html",
            streamUrl = "https://cdnr.interkh.com/master.m3u8",
            title = "Король Талсы",
            sourceName = "Collaps"
        )
        val cvh = com.santiago43rus.rupoop.parser.ParsedVideo(
            videoUrl = "https://lordserials.bz/6315.html",
            streamUrl = "https://ok1-21.vkuser.net/video.m3u8",
            title = "Король Талсы",
            sourceName = "CdnVideoHub"
        )
        assertTrue(UnifiedWebVideoParser.isCollapsAdProne(collaps))
        assertFalse(UnifiedWebVideoParser.isCollapsAdProne(cvh))
        assertEquals("Король Талсы", UnifiedWebVideoParser.cleanTitle("Король Талсы смотреть на ЛордФильм"))
        assertEquals("Интерстеллар (2014)", UnifiedWebVideoParser.cleanTitle("Интерстеллар (2014) смотреть онлайн"))
    }

    @Test
    fun testAgeRestrictionDetection() {
        val ageHtml = """{"error":"adult_content","message":"Видео для взрослых 18+","is_adult":true}"""
        assertTrue(VkVideoParser.isAgeRestrictedPayload(ageHtml))
        val normalHtml = """{"md_title":"Обычное видео","hls":"https://example.com/a.m3u8"}"""
        assertFalse(VkVideoParser.isAgeRestrictedPayload(normalHtml))
    }
}