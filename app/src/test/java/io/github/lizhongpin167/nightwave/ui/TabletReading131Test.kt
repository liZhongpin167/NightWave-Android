package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class TabletReading131Test {
    @Test fun useAvailableWidthRatherThanOrientation() {
        assertTrue(splitDetail(720f - 36f, 1f)) // portrait
        assertTrue(splitDetail(DETAIL_WIDTH - 36f, 1.3f))
        assertFalse(splitDetail(720f - 36f, 1.3f))
        assertFalse(splitDetail(640f - 196f - 36f, 1f)) // narrow landscape after rail
        assertEquals(5, detailColumns(1152 - 236, true, 1f))
        assertEquals(4, detailColumns(720, true, 1f))
        assertEquals(3, detailColumns(720, true, 1.3f))
        assertEquals(4, detailColumns(720, false, 1.3f))
    }

    @Test fun rotationsRetainTheCardAndUserScrollChoosesANewAnchor() {
        val item = gridAnchor(21, 0, 5, -1)
        assertEquals(105, item)
        assertEquals(item, gridAnchor(27, 1, 4, item))
        assertEquals(21, gridAnchor(27, 1, 4, item) / 5)
        assertEquals(108, gridAnchor(28, 1, 4, item))
        assertEquals(-1, gridAnchor(0, 1, 4, item))
    }
}
