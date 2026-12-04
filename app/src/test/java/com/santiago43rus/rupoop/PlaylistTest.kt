package com.santiago43rus.rupoop

import com.santiago43rus.rupoop.data.ChannelPlaylistsResponse
import com.santiago43rus.rupoop.data.Playlist
import com.santiago43rus.rupoop.data.PlaylistVideosResponse
import com.santiago43rus.rupoop.data.SearchResult
import com.santiago43rus.rupoop.data.UserRegistry
import com.santiago43rus.rupoop.lan.RegistryKeys
import com.santiago43rus.rupoop.lan.RegistryMerge
import com.santiago43rus.rupoop.network.RetrofitClient
import com.santiago43rus.rupoop.player.computeFillScale
import com.santiago43rus.rupoop.player.computeIsZoomedPastBorderless
import com.santiago43rus.rupoop.util.PlaylistSortMode
import com.santiago43rus.rupoop.util.PlaylistSorter
import org.junit.Assert.*
import org.junit.Test

class PlaylistTest {

    private fun video(
        id: Int,
        title: String,
        pubTs: String? = null,
        createdTs: String? = null
    ) = SearchResult(
        videoUrl = "https://rutube.ru/video/v$id/",
        title = title,
        publicationTs = pubTs,
        createdTs = createdTs
    )

    @Test
    fun testNaturalSortingHandlesPartNumbers() {
        val v10 = video(10, "Прохождение Часть 10")
        val v2 = video(2, "Прохождение Часть 2")
        val v1 = video(1, "Прохождение Часть 1")
        val v20 = video(20, "Прохождение часть 20")

        val sortedAsc = PlaylistSorter.sortVideos(listOf(v10, v2, v20, v1), PlaylistSortMode.TITLE_ASC)
        assertEquals(listOf(v1, v2, v10, v20), sortedAsc)

        val sortedDesc = PlaylistSorter.sortVideos(listOf(v1, v2, v10, v20), PlaylistSortMode.TITLE_DESC)
        assertEquals(listOf(v20, v10, v2, v1), sortedDesc)
    }

    @Test
    fun testDateAndReverseSorting() {
        val old = video(1, "Старое", pubTs = "2023-01-10T10:00:00")
        val mid = video(2, "Среднее", pubTs = "2024-05-01T12:00:00")
        val newest = video(3, "Новое", createdTs = "2025-02-01T09:00:00")

        assertEquals(
            listOf(old, mid, newest),
            PlaylistSorter.sortVideos(listOf(newest, old, mid), PlaylistSortMode.DATE_ASC)
        )
        assertEquals(
            listOf(newest, mid, old),
            PlaylistSorter.sortVideos(listOf(old, newest, mid), PlaylistSortMode.DATE_DESC)
        )
        assertEquals(
            listOf(newest, mid, old),
            PlaylistSorter.sortVideos(listOf(old, mid, newest), PlaylistSortMode.REVERSE)
        )
    }

