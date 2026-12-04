package com.santiago43rus.rupoop

import com.santiago43rus.rupoop.data.SearchSource
import com.santiago43rus.rupoop.network.LordfilmSearchEngine
import com.santiago43rus.rupoop.network.OkSearchEngine
import com.santiago43rus.rupoop.network.RetrofitClient
import com.santiago43rus.rupoop.network.VkSearchEngine
import kotlinx.serialization.json.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.*
import org.junit.Test
import java.net.URLEncoder
import java.util.regex.Pattern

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
    fun testLiveVkSearch() = runBlocking {
        val results = VkSearchEngine.search("майнкрафт")
        println("VK results: ${results.size}")
        results.take(3).forEach { println("VK: ${it.title} -> ${it.videoUrl}") }
        assertTrue("VK search should return items", results.isNotEmpty())
    }

    @Test
    fun testLiveOkSearch() = runBlocking {
        val queries = listOf("ведьмак", "майнкрафт", "фильмы")
        for (q in queries) {
            val results = OkSearchEngine.search(q)
            println("OK results for '$q': ${results.size}")
            results.take(2).forEach {
                println("OK: ${it.title} (${it.duration}s) -> ${it.videoUrl}")
            }
            assertTrue("OK search for '$q' should return items", results.isNotEmpty())
        }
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
    fun testInspectLordfilmNotFound() = runBlocking {
        val results = LordfilmSearchEngine.search("qwertyuiopasdfghjklzxcvbnm123456789")
        assertTrue("Lordfilm must return empty list for nonexistent query", results.isEmpty())
    }

    @Test
    fun testVkMetadataParsed() = runBlocking {
        val results = VkSearchEngine.search("майнкрафт")
        assertTrue(results.isNotEmpty())
        val first = results.first()
        println("VK first: title=${first.title}, hits=${first.hits}, date=${first.publicationTs}, avatar=${first.author?.avatarUrl}")
        assertNotNull(first.author?.avatarUrl)
        assertTrue(first.author?.avatarUrl?.startsWith("http") == true)
        assertNotNull(first.hits)
        assertTrue((first.hits ?: 0) > 0)
        assertNotNull(first.publicationTs)
    }

    @Test
    fun testOkMetadataParsed() = runBlocking {
        val results = OkSearchEngine.search("майнкрафт")
        assertTrue(results.isNotEmpty())
        val first = results.first()
        println("OK first: title=${first.title}, hits=${first.hits}, date=${first.publicationTs}, avatar=${first.author?.avatarUrl}")
        assertNotNull(first.hits)
        assertNotNull(first.publicationTs)
        assertNotNull(first.author?.avatarUrl)
    }

    @Test
    fun testAuthorVideosFilteringVk() = runBlocking {
        val testAuthor = "Kuplinov"
        val videos = VkSearchEngine.getAuthorVideos(testAuthor)
        println("VK Author '$testAuthor' videos: ${videos.size}")
        assertTrue("VK Author search should return results", videos.isNotEmpty())
        videos.take(5).forEach {
            println("VK item: [${it.author?.name}] ${it.title}")
            val match = it.author?.name?.contains(testAuthor, ignoreCase = true) == true ||
                    testAuthor.contains(it.author?.name ?: "", ignoreCase = true)
            assertTrue("Video should match requested author", match)
        }
    }

    @Test
    fun testAuthorVideosFilteringOk() = runBlocking {
        val testAuthor = "Фильмы"
        val videos = OkSearchEngine.getAuthorVideos(testAuthor)
        println("OK Author '$testAuthor' videos: ${videos.size}")
        assertTrue("OK Author search should return results", videos.isNotEmpty())
        videos.take(5).forEach {
            println("OK item: [${it.author?.name}] ${it.title} | Avatar: ${it.author?.avatarUrl}")
            val match = it.author?.name?.contains(testAuthor, ignoreCase = true) == true ||
                    testAuthor.contains(it.author?.name ?: "", ignoreCase = true)
            assertTrue("Video should match requested author", match)
        }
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
    fun testLiveLordfilmQueries() = runBlocking {
        val queries = listOf("Полдень", "сериал полдень", "Человек паук", "Король Талсы", "Девочка козочка")
        for (q in queries) {
            val results = LordfilmSearchEngine.search(q)
            println("Lordfilm '$q': ${results.size} results -> ${results.take(3).map { "${it.title} [${it.videoUrl}]" }}")
            assertTrue("Lordfilm search for '$q' should return results", results.isNotEmpty())
        }
    }
}
