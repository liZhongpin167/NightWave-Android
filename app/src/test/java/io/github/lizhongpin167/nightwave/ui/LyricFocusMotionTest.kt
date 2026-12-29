package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.data.LyricLine
import org.junit.Assert.*
import org.junit.Test

class LyricFocusMotionTest {
    @Test fun timelineRequiresDistinctTimesWithVisibleContent() {
        val row = LyricLine(500, "1")
        assertFalse(hasLyricTimeline(emptyList()))
        assertFalse(hasLyricTimeline(listOf(row)))
        assertFalse(hasLyricTimeline(listOf(LyricLine(0, ""), row, LyricLine(900, " "))))
        assertFalse(hasLyricTimeline(listOf(row, row.copy(text = "2"))))
        assertTrue(hasLyricTimeline(listOf(row, LyricLine(1000, "2"))))
    }

    @Test fun revealFansOutFromTheCueAndRetracesOnCancel() {
        fun at(i: Int, t: Float) = lyricFocusFrame(i, 7, 7f, t, decorative = true, browsing = false)
        assertEquals(0f, at(7, 0f).alpha, 0f)
        assertTrue(at(7, .38f).alpha > at(6, .38f).alpha)
        assertTrue(at(6, .38f).alpha > at(5, .38f).alpha)
        assertTrue(at(6, .38f).yDp > 0f)
        assertEquals(-at(6, .38f).yDp, at(8, .38f).yDp, .0001f)
        assertEquals(0f, at(6, 1f).yDp, 0f)
        val frames = (0..100).map { at(9, it / 100f) }
        assertTrue(frames.zipWithNext().all { (a, b) -> a.alpha <= b.alpha })
        assertEquals(frames.take(73).reversed(), (72 downTo 0).map { at(9, it / 100f) })
    }

    @Test fun focusPassesBetweenRowsUsingTheMeasuredWrappedHeight() {
        assertEquals(2.5f, lyricScrollCursor(2, 120, 240), 0f)
        assertEquals(2.5f, lyricScrollCursor(2, 30, 60), 0f)
        assertEquals(2f, lyricScrollCursor(2, 10, 0), 0f)
        fun at(i: Int, cursor: Float) = lyricFocusFrame(i, 3, cursor, 1f, true, false)
        assertEquals(at(2, 2.5f).alpha, at(3, 2.5f).alpha, .001f)
        assertEquals(1f, at(3, 3f).alpha, .001f)
        assertTrue(at(2, 2f).scale > at(2, 2.5f).scale)
        assertTrue(at(3, 2.5f).scale < at(3, 3f).scale)
        assertTrue(at(2, 2f).alpha > at(1, 1f).alpha) // no false focus in a distant seek
    }

    @Test fun browsingAndReducedMotionDoNotShiftRows() {
        val browsed = lyricFocusFrame(8, 100, 8f, 1f, true, true)
        assertEquals(browsed, lyricFocusFrame(8, 101, 9f, 1f, true, true))
        assertTrue(browsed.alpha > .8f)
        val reduced = lyricFocusFrame(3, 4, 3f, 0f, false, false)
        assertEquals(reduced, lyricFocusFrame(3, 4, 4f, 1f, false, false))
        for (frame in listOf(browsed, reduced)) {
            assertEquals(0f, frame.xDp, 0f)
            assertEquals(0f, frame.yDp, 0f)
            assertEquals(1f, frame.scale, 0f)
        }
        assertTrue(lyricFocusFrame(0, -1, 0f, 1f, true, false).alpha < 1f)
    }
}
