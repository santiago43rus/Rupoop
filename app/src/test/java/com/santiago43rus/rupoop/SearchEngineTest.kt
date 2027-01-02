package com.santiago43rus.rupoop

import com.santiago43rus.rupoop.data.SearchSource
import com.santiago43rus.rupoop.network.LordfilmSearchEngine
import com.santiago43rus.rupoop.network.OkSearchEngine
import com.santiago43rus.rupoop.network.VkSearchEngine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class SearchEngineTest {

    @Test
    fun testSearchSourcesEnum() {
        assertEquals(5, SearchSource.entries.size)
        assertEquals("Все", SearchSource.ALL.displayName)
        assertEquals("Rutube", SearchSource.RUTUBE.displayName)
        assertEquals("ВКонтакте", SearchSource.VK.displayName)
        assertEquals("Одноклассники", SearchSource.OK.displayName)
        assertEquals("Lordfilm", SearchSource.LORDFILM.displayName)
    }

    @Test
    fun testEmptyQueryHandling() = runBlocking {
        assertTrue(VkSearchEngine.search("").isEmpty())
        assertTrue(OkSearchEngine.search("").isEmpty())
        assertTrue(LordfilmSearchEngine.search("").isEmpty())
    }

    @Test
    fun testMockVkSearchAndMetadataParsing() {
        val mockBody = """
            <!--{"payload":[0,["","",{
                "list":[
                    [-123456, 789012, "https:\/\/sun9-1.userapi.com\/thumb.jpg", "Майнкрафт выживание 1 серия", "", "12:34", "", "", "<a href=\"\/kuplinov\">Kuplinov<\/a>", 1700000000, 15432, "", "", "", "", "", "", "", "", 754, "", "", "", "", "", "", "", "", "", "", "", "", "", "", "", "https:\/\/sun9-2.userapi.com\/ava.jpg?ava=1"]
                ]
            }]]}
        """.trimIndent()

        val results = VkSearchEngine.parseAlVideoResponse(mockBody)
        assertEquals(1, results.size)
        val first = results.first()
        assertEquals("Майнкрафт выживание 1 серия", first.title)
        assertEquals("https://vk.com/video-123456_789012", first.videoUrl)
        assertEquals("Kuplinov", first.author?.name)
        assertEquals("VK", first.author?.platform)
        assertEquals("https://sun9-2.userapi.com/ava.jpg?ava=1", first.author?.avatarUrl)
        assertEquals(15432, first.hits)
        assertEquals(754, first.duration)
        assertNotNull(first.publicationTs)
    }

    @Test
    fun testMockOkSearchAndMetadataParsing() {
        val mockHtml = """
            <!DOCTYPE html>
            <html>
            <body>
                <video-search-result data-props="{&quot;videos&quot;:{&quot;list&quot;:[{&quot;movie&quot;:{&quot;id&quot;:&quot;9876543210&quot;,&quot;title&quot;:&quot;Ведьмак 1 сезон 1 серия&quot;,&quot;thumbnail&quot;:{&quot;big&quot;:&quot;https://i.okcdn.ru/thumb.jpg&quot;},&quot;duration&quot;:3600000,&quot;totalViews&quot;:42000,&quot;createdMs&quot;:1700000000000},&quot;owner&quot;:{&quot;group&quot;:{&quot;name&quot;:&quot;Фильмы&quot;,&quot;picAvatar&quot;:&quot;//i.okcdn.ru/avatar.jpg&quot;}}}]}}">
                </video-search-result>
            </body>
            </html>
        """.trimIndent()

        val results = OkSearchEngine.parseSearchHtml(mockHtml)
        assertEquals(1, results.size)
        val first = results.first()
        assertEquals("Ведьмак 1 сезон 1 серия", first.title)
        assertEquals("https://ok.ru/video/9876543210", first.videoUrl)
        assertEquals(3600, first.duration)
        assertEquals(42000, first.hits)
        assertNotNull(first.publicationTs)
        assertEquals("Фильмы", first.author?.name)
        assertEquals("OK", first.author?.platform)
        assertEquals("https://i.okcdn.ru/avatar.jpg", first.author?.avatarUrl)
    }

    @Test
    fun testMockOkFallbackRegexParsing() {
        val fallbackHtml = """
            <html><body>
            <div data-movie-id="11223344">
                <img data-poster-src="https://i.okcdn.ru/p.jpg" alt="Сваты 7 сезон 1 серия" />
                <div class="video-card_duration">45:10</div>
            </div>
            </body></html>
        """.trimIndent()

        val results = OkSearchEngine.parseSearchHtml(fallbackHtml)
        assertEquals(1, results.size)
        assertEquals("Сваты 7 сезон 1 серия", results[0].title)
        assertEquals("https://ok.ru/video/11223344", results[0].videoUrl)
        assertEquals(45 * 60 + 10, results[0].duration)
    }

    @Test
    fun testMockLordfilmSearchParsing() {
        val mockHtml = """
            <!DOCTYPE html>
            <html>
            <body>
                <div class="item expand-link">
                    <img src="https://example.com/poster.jpg" alt="Интерстеллар (2014)">
                    <a class="item__title" href="/469-interstellar-interstellar-2014.html">Интерстеллар</a>
                    <span class="news-cat">Фильмы</span>
                </div>
                <div class="th-item">
                    <a class="th-in" href="/zarubezhnye-serialy/618-vedmak.html">
                        <img src="/uploads/posts/witcher.jpg" alt="Ведьмак 1 сезон">
                    </a>
                </div>
            </body>
            </html>
        """.trimIndent()

        val parsed = LordfilmSearchEngine.parseCardsFromHtml(mockHtml, "https://lordfilm.top")
        assertEquals(2, parsed.size)
        assertEquals("Интерстеллар (2014)", parsed[0].title)
        assertEquals("https://lordfilm.top/469-interstellar-interstellar-2014.html", parsed[0].videoUrl)
        assertEquals("Lordfilm", parsed[0].author?.name)
        assertEquals("LORDFILM", parsed[0].author?.platform)

        assertEquals("Ведьмак 1 сезон", parsed[1].title)
        assertEquals("https://lordfilm.top/zarubezhnye-serialy/618-vedmak.html", parsed[1].videoUrl)
    }

    @Test
    fun testLordfilmEmptyHtmlParsing() {
        val emptyHtml = "<html><body><div class=\"no-results\">Ничего не найдено</div></body></html>"
        val results = LordfilmSearchEngine.parseCardsFromHtml(emptyHtml, "https://lordfilm.top")
        assertTrue("Lordfilm must return empty list for empty results page", results.isEmpty())
    }

    @Test
    fun testLordfilmMovieAndFastSearchParsing() {
        val movieHtml = """
            <div class="item expand-link">
                <div class="item__img">
                    <img alt="Полдень (2026)" data-src="/uploads/posts/high-noon.jpg" src="data:image/gif;base64,R0lGODlhAQABAIAAAAAAAP///ywAAAAAAQABAAACAUwAOw==">
                </div>
                <a class="item__title" href="/film/high-noon-47966/">Полдень</a>
            </div>
        """.trimIndent()

        val parsedMovie = LordfilmSearchEngine.parseCardsFromHtml(movieHtml, "https://lordfilm.movie")
        assertEquals(1, parsedMovie.size)
        assertEquals("Полдень (2026)", parsedMovie[0].title)
        assertEquals("https://lordfilm.movie/film/high-noon-47966/", parsedMovie[0].videoUrl)
        assertEquals("https://lordfilm.movie/uploads/posts/high-noon.jpg", parsedMovie[0].thumbnailUrl)

        val fastSearchHtml = """
            <a class="fs-result" href="https://lordfilm.top/6348-devochka-kozochka-2026.html">
                <div class="fs-result__img"><img src="/uploads/posts/goat.jpg" alt="Девочка-Козочка"></div>
                <div class="fs-result__title">Девочка-Козочка (2026)</div>
            </a>
        """.trimIndent()

        val parsedFast = LordfilmSearchEngine.parseCardsFromHtml(fastSearchHtml, "https://lordfilm.top")
        assertEquals(1, parsedFast.size)
        assertEquals("Девочка-Козочка (2026)", parsedFast[0].title)
        assertEquals("https://lordfilm.top/6348-devochka-kozochka-2026.html", parsedFast[0].videoUrl)
        assertEquals("https://lordfilm.top/uploads/posts/goat.jpg", parsedFast[0].thumbnailUrl)
    }

    @Test
    fun testLordserialShowAndInfoParsingAndQueryCleanup() {
        assertEquals("полдень", LordfilmSearchEngine.cleanSearchQuery("сериал полдень 2026"))
        assertEquals("Король Талсы", LordfilmSearchEngine.cleanSearchQuery("Король Талсы смотреть онлайн"))

        val showHtml = """
            <a class="network__item d-flex fd-column has-overlay" href="https://lordserial.show/12299-habeas-corpus.html">
                <div class="top__img">
                    <img src="/images/w300/test.jpg" alt="Хабеас корпус (сериал, 2026)">
                    <div class="top__desc"><div class="top__title line-clamp">Хабеас корпус</div></div>
                </div>
            </a>
        """.trimIndent()
        val parsedShow = LordfilmSearchEngine.parseCardsFromHtml(showHtml, "https://lordserial.show")
        assertEquals(1, parsedShow.size)
        assertEquals("Хабеас корпус", parsedShow[0].title)
        assertEquals("https://lordserial.show/12299-habeas-corpus.html", parsedShow[0].videoUrl)
    }

    @Test
    fun testVkChannelVideosParsingAndOwnerIdExtraction() {
        val mockChannelBody = """
            {"payload":[0,[{"uploaded":{"list":[
                [-66746959,456245045,"https:\/\/sun1-24.userapi.com\/thumb1.jpg","Тестовое видео 1",16384,"30:10","","","<a href='https:\/\/vkvideo.ru\/@prohitec'>Pro Hi-Tech<\/a>",1798116571,4335,"",0,"",{},"","","","",1810,"\/video-66746959_456245045","","",0,"","","","","","",-1,"","","","","","","","https:\/\/vkvideo.ru\/@prohitec"],
                [-66746959,456245044,"https:\/\/sun1-24.userapi.com\/thumb2.jpg","Тестовое видео 2",16384,"10:00","","","<a href='https:\/\/vkvideo.ru\/@prohitec'>Pro Hi-Tech<\/a>",1798000000,1200,"",0,"",{},"","","","",600,"\/video-66746959_456245044","","",0,"","","","","","",-1,"","","","","","","","https:\/\/vkvideo.ru\/@prohitec"]
            ],"count":2,"total":2}}]]}
        """.trimIndent()

        val defaultAuthor = com.santiago43rus.rupoop.data.Author(
            id = -66746959L,
            name = "Pro Hi-Tech",
            avatarUrl = "https://sun9-2.userapi.com/ava.jpg?ava=1",
            platform = "VK",
            url = "https://vkvideo.ru/@prohitec"
        )
        val page = VkSearchEngine.parseChannelVideosResponse(mockChannelBody, offset = 0, defaultAuthor = defaultAuthor)
        assertEquals(2, page.videos.size)
        assertFalse(page.hasMore)
        assertEquals("https://vk.com/video-66746959_456245045", page.videos[0].videoUrl)
        assertEquals(-66746959L, page.videos[0].author?.id)
        assertEquals("Pro Hi-Tech", page.videos[0].author?.name)
        assertEquals("https://sun9-2.userapi.com/ava.jpg?ava=1", page.videos[0].author?.avatarUrl)
        assertEquals("https://vkvideo.ru/@prohitec", page.videos[0].author?.url)
        assertEquals(1810, page.videos[0].duration)
        assertEquals(4335, page.videos[0].hits)

        assertEquals(-12345L, VkSearchEngine.extractOwnerIdFromUrl("https://vk.com/club12345"))
        assertEquals(-67890L, VkSearchEngine.extractOwnerIdFromUrl("https://vk.com/public67890"))
        assertEquals(54321L, VkSearchEngine.extractOwnerIdFromUrl("https://vk.com/id54321"))
        assertEquals(-66746959L, VkSearchEngine.extractOwnerIdFromUrl("https://vk.com/video-66746959_456245045"))
    }

    @Test
    fun testOkSearchOwnerMetadataAndChannelCardParsing() {
        val searchHtml = """
            <html><body>
                <video-search-result data-props="{&quot;videos&quot;:{&quot;list&quot;:[{&quot;movie&quot;:{&quot;id&quot;:&quot;18473582856896&quot;,&quot;title&quot;:&quot;Новости дня&quot;,&quot;thumbnail&quot;:{&quot;big&quot;:&quot;https://iv.okcdn.ru/t.jpg&quot;},&quot;duration&quot;:60000,&quot;totalViews&quot;:1014,&quot;createdMs&quot;:1700000000000},&quot;owner&quot;:{&quot;group&quot;:{&quot;uid&quot;:&quot;50657161838784&quot;,&quot;href&quot;:&quot;/kpru&quot;,&quot;name&quot;:&quot;Комсомольская правда&quot;,&quot;imageUrl&quot;:&quot;https://vki999.okcdn.ru/i?r=abc&quot;},&quot;url&quot;:&quot;/kpru/video/all&quot;}}]}}">
                </video-search-result>
            </body></html>
        """.trimIndent()
        val searchResults = OkSearchEngine.parseSearchHtml(searchHtml)
        assertEquals(1, searchResults.size)
        assertEquals(50657161838784L, searchResults[0].author?.id)
        assertEquals("https://vki999.okcdn.ru/i?r=abc", searchResults[0].author?.avatarUrl)
        assertEquals("https://ok.ru/kpru/video/all", searchResults[0].author?.url)

        val channelHtml = """
            <div data-url="/dk?cmd=AltGroupVideoMoviesPagingBlock&amp;st.cmd=altGroupVideoAll&amp;st.groupId=50657161838784" data-module="Loader" data-last-element="1798529405960">
                <div class="video-card">
                    <div data-movie-id="18473582856896" data-options="{&quot;poster&quot;:&quot;https://iv.okcdn.ru/i?r=p1\u0026fn=external_8&quot;}">
                        <img src="https://iv.okcdn.ru/i?r=p1&amp;fn=external_8" alt="Первое видео канала" class="vid-card_img">
                        <div class="vid-card_duration">01:00</div>
                    </div>
                    <div class="video-card_n-w">
                        <a class="video-card_n ellip" href="#" title="Первое видео канала">Первое видео канала</a>
                        <div class="video-card_info"><span class="video-card_info_i">1&nbsp;014&nbsp;просмотров</span></div>
                    </div>
                </div>
                <div class="video-card">
                    <div data-movie-id="18464977324736" data-options="{&quot;poster&quot;:&quot;https://iv.okcdn.ru/i?r=p2\u0026fn=external_8&quot;}">
                        <img src="https://iv.okcdn.ru/i?r=p2&amp;fn=external_8" alt="Второе видео канала" class="vid-card_img">
                        <div class="vid-card_duration">02:52</div>
                    </div>
                    <div class="video-card_n-w">
                        <a class="video-card_n ellip" href="#" title="Второе видео канала">Второе видео канала</a>
                        <div class="video-card_info"><span class="video-card_info_i">58&nbsp;945&nbsp;просмотров</span></div>
                    </div>
                </div>
            </div>
        """.trimIndent()

        val (groupId, lastElem) = OkSearchEngine.extractPagingMeta(channelHtml)
        assertEquals("50657161838784", groupId)
        assertEquals("1798529405960", lastElem)

        val defaultAuthor = com.santiago43rus.rupoop.data.Author(
            id = 50657161838784L,
            name = "Комсомольская правда",
            avatarUrl = "https://vki999.okcdn.ru/i?r=abc",
            platform = "OK",
            url = "https://ok.ru/kpru/video/all"
        )
        val cards = OkSearchEngine.parseChannelVideoCards(channelHtml, defaultAuthor)
        assertEquals(2, cards.size)
        assertEquals("https://ok.ru/video/18473582856896", cards[0].videoUrl)
        assertEquals("Первое видео канала", cards[0].title)
        assertEquals("https://iv.okcdn.ru/i?r=p1&fn=external_8", cards[0].thumbnailUrl)
        assertEquals(60, cards[0].duration)
        assertEquals(1014, cards[0].hits)
        assertEquals("https://vki999.okcdn.ru/i?r=abc", cards[0].author?.avatarUrl)
        assertEquals("https://ok.ru/video/18464977324736", cards[1].videoUrl)
        assertEquals(172, cards[1].duration)
        assertEquals(58945, cards[1].hits)
    }

    @Test
    fun testVkObjectItemAndLiveVsRecordDetection() {
        val mockBody = """
            {"payload":[0,[2,"hash",{
                "list":[
                    {"0":-43618728,"1":456366493,"2":"https:\/\/sun9-1.userapi.com\/t1.jpg","3":"Запись эфира новостей","4":540672,"5":"1:00:05","8":"<a href='https:\/\/vkvideo.ru\/@tv360'>TV360<\/a>","9":1798560904,"10":2335,"19":3605,"20":"https:\/\/vkvideo.ru\/live-43618728_456366493","35":"https:\/\/sun9-2.userapi.com\/ava.jpg","39":"https:\/\/vkvideo.ru\/@tv360","46":"https:\/\/vkvideo.ru\/live-43618728_456366493"},
                    [-111222,333444,"https:\/\/sun9-1.userapi.com\/t2.jpg","Активный стрим",540672,"","" ,"","<a href='https:\/\/vkvideo.ru\/@streamer'>Streamer<\/a>",1798561000,500,"",0,"",{},"","","","",0,"https:\/\/vkvideo.ru\/live-111222_333444","","","","","","","","","","","","","","","https:\/\/sun9-3.userapi.com\/ava2.jpg","","","","https:\/\/vkvideo.ru\/@streamer","","","","","","","https:\/\/vkvideo.ru\/live-111222_333444"]
                ]
            }]]}
        """.trimIndent()

        val results = VkSearchEngine.parseAlVideoResponse(mockBody)
        assertEquals(2, results.size)

        val record = results[0]
        assertFalse(record.isActiveLiveStream)
        assertTrue(record.isStreamRecord)
        assertEquals(3605, record.duration)
        assertEquals("https://vkvideo.ru/live-43618728_456366493", record.videoUrl)

        val live = results[1]
        assertTrue(live.isActiveLiveStream)
        assertFalse(live.isStreamRecord)
        assertEquals(0, live.duration)

        val channels = VkSearchEngine.extractChannelsFromResults(results, "streamer")
        assertTrue(channels.isNotEmpty())
        assertEquals("Streamer", channels.first().name)
    }

    @Test
    fun testRegularVideoWithLiveInTitleNotMarkedLive() {
        val regular = com.santiago43rus.rupoop.data.SearchResult(
            videoUrl = "https://rutube.ru/video/abc123/",
            title = "Live concert 2026",
            duration = null,
            isLivestream = false,
            isOnAir = false
        )
        assertFalse(regular.isActiveLiveStream)
        assertFalse(regular.isStreamRecord)

        val rutubeBroadcast = com.santiago43rus.rupoop.data.SearchResult(
            videoUrl = "https://rutube.ru/video/live123/",
            title = "Прямой эфир НТВ",
            duration = 0,
            isLivestream = true,
            isOnAir = true,
            streamType = "broadcast"
        )
        assertTrue(rutubeBroadcast.isActiveLiveStream)
        assertFalse(rutubeBroadcast.isStreamRecord)

        val rutubeRecord = com.santiago43rus.rupoop.data.SearchResult(
            videoUrl = "https://rutube.ru/video/rec123/",
            title = "Запись стрима",
            duration = 7200,
            isLivestream = true,
            isOnAir = false,
            streamType = "record"
        )
        assertFalse(rutubeRecord.isActiveLiveStream)
        assertTrue(rutubeRecord.isStreamRecord)
    }

    @Test
    fun testVkLiveVideoApiAndHtmlParsing() {
        assertEquals("malcevivan", com.santiago43rus.rupoop.parser.VkVideoParser.extractVkLiveBlogSlug("https://live.vkvideo.ru/malcevivan"))
        assertNull(com.santiago43rus.rupoop.parser.VkVideoParser.extractVkLiveBlogSlug("https://live.vkvideo.ru/search?q=gta"))

        val apiJson = """
            {"isOnline":true,"title":"Тестовый стрим","previewUrl":"https://images.live.vkvideo.ru/p.jpg","count":{"viewers":4184},"owner":{"displayName":"Maltsev","avatarUrl":"https://images.live.vkvideo.ru/a.jpg"},"data":[{"playerUrls":[{"type":"live_hls","url":"https://vsd216.okcdn.ru/hls/123.m3u8"},{"type":"live_dash","url":"https://vsd216.okcdn.ru/dash/123/stream.manifest"}]}]}
        """.trimIndent()
        val parsed = com.santiago43rus.rupoop.parser.VkVideoParser.parseVkLiveApiResponse(
            apiJson,
            "malcevivan",
            "https://live.vkvideo.ru/malcevivan"
        )
        assertNotNull(parsed)
        assertEquals("https://vsd216.okcdn.ru/hls/123.m3u8", parsed?.streamUrl)
        assertEquals("Тестовый стрим", parsed?.title)
        assertEquals("Maltsev", parsed?.authorName)
        assertEquals(4184, parsed?.viewsCount)
        assertEquals("VK", parsed?.sourceName)
    }

    @Test
    fun testVkVideoLiveSsrHtmlParsingIgnoresCategoryTitle() {
        val ssrHtml = """
            "data":{"blogUrls":["channel33576574"],"data":{"channel33576574":{"sl_639995":{"count":{"views":23148,"likes":0,"viewers":6122},"category":{"type":"game","title":"Counter-Strike 2","id":"cat1"},"previewUrl":"https://images.live.vkvideo.ru/image/prev1.jpg","title":"CS2 BLAST Premier Bounty Season 1","embedUrl":"https://live.vkvideo.ru/app/embed/channel33576574","isPublic":true,"isOnline":true,"blogUrl":"channel33576574","user":{"name":"BetBoom Esports","displayName":"BetBoom Esports","avatarUrl":"https://images.live.vkvideo.ru/user/33576574/avatar"}}}}}
        """.trimIndent()
        val streams = VkSearchEngine.parseVkVideoLiveHtml(ssrHtml, "")
        assertEquals(1, streams.size)
        val s = streams[0]
        assertEquals("https://live.vkvideo.ru/channel33576574", s.videoUrl)
        assertEquals("CS2 BLAST Premier Bounty Season 1", s.title)
        assertEquals("BetBoom Esports", s.author?.name)
        assertEquals("https://images.live.vkvideo.ru/image/prev1.jpg", s.thumbnailUrl)
        assertEquals(6122, s.hits)
        assertTrue(s.isActiveLiveStream)
    }

    @Test
    fun testRutubeShortsParsingAndIdExtraction() {
        assertEquals(
            "eb2853e03c961fa64efa901e6ad36d3c",
            com.santiago43rus.rupoop.parser.UniversalVideoParser.extractRutubeId(
                "https://rutube.ru/shorts/eb2853e03c961fa64efa901e6ad36d3c/"
            )
        )
        val sampleJson = """
            {"batch_type":0,"next":"https://rutube.ru/pangolin/api/web/shorts/lenta/?is_next=true&page=2&limit=20","results":[{"id":"eb2853e03c961fa64efa901e6ad36d3c","hits":118775,"origin_type":"rshorts","publication_ts":"2026-10-25T16:01:13","title":"Тестовый шортс","thumbnail_url":"https://pic.rtbcdn.ru/video/test.jpg","author":{"id":81745206,"name":"Дион","avatar_url":"https://pic.rtbcdn.ru/user/ava.jpg"},"duration":38,"video_url":"https://rutube.ru/video/eb2853e03c961fa64efa901e6ad36d3c/"}]}
        """.trimIndent()
        val parsed = com.santiago43rus.rupoop.network.RetrofitClient.json.decodeFromString<com.santiago43rus.rupoop.data.RutubeShortsResponse>(sampleJson)
        assertEquals(1, parsed.results.size)
        assertNotNull(parsed.next)
        assertEquals("Тестовый шортс", parsed.results[0].title)
        assertEquals(38, parsed.results[0].duration)
        assertEquals(118775, parsed.results[0].hits)
    }
}
