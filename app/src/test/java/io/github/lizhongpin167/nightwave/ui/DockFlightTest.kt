package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DockFlightTest {
    @Test fun offCenterTapFliesToTheSameSlotBeforeAndAfterClick() {
        for (rtl in listOf(false, true)) {
            for (slot in 0..2) {
                for (offset in listOf(-39f, 0f, 39f)) {
                    val x = 55f + (if (rtl) 2 - slot else slot) * 100f + offset
                    val finger = dockPosition(x, 310f, 5f, 3, rtl)
                    val down = dockTarget(finger, sliding = false, fallback = 0f)
                    val up = dockTarget(null, sliding = false, fallback = slot.toFloat())
                    assertEquals(slot.toFloat(), down, 0f)
                    assertEquals(down, up, 0f)
                    assertEquals(finger, dockTarget(finger, sliding = true, fallback = 0f), 0f)
                }
            }
        }
        assertEquals(.62f, dockTarget(null, sliding = false, fallback = .62f), 0f)
    }

    @Test fun onlyTheTailLagsAndMirrorsWithDirection() {
        val forward = dockTrail(1f, .8f, false)
        assertTrue(forward in 0.1f..0.17f)
        assertEquals(-forward, dockTrail(1f, .8f, true), .0001f)
        assertEquals(-forward, dockTrail(.8f, 1f, false), .0001f)
        assertEquals(.17f, dockTrail(2f, 0f, false), .0001f)
        assertEquals(0f, dockTrail(1.5f, 1.5f, false), 0f)
    }

    @Test fun midDragHighlightsBothNeighboursButNeverTheDistantTab() {
        assertEquals(.5f, dockCoverage(.5f, 0f), 0f)
        assertTrue(dockCoverage(.5f, 1f) > .7f)
        assertEquals(dockCoverage(.5f, 1f), dockCoverage(-.5f, 1f), 0f)
        assertEquals(0f, dockCoverage(1.5f, 1f), 0f)
        assertEquals(1f, dockCoverage(0f, 1f), 0f)
    }

    @Test fun pressSwellsReleaseRecoilsThenReturnsToRest() {
        val full = NightMotion(true)
        val contact = full.dockLensShape(1f, 0f, 1f)
        val sliding = full.dockLensShape(1f, 1f, 1f)
        assertEquals(1.29f, contact.along, .0001f)
        assertEquals(1.185f, contact.across, .0001f)
        assertEquals(1.16f, contact.icon, .0001f)
        assertTrue(sliding.along > contact.along && sliding.across < contact.across)
        assertTrue(full.dockLensShape(-.1f, 0f, 1f).along < 1f)
        assertEquals(LensShape(1f, 1f, 1f), full.dockLensShape(0f, 1f, 1f))
    }

    @Test fun reducedAndDisabledMotionKeepTheirExistingShapes() {
        for (timing in listOf(NightMotion(false), NightMotion(true, true))) {
            for (lift in listOf(-.12f, 0f, .5f, 1f, 1.1f)) {
                assertEquals(timing.lens(lift, 1f, 1f), timing.dockLensShape(lift, 1f, 1f))
            }
        }
    }
}
