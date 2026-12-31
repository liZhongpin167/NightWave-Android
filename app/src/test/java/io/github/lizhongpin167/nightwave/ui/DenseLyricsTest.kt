package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class DenseLyricsTest {
    @Test fun denseSizeIsAbsoluteAndReflowsEachLayer() {
        for ((compact, spacious, base) in listOf(Triple(true, false, 16), Triple(false, false, 18), Triple(false, true, 21))) {
            val defaults = DenseMetrics(compact, spacious, null)
            assertEquals(base, defaults.size)
            assertEquals(13, defaults.translation)
            assertEquals(42, defaults.scaled(42))
            val pitch = densePitch(compact, true, true)
            var lastPitch = 0
            for (size in denseSizeRange) {
                val m = DenseMetrics(compact, spacious, size)
                assertEquals(size, m.size)
                assertTrue(m.line > size)
                assertTrue(m.translation in 11 until size && m.translatedLine > m.translation)
                assertTrue(m.romanization in 11 until size && m.romanizedLine > m.romanization)
                assertTrue(m.scaled(pitch) > lastPitch)
                lastPitch = m.scaled(pitch)
            }
        }
    }

    @Test fun extraRowsKeepOneFocalPointOnPhoneAndTablet() {
        for (height in listOf(360, 480, 640)) {
            val normal = 2 * lyricSideRows(height.toFloat()) + 1
            assertTrue(height / densePitch(false, false, false) > normal)
            assertTrue(height / densePitch(false, true, false) > normal)
        }
        val full = LyricFocusFrame(1f, 1f, 1f, 0f)
        val rows = (0..10).map { full.denseFocus(it, 5, false) }
        assertEquals(1, rows.count { it.alpha > .6f })
        assertEquals(1f, rows[5].alpha, 0f)
        assertTrue(rows[3].alpha < rows[4].alpha)
        assertEquals(full, full.denseFocus(1, 5, true))
    }
}
