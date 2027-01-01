package com.santiago43rus.rupoop.screen

import org.junit.Assert.*
import org.junit.Test

class TabletSizingTest {
    @Test fun landscapePhonesStayOnOriginalLayout() {
        for (width in listOf(360, 599, 600, 899, 900, 1080)) {
            assertNull(TabletLayout.forWindow(360, width))
        }
        assertEquals(listOf(1, 1, 2, 2, 3, 3), listOf(360, 599, 600, 899, 900, 1080).map(::legacyColumns))
    }

    @Test fun narrowWindowReleasesRail() {
        assertNull(TabletLayout.forWindow(800, 599))
        assertEquals(504, TabletLayout.forWindow(600, 600)?.contentWidth)
    }

    @Test fun gridsRespectRailAndLimitColumnCount() {
        val widths = listOf(600, 800, 900, 1024, 1200, 1440, 2560)
        assertEquals(listOf(2, 2, 3, 3, 4, 5, 5), widths.map { TabletLayout.forWindow(600, it)?.columns })
    }

    @Test fun settingsNeedRoomForBothPanes() {
        assertFalse(TabletLayout.forWindow(600, 720)!!.splitSettings)
        assertTrue(TabletLayout.forWindow(800, 800)!!.splitSettings)
    }
}
