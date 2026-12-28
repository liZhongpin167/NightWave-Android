package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class LiquidMotionTest {
    private val full = NightMotion(true)
    private val reduced = NightMotion(true, true)
    private val off = NightMotion(false)

    @Test fun neverStretchArtistPortraitsIntoBannersOrBack() {
        assertFalse(compatibleArtFrames(128f, 128f, 880f, 360f))
        assertFalse(compatibleArtFrames(880f, 360f, 128f, 128f))
        assertFalse(compatibleArtFrames(50f, 50f, 372f, 300f))
        assertFalse(compatibleArtFrames(0f, 0f, 360f, 360f))
        assertTrue(compatibleArtFrames(64f, 64f, 360f, 359f))
    }

    @Test fun navigationScaleIsBoundedAndIndependentOfDragSpeed() {
        for (span in listOf(320f, 720f, 1400f)) {
            val held = full.barScale(1f, span, 8f)
            assertTrue(held > 1f && (held - 1f) * span <= 8.001f)
            assertTrue(reduced.barScale(1f, span, 8f) in 1f..held)
            assertEquals(held, full.barScale(1.1f, span, 8f), 0f)
            assertEquals(1f, full.barScale(0f, span, 8f), 0f)
            assertEquals(1f, off.barScale(1f, span, 8f), 0f)
        }
    }

    @Test fun disableAndReleaseKeepTheRestingShape() {
        val rest = LensShape(1f, 1f, 1f)
        for (mode in listOf(full, reduced, off)) assertEquals(rest, mode.lens(0f, 1f, 1f))
        assertEquals(rest, off.lens(1f, 1f, 1f))
        assertEquals(rest, full.lens(-.2f, 1f, 1f))
    }

    @Test fun lightIsAlwaysQuieterThanFull() {
        for (i in 1..100) {
            val p = i/100f
            val quiet = reduced.lens(p, 1f, 1f)
            val base = full.lens(p, 0f, 1f)
            assertTrue(quiet.along < base.along && quiet.across < base.across && quiet.icon < base.icon)
            assertEquals(quiet, reduced.lens(p, 0f, 1f))
        }
    }

    @Test fun speedIsPerSecondNotPerFrame() {
        val slow = swipeEnergy(.01f, 16)
        val fast = swipeEnergy(.10f, 16)
        assertTrue(fast > slow)
        assertEquals(fast, swipeEnergy(-.05f, 8), .0001f)
        assertEquals(0f, swipeEnergy(1f, 0), 0f)
        assertEquals(0f, swipeEnergy(1f, 200), 0f)
        for (hz in listOf(60,90,120)) {
            val ms = 1000L/hz
            assertEquals(swipeEnergy(.08f, 16), swipeEnergy(.005f*ms, ms), .0001f)
        }
    }

    @Test fun stretchOnlyAlongDragAndNeverDistortInk() {
        val pressed = full.lens(1f, 0f, 1f)
        val fast = full.lens(1f, 1f, 1f)
        assertTrue(fast.along > pressed.along && fast.across < pressed.across)
        assertEquals(pressed.icon, fast.icon, 0f)
        assertEquals(fast, full.lens(2f, 4f, 3f))
        assertTrue(fast.along < 1.19f && pressed.across < 1.16f)
    }

    @Test fun playerBandsReverseFromAnyFrame() {
        for ((a,b) in listOf(.08f to .52f, .38f to .93f, .58f to .93f, .74f to .995f)) {
            val forward = (0..100).map { motionBand(it/100f,a,b) }
            assertTrue(forward.zipWithNext().all { (x,y) -> x <= y })
            assertEquals(0f,forward.first(),0f)
            assertEquals(1f,forward.last(),0f)
            assertEquals(forward.take(86).reversed(),(85 downTo 0).map { motionBand(it/100f,a,b) })
        }
    }
}
