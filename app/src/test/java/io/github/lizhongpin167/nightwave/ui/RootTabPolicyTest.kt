package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class RootTabPolicyTest {
    private fun mounted(selected: Int, current: Int, offset: Float = 0f, back: Int? = null) =
        (-1..ROOT_TAB_COUNT).filter { rootTabNeeded(it, selected, current, offset, back) }

    @Test fun allThreeOuterSlotsStayResidentFromEveryPosition() {
        assertEquals(3, ROOT_TAB_COUNT)
        for (at in 0..2) for (page in 0..2) {
            assertTrue(kotlin.math.abs(page - at) <= ROOT_TAB_NEIGHBORS)
        }
    }

    @Test fun coldStartDoesNotLoadHiddenBodies() {
        for (tab in 0..2) assertEquals(listOf(tab), mounted(tab, tab))
    }

    @Test fun bothDirectionsIncludeIntermediateDuringCrossTabTravel() {
        assertEquals(listOf(0, 1, 2), mounted(2, 0))
        assertEquals(listOf(0, 1, 2), mounted(0, 2))
        assertEquals(listOf(1, 2), mounted(2, 1, .4f))
        assertEquals(listOf(0, 1), mounted(0, 1, -.4f))
    }

    @Test fun gestureAndInterruptionKeepTheVisibleNeighbor() {
        assertEquals(listOf(1, 2), mounted(1, 1, .02f))
        assertEquals(listOf(0, 1), mounted(1, 1, -.02f))
        assertEquals(listOf(0, 1, 2), mounted(0, 1, .4f))
        assertEquals(listOf(0, 1, 2), mounted(2, 1, -.4f))
    }

    @Test fun predictiveBackDoesNotMountTheMiddlePageAndCancelIsClean() {
        assertEquals(listOf(0, 2), mounted(2, 2, back = 0))
        assertEquals(listOf(0, 2), mounted(0, 0, back = 2))
        assertEquals(listOf(2), mounted(2, 2))
    }

    @Test fun noPhantomTabsAtEdgesOrAfterRapidSelection() {
        assertEquals(listOf(0), mounted(0, 0, -.08f))
        assertEquals(listOf(2), mounted(2, 2, .08f))
        for (target in listOf(1, 0, 2, 0, 1, 2, 1)) {
            for (at in 0..2) for (offset in listOf(-.5f, -.1f, 0f, .1f, .5f)) {
                val pages = mounted(target, at, offset)
                assertTrue(at in pages && target in pages)
                assertTrue(pages.all { it in 0..2 })
            }
            assertEquals(listOf(target), mounted(target, target))
        }
    }
}
