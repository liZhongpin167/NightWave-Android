package io.github.lizhongpin167.nightwave.ui

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.*
import org.junit.Test

class SeekStripTest {
    private val mini = Rect(40f, 710f, 320f, 722f)
    private val full = Rect(30f, 510f, 330f, 554f)

    @Test fun centresTravelWithoutUsingTheHitAreaAsStrokeHeight() {
        val start = seekStripFrame(mini, full, 0f, false)
        assertEquals(mini.center, start.center)
        assertEquals(mini.width, start.width, .001f)
        assertEquals(3f / 4f, start.height / full.height, .001f)
        assertEquals(full, seekStripFrame(mini, full, 1f, false))
        assertEquals(full.height, seekStripFrame(mini, full, 0f, true).height, .001f)
    }

    @Test fun portraitBylineNeverCrossesTheStrip() {
        for (frame in 0..100) {
            val t = frame / 100f
            val artistBottom = mini.center.y - 12f + (full.center.y - mini.center.y - 19f) * portraitPlayerLift(t)
            val y = seekStripFrame(mini, full, t, false).center.y
            assertTrue("Artist and seek bar meet at $frame%", y - artistBottom >= 11.99f)
        }
    }

    @Test fun shelfHoldsStillUntilTheControlsClearTheBottomEdge() {
        val dock = Rect(16f, 260f, 224f, 468f)
        val wide = Rect(80f, 142f, 530f, 592f)
        for (tick in 0..38) {
            val t = tick / 100f
            assertEquals(dock.bottom, dock.bottom + (wide.bottom - dock.bottom) * t +
                railEdgeCorrection(dock, wide, t), .001f)
        }
        assertEquals(0f, railEdgeCorrection(dock, wide, 1f), .001f)
        assertEquals(0f, railEdgeCorrection(wide, dock, .28f), .001f)
    }

    @Test fun predictiveBackRewindsTheSameStripEvenForASideRail() {
        for (rail in listOf(true, false)) {
            val source = if (rail) Rect(32f, 570f, 170f, 614f) else mini
            val frames = (0..100).map { seekStripFrame(source, full, it / 100f, rail) }
            assertTrue(frames.zipWithNext().all { (a, b) ->
                b.center.y <= a.center.y && b.width + .001f >= a.width && b.width <= full.width
            })
            assertEquals(frames.reversed(), (100 downTo 0).map { seekStripFrame(source, full, it / 100f, rail) })
        }
    }
}
