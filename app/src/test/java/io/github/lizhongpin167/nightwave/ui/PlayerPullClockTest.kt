package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class PlayerPullClockTest {
    @Test fun fastFlicksSpendOneBudgetFromDownThroughRelease() {
        for (elapsed in listOf(50L, 100L, 200L)) {
            val held = gatedPull(.995f, elapsed, 450)
            assertEquals(NightMotion.Player.transform(elapsed / 450f), held, .002f)
            val tail = remainingPlayerTravel(held, 450)
            assertTrue("release at $elapsed ms, remaining ${tail.durationMillis} ms",
                abs(elapsed + tail.durationMillis - 450L) <= 2L)
        }
    }

    @Test fun bothDirectionsResumeTheOriginalCurveWithoutRestartingIt() {
        val held = gatedPull(.995f, 100L, 450)
        val tail = remainingPlayerTravel(held, 450)
        val opening = TargetBasedAnimation(tail, Float.VectorConverter, held, 1f)
        val closing = TargetBasedAnimation(tail, Float.VectorConverter, 1f - held, 0f)
        for (offset in listOf(0L, 16L, 175L, 300L, 350L)) {
            val expected = NightMotion.Player.transform((100L + offset) / 450f)
            val nanos = offset * 1_000_000L
            assertEquals(expected, opening.getValueFromNanos(nanos), .005f)
            assertEquals(1f - expected, closing.getValueFromNanos(nanos), .005f)
        }
    }

    @Test fun slowPullCanHoldOrReverseBeforeRelease() {
        assertEquals(.18f, gatedPull(.18f, 250L, 450), .001f)
        assertEquals(.65f, gatedPull(.65f, 600L, 450), .001f)
        assertEquals(.22f, gatedPull(.22f, 760L, 450), .001f)
        assertTrue(remainingPlayerTravel(.22f, 450).durationMillis >
            remainingPlayerTravel(.65f, 450).durationMillis)
    }

    @Test fun zeroMotionAndSettledPositionsDoNotScheduleExtraTravel() {
        assertEquals(.8f, gatedPull(.8f, 0L, 0), .001f)
        assertEquals(0, remainingPlayerTravel(.8f, 0).durationMillis)
        assertEquals(0, remainingPlayerTravel(1f, 450).durationMillis)
        assertEquals(450, remainingPlayerTravel(0f, 450).durationMillis)
    }
}
