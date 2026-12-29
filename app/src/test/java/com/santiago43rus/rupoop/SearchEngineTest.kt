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
}
