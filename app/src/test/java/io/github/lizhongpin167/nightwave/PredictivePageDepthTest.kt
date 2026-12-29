package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.ui.predictiveParentCompensation
import io.github.lizhongpin167.nightwave.ui.predictiveParentShade
import org.junit.Assert.assertEquals
import org.junit.Test

class PredictivePageDepthTest {
    @Test fun parentRewindsAlongTheSamePathAndMirrorsAtBothEdges() {
        for (edge in listOf(-1f, 1f)) {
            for (step in 0..200) {
                val hidden = kotlin.math.abs(100 - step) / 100f
                val viewport = -edge * hidden
                val content = viewport + predictiveParentCompensation(edge, hidden)
                assertEquals(-edge * .18f * hidden, content, .00001f)
                assertEquals(.36f * hidden, predictiveParentShade(hidden), .00001f)
            }
        }
    }

    @Test fun overshootLeavesNoResidualShiftOrShade() {
        assertEquals(0f, predictiveParentCompensation(-1f, -.01f), 0f)
        assertEquals(0f, predictiveParentShade(-.01f), 0f)
        assertEquals(.82f, predictiveParentCompensation(1f, 1.01f), 0f)
        assertEquals(.36f, predictiveParentShade(1.01f), 0f)
    }
}
