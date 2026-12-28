package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.ui.*
import org.junit.Assert.*
import org.junit.Test

class TideMotionTest {
    @Test fun policiesKeepExistingOffAndAvoidLongEffectsInLightMode() {
        val normal = NightMotion(true)
        val reduced = NightMotion(true, light = true)
        val off = NightMotion(false)
        assertEquals(650, normal.travel<Float>(NightMotion.COVER).durationMillis)
        assertEquals(150, reduced.travel<Float>(NightMotion.COVER).durationMillis)
        assertEquals(80, reduced.duration(NightMotion.PRESS))
        assertEquals(0, off.duration(NightMotion.AMBIENT))
        assertTrue(normal.decorative && !reduced.decorative && !off.decorative)
    }

    @Test fun reversalDoesNotCreateSelfIntersectingBars() {
        val p = FloatArray(16)
        for (step in 0..200) {
            transportPoints((100 - kotlin.math.abs(100-step)) / 100f, p)
            assertTrue(p.all { it in 0f..24f })
            assertTrue(p[0] < p[2] && p[2] <= p[8] && p[8] < p[10])
            assertTrue(p[3] < p[5] && p[11] <= p[13])
        }
        assertEquals(p[2], p[8], .001f)
        transportPoints(1f, p)
        assertEquals(4f, p[8] - p[2], .001f)
    }

    @Test fun heartHasOnePeakAndNoResidualZoom() {
        assertEquals(1f, heartScale(0f), 0f)
        assertEquals(.88f, heartScale(.16f), .001f)
        assertEquals(1.22f, heartScale(.42f), .001f)
        assertEquals(1f, heartScale(1f), 0f)
        assertTrue((0..100).all { heartScale(it / 100f) in .879f..1.221f })
    }

    @Test fun navigationKeysDoNotMatchDifferentContainersOrKinds() {
        val key = qqArtKey("root", false, "mid")
        assertNotEquals(key, qqArtKey("root", true, "mid"))
        assertNotEquals(key, qqArtKey("child", false, "mid"))
        assertEquals(key, qqArtKey("root", false, "mid"))
        assertNull(qqArtKey("root", true, " "))
    }
}
