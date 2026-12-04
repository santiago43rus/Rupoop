package com.santiago43rus.rupoop.util

import com.santiago43rus.rupoop.data.Playlist
import com.santiago43rus.rupoop.data.SearchResult

enum class PlaylistSortMode(val label: String) {
    TITLE_ASC("По названию (А → Я)"),
    TITLE_DESC("По названию (Я → А)"),
    DATE_ASC("Сначала старые"),
    DATE_DESC("Сначала новые"),
    REVERSE("Обратный порядок")
}

object PlaylistSorter {

    private val chunkPattern = Regex("""(\d+|\D+)""")

    /**
     * Сравнивает строки в естественном порядке: числа сравниваются как числа,
     * чтобы «Часть 2» шла перед «Часть 10» и «#2» перед «#10».
     */
    fun compareNatural(a: String, b: String): Int {
        val chunksA = chunkPattern.findAll(a.trim()).map { it.value }.toList()
        val chunksB = chunkPattern.findAll(b.trim()).map { it.value }.toList()
        val count = minOf(chunksA.size, chunksB.size)

        for (i in 0 until count) {
            val partA = chunksA[i]
            val partB = chunksB[i]
            val isNumA = partA.all { it.isDigit() }
            val isNumB = partB.all { it.isDigit() }
            val cmp = if (isNumA && isNumB) {
                val numCmp = partA.trimStart('0').length.compareTo(partB.trimStart('0').length)
                if (numCmp != 0) numCmp
                else partA.trimStart('0').compareTo(partB.trimStart('0'))
                    .takeIf { it != 0 } ?: partA.length.compareTo(partB.length)
            } else {
                partA.lowercase().compareTo(partB.lowercase())
            }
            if (cmp != 0) return cmp
        }
        return chunksA.size.compareTo(chunksB.size)
    }

    fun sortVideos(videos: List<SearchResult>, mode: PlaylistSortMode): List<SearchResult> {
        return when (mode) {
            PlaylistSortMode.TITLE_ASC -> videos.sortedWith { x, y -> compareNatural(x.title, y.title) }
            PlaylistSortMode.TITLE_DESC -> videos.sortedWith { x, y -> compareNatural(y.title, x.title) }
            PlaylistSortMode.DATE_ASC -> videos.sortedWith(
                compareBy<SearchResult> { it.publicationTs ?: it.createdTs ?: "" }
                    .thenComparator { x, y -> compareNatural(x.title, y.title) }
            )
            PlaylistSortMode.DATE_DESC -> videos.sortedWith(
                compareByDescending<SearchResult> { it.publicationTs ?: it.createdTs ?: "" }
                    .thenComparator { x, y -> compareNatural(x.title, y.title) }
            )
            PlaylistSortMode.REVERSE -> videos.reversed()
        }
    }

    fun <T> moveItem(list: List<T>, fromIndex: Int, toIndex: Int): List<T> {
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return list
        val mutable = list.toMutableList()
        val item = mutable.removeAt(fromIndex)
        mutable.add(toIndex, item)
        return mutable
    }

    fun formatShareText(playlist: Playlist): String {
        val sb = StringBuilder()
        sb.append("Плейлист: ").append(playlist.name)
        if (!playlist.sourceUrl.isNullOrBlank()) {
            sb.append("\n").append(playlist.sourceUrl)
        }
        if (playlist.videos.isNotEmpty()) {
            sb.append("\n\nВидео (").append(playlist.videos.size).append("):")
            playlist.videos.take(50).forEachIndexed { index, video ->
                sb.append("\n").append(index + 1).append(". ").append(video.title)
                sb.append(" — ").append(video.videoUrl)
            }
            if (playlist.videos.size > 50) {
                sb.append("\n... и ещё ").append(playlist.videos.size - 50)
            }
        }
        return sb.toString()
    }
}
