package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class TouchWaterTest {
    @Test fun localizedLensGivesWayToScrollAndDrag() {
        assertEquals(42, waterRadiusDp(false, true))
        assertEquals(32, waterRadiusDp(false, false))
        assertEquals(26, waterRadiusDp(true, true))
        assertEquals(26, waterRadiusDp(true, false))
        assertFalse(cancelWater(1f, 10f, false))
        assertTrue(cancelWater(7f, 10f, false))
        assertTrue(cancelWater(1f, 10f, true))
    }
    @Test fun pressRemainsRefractiveAndReleaseGrowsWithoutJumping() {
        val tap = pressFrame(0f)
        val held = pressFrame(1f)
        assertTrue(tap.strength > 0f)
        assertTrue(held.strength > tap.strength && held.front > tap.front)
        assertEquals(held, pressFrame(10f))
        for (point in listOf(tap, pressFrame(.6f), held)) {
            assertEquals(point, point.release(0f))
            assertTrue(point.release(.5f).front > point.front)
            assertTrue(point.release(.5f).strength < point.strength)
            assertEquals(WaterFrame(0f, 1f), point.release(1f))
        }
    }

    @Test fun reducedMotionSoftwareAndLegacyDevicesNeverRequireRuntimeShaders() {
        val normal = NightMotion(true)
        assertFalse(waterLensAvailable(32, true, normal))
        assertFalse(waterLensAvailable(33, false, normal))
        assertFalse(waterLensAvailable(35, true, NightMotion(false)))
        assertFalse(waterLensAvailable(35, true, NightMotion(true, light = true)))
        assertTrue(waterLensAvailable(33, true, normal))
    }
}
