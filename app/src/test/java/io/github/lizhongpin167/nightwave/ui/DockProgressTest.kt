package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DockProgressTest {
    @Test fun unknownAndStalePositionsStayInsideTheGlass() {
        assertEquals(0f, progressFraction(450, 0), 0f)
        assertEquals(0f, progressFraction(-1, 270000), 0f)
        assertEquals(1f, progressFraction(Long.MAX_VALUE, 120000), 0f)
    }

    @Test fun remoteSeekAndRestartFollowTheClock() {
        assertEquals(.75f, progressFraction(135000, 180000), .0001f)
        assertEquals(.1f, progressFraction(18000, 180000), .0001f)
        assertEquals(0f, progressFraction(0, 180000), 0f)
    }
}
