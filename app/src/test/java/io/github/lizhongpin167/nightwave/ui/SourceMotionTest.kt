package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.provider.MusicSource
import org.junit.Assert.*
import org.junit.Test

class SourceMotionTest {
    @Test fun interruptedSelectionContinuesFromTheDisplayedWidths() {
        val before = MusicSource.available.indices.map { if (it == 0) .62f else if (it == 1) .38f else 0f }
        for (target in before.indices) {
            fun shares(offset: Float) = before.mapIndexed { index, start ->
                sourceShare(index == target, index == 1, offset, start)
            }
            assertEquals(before, shares(-1f))
            assertEquals(1f, shares(-.5f).sum(), .00001f)
            assertEquals(1f, shares(0f)[target], 0f)
        }
    }

    @Test fun spareWidthTransfersInBothDirectionsWithoutMovingPicker() {
        val all = MusicSource.available
        for (from in all) for (to in all) {
            if (from == to) continue
            for (frame in 0..100) {
                val remaining = (100 - frame) / 100f
                val offset = switchDirection(from, to) * remaining
                val shares = all.associateWith { sourceShare(it == to, it == from, offset) }
                assertEquals(1f, shares.values.sum(), .0001f)
                assertEquals(remaining, shares.getValue(from), .0001f)
                assertEquals(1f - remaining, shares.getValue(to), .0001f)
            }
        }
    }

    @Test fun restingOrDisabledUsesOnlyDestination() {
        assertEquals(1f, sourceShare(true, false, 0f), 0f)
        assertEquals(0f, sourceShare(false, true, 0f), 0f)
        assertEquals(0f, sourceShare(false, false, 0f), 0f)
        assertEquals(0f, sourceShare(true, false, -1.1f), 0f)
        assertEquals(1f, sourceShare(false, true, 1.1f), 0f)
    }

    @Test fun opticalCenterTracksFingerBetweenSlotsWithGutterAndRtl() {
        for (rtl in listOf(false, true)) for (slots in 2..5) {
            for (step in 0..(slots - 1) * 10) {
                val pos = step / 10f
                val x = 5f + 320f * tabCenter(pos, slots, rtl)
                assertEquals(pos, dockPosition(x, 330f, 5f, slots, rtl), .0001f)
            }
        }
    }

    @Test fun railAndRowCentersClampToEndSlots() {
        assertEquals(.5f, tabCenter(0f, 1, false), .0001f)
        assertEquals(1f / 6f, tabCenter(-.2f, 3, false), .0001f)
        assertEquals(5f / 6f, tabCenter(2.2f, 3, false), .0001f)
        assertEquals(1f / 3f, tabCenter(.5f, 3, false), .0001f)
    }
}
