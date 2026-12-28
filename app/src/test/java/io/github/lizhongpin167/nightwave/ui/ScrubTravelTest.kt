package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class ScrubTravelTest {
    @Test fun slowMovementAccumulatesButAStationaryFingerAndOverdragStayQuiet() {
        val travel = ScrubTravel(50f, 100f, 2f)
        assertFalse(travel.advance(51f))
        assertTrue(travel.advance(52f))
        assertTrue(travel.advance(100f))
        assertFalse(travel.advance(110f))
        assertFalse(travel.advance(100f))
        assertTrue(travel.advance(98f))
    }

    @Test fun ticksAreTimeLimitedOnlyWhileEnabled() {
        var time = 0L
        val calls = mutableListOf<Long>()
        val feedback = TouchFeedback({ time < 125L }, { time }) { calls.add(time) }
        val travel = ScrubTravel(0f, 300f, 1f)
        for (i in 0..20) {
            time = i * 10L
            if (travel.advance(i.toFloat())) feedback.play(TouchCue.Scrub)
        }
        assertEquals(listOf(10L, 50L, 90L), calls)
    }

    @Test fun pendingSeekIgnoresStaleClockAndAcceptsDelayedPlayback() {
        val request = PendingScrub(85_000L)
        assertFalse(request.acknowledged(7_000L, 800L, true))
        assertFalse(request.acknowledged(86_200L, 1300L, false))
        assertTrue(request.acknowledged(86_200L, 1300L, true))
        assertTrue(request.acknowledged(85_000L, 0L, false))
        assertNotEquals(request, PendingScrub(85_000L))
    }
}
