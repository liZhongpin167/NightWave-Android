package io.github.lizhongpin167.nightwave.ui

import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.*
import org.junit.Test

class DockLensTest {
    @Test fun lowBlurRevealsPageThroughBothTintAndCoverLayers() {
        val clear = dockClarity(1f)
        assertEquals(.15f, clear.artScale, .001f)
        assertEquals(.20f, clear.washScale, .001f)
        for (normal in listOf(.69f, .71f, .83f)) {
            assertEquals(.32f, clear.surfaceAlpha(normal), .001f)
            val curve = (0..32).map { dockClarity(it.toFloat()).surfaceAlpha(normal) }
            assertTrue(curve.zipWithNext().all { (a, b) -> a <= b })
            assertTrue(curve.drop(12).all { it == normal })
        }
        assertEquals(DockClarity(0f), dockClarity(20f))
    }

    @Test fun lowBlurSamplesMoreDetailWithoutChangingHeavyFrost() {
        assertEquals(1f, dockSampleScale(1f, light = false), 0f)
        assertEquals(.5f, dockSampleScale(1f, light = true), 0f)
        assertEquals(.5f, dockSampleScale(12f, light = false), 0f)
        assertEquals(.25f, dockSampleScale(20f, light = false), 0f)
        assertEquals(.25f, dockSampleScale(20f, light = true), 0f)
    }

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

    @Test fun pressureFollowsPhysicalContactAndReachesTheNextPane() {
        val wave = DockPressure()
        val depth = mutableFloatStateOf(0f)
        wave.follow(depth)
        wave.track(Offset(36f, 1200f), Offset(108f, 60f), 648f, 116f, 2f)
        assertEquals(Offset(144f, 1260f), wave.centerInWindow)
        assertEquals(0f, wave.strength, 0f)
        depth.floatValue = .35f
        val initial = wave.radiusPx
        assertTrue(wave.strength in 0.01f..0.99f)
        depth.floatValue = 1f
        assertTrue(wave.radiusPx > initial && wave.radiusPx > 648f / 3)
        assertEquals(1f, wave.strength, 0f)
        depth.floatValue = 0f
        assertEquals(0f, wave.radiusPx, 0f)
        assertEquals(0f, wave.strength, 0f)
    }

    @Test fun pressureBoundsOvershootAndDisposesWithoutResidualLight() {
        val wave = DockPressure()
        wave.follow(mutableFloatStateOf(1.2f))
        wave.track(Offset.Zero, Offset(-1200f, 500f), 1024f, 58f, 1f)
        assertTrue(wave.centerInWindow.x in -12f..0f)
        assertTrue(wave.centerInWindow.y in 58f..70f)
        assertEquals(188f, wave.radiusPx, .001f)
        assertEquals(1f, wave.strength, 0f)
        wave.follow(null)
        assertEquals(0f, wave.strength, 0f)
        assertEquals(0f, wave.radiusPx, 0f)
    }
}
