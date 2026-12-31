package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class TabletLyrics22Test {
    @Test fun introDoesNotInsertHalfAPaneOfEmptySpace() {
        assertEquals(0, tabletCueShift22(0, 120, 640, 20, false, true))
        assertEquals(0, tabletCueShift22(120, 120, 640, 20, false, true))
        assertEquals(0, tabletCueShift22(240, 120, 640, 20, false, true))
    }
    @Test fun activeRowCentersUsingItsActualWrappedHeight() {
        assertEquals(120, tabletCueShift22(360, 120, 640, 20, true, true))
        assertEquals(-30, tabletCueShift22(170, 200, 640, 20, true, true))
        assertEquals(0, tabletCueShift22(200, 200, 640, 20, true, true))
        assertEquals(35, tabletCueShift22(35, 670, 640, 20, true, true))
    }
    @Test fun endingAndShortGroupsStayInThePane() {
        assertEquals(0, tabletCueShift22(480, 120, 640, 20, true, false))
        assertEquals(0, tabletCueShift22(60, 120, 640, 20, false, false))
        assertEquals(0, tabletCueShift22(360, 120, 640, 20, false, false))
    }
}
