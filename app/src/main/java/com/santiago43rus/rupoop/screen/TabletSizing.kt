package com.santiago43rus.rupoop.screen

internal fun legacyColumns(width: Int) = when {
    width >= 900 -> 3
    width >= 600 -> 2
    else -> 1
}

internal data class TabletLayout(val contentWidth: Int) {
    // Allow for 12 dp outer padding and 16 dp gaps between cards.
    val columns = ((contentWidth - 8) / 264).coerceIn(2, 5)
    val splitSettings = contentWidth >= 700

    companion object {
        const val RAIL = 96

        fun forWindow(smallestWidth: Int, width: Int): TabletLayout? =
            if (smallestWidth >= 600 && width >= 600) TabletLayout(width - RAIL) else null
    }
}
