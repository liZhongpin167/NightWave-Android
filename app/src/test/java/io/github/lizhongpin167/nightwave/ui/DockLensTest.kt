package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class DockLensTest {
    private fun position(px: Float, rtl: Boolean = false) = dockPosition(px, 310f, 5f, 3, rtl)
    @Test fun lensCentersAndFractionalProgress() {
        assertEquals(0f, position(55f), .001f)
        assertEquals(.5f, position(105f), .001f)
        assertEquals(1f, position(155f), .001f)
        assertEquals(2f, position(255f), .001f)
    }
    @Test fun edgeGuttersAndSmallWidthsAreSafe() {
        assertEquals(0f, position(-20f), .001f)
        assertEquals(2f, position(330f), .001f)
        assertEquals(0f, dockPosition(7f, 9f, 5f, 3, false), .001f)
        assertEquals(0f, dockPosition(7f, 60f, 5f, 1, false), .001f)
    }
    @Test fun mirrorsPositionInRtl() {
        for (x in 0..310) assertEquals(position(x.toFloat()), position(310f - x, true), .001f)
    }
    @Test fun noNavigationOnCancelOrReturnDrag() {
        assertNull(dockCommit(null, 1, 3))
        assertNull(dockCommit(Float.NaN, 1, 3))
        assertNull(dockCommit(1.35f, 1, 3))
        assertNull(dockCommit(3f, 1, 3))
        assertEquals(2, dockCommit(1.65f, 1, 3))
        assertEquals(0, dockCommit(0f, 2, 3))
    }
}
