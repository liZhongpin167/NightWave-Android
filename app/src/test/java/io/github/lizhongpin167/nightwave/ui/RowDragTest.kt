package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class RowDragTest {
    @Test fun hysteresisAfterCrossing() {
        assertEquals(2, dragTarget(1, 59f, 100, 1, 4))
        assertEquals(2, dragTarget(2, -41f, 100, 1, 4))
        assertEquals(1, dragTarget(2, -61f, 100, 1, 4))
    }
    @Test fun respectsThePlayingPrefixAndLastRow() {
        assertEquals(2, dragTarget(2, -190f, 88, 2, 5))
        assertEquals(5, dragTarget(5, 350f, 88, 2, 5))
        assertEquals(3, dragTarget(2, 350f, 88, 2, 5))
        assertEquals(1, dragTarget(1, 50f, 0, 1, 4))
        assertEquals(1, dragTarget(1, Float.NaN, 50, 1, 4))
    }
}