    @Test
    fun testMoveItemAndBounds() {
        val list = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), PlaylistSorter.moveItem(list, 0, 2))
        assertEquals(listOf("a", "d", "b", "c"), PlaylistSorter.moveItem(list, 3, 1))
        assertEquals(list, PlaylistSorter.moveItem(list, 1, 1))
        assertEquals(list, PlaylistSorter.moveItem(list, -1, 2))
        assertEquals(list, PlaylistSorter.moveItem(list, 1, 99))
    }

    @Test
    fun testFormatShareText() {
        val videos = (1..52).map { video(it, "Видео $it") }
        val playlist = Playlist(
            id = "1",
            name = "Избранное",
            videos = videos,
            sourceUrl = "https://rutube.ru/plst/123/"
        )
        val text = PlaylistSorter.formatShareText(playlist)
        assertTrue(text.contains("Плейлист: Избранное"))
        assertTrue(text.contains("https://rutube.ru/plst/123/"))
        assertTrue(text.contains("Видео (52):"))
        assertTrue(text.contains("50. Видео 50"))
        assertFalse(text.contains("51. Видео 51"))
        assertTrue(text.contains("... и ещё 2"))
    }

    @Test
    fun testRegistryMergePreservesPlaylistOrderAndSourceUrl() {
        val v1 = video(1, "Часть 1")
        val v2 = video(2, "Часть 2")
        val v3 = video(3, "Часть 3")

        val baseTime = 1_000_000L
        var regA = UserRegistry(
            playlists = listOf(
                Playlist(
                    id = "10",
                    name = "Сериал",
                    videos = listOf(v1, v2),
                    sourceUrl = "https://rutube.ru/plst/99/",
                    orderUpdatedAt = baseTime
                )
            ),
            lastSynced = baseTime
        )
        regA = RegistryKeys.migrateAddedAt(regA)

        // Устройство B отсортировало плейлист позже и добавило v3
        val laterTime = baseTime + 5_000L
        var regB = UserRegistry(
            playlists = listOf(
                Playlist(
                    id = "10",
                    name = "Сериал",
                    videos = listOf(v2, v1, v3),
                    sourceUrl = "https://rutube.ru/plst/99/",
                    orderUpdatedAt = laterTime
                )
            ),
            lastSynced = laterTime
        )
        regB = RegistryKeys.migrateAddedAt(regB)

        val mergedAB = RegistryMerge.merge(regA, regB, laterTime + 100)
        val mergedBA = RegistryMerge.merge(regB, regA, laterTime + 100)

        assertEquals(1, mergedAB.playlists.size)
        val pl = mergedAB.playlists.single()
        assertEquals(listOf(v2, v1, v3), pl.videos)
        assertEquals("https://rutube.ru/plst/99/", pl.sourceUrl)
        assertEquals(laterTime, pl.orderUpdatedAt)
        assertEquals(pl.videos, mergedBA.playlists.single().videos)
    }

    @Test
    fun testChannelPlaylistsApiJsonDeserialization() {
        val jsonStr = """
            {
              "has_next": true,
              "results": [
                {
                  "id": 456789,
                  "title": "Прохождение",
                  "videos_count": 12,
                  "thumbnail_url": "https://pic.rutubelist.ru/pl.jpg",
                  "is_hidden": false
                }
              ]
            }
        """.trimIndent()
        val parsed = RetrofitClient.json.decodeFromString<ChannelPlaylistsResponse>(jsonStr)
        assertTrue(parsed.hasNext)
        assertEquals(1, parsed.results.size)
        assertEquals(456789L, parsed.results[0].id)
        assertEquals("Прохождение", parsed.results[0].title)
        assertEquals(12, parsed.results[0].videosCount)

        val videosJson = """
            {
              "has_next": false,
              "results": [
                {
                  "video_url": "https://rutube.ru/video/abc/",
                  "title": "Серия 1",
                  "duration": 600
                }
              ]
            }
        """.trimIndent()
        val parsedVideos = RetrofitClient.json.decodeFromString<PlaylistVideosResponse>(videosJson)
        assertFalse(parsedVideos.hasNext)
        assertEquals(1, parsedVideos.results.size)
        assertEquals("Серия 1", parsedVideos.results[0].title)
    }

    @Test
    fun testBorderlessFillScaleNotConsideredZoomedPastBorderless() {
        // Широкий экран 20:9 (как Tecno Pova 6 Neo / Samsung с вырезом) и видео 16:9
        val width = 2460f
        val height = 1080f
        val videoAspect = 16f / 9f

        val fillScale = computeFillScale(width, height, videoAspect)
        assertTrue(fillScale > 1.2f)
        // В режиме "Без полей" zoomScale == fillScale -> isZoomed должен быть false,
        // чтобы одиночный тап гарантированно открывал/скрывал меню плеера
        assertFalse(computeIsZoomedPastBorderless(fillScale, width, height, videoAspect))
        // Сверх-зум > 103% от fillScale -> уже считается свободным зумом (включает панорамирование)
        assertTrue(computeIsZoomedPastBorderless(fillScale * 1.10f, width, height, videoAspect))
    }
}
