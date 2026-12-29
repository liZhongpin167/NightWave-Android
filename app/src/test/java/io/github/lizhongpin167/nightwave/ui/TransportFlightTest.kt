package io.github.lizhongpin167.nightwave.ui

import androidx.compose.ui.geometry.Rect
import io.github.lizhongpin167.nightwave.ui.TransportRole.*
import org.junit.Assert.*
import org.junit.Test

class TransportFlightTest {
    private fun box(x: Float, y: Float, size: Float = 48f) =
        Rect(x - size / 2, y - size / 2, x + size / 2, y + size / 2)

    private val mini = box(270f, 712f)
    private val full = box(180f, 544f, 60f)
    private fun play(t: Float, pop: Boolean = false, density: Float = 1f) =
        transportFrame(PLAY, mini, full, mini, full, t, pop, density)

    @Test fun playTracksTheGestureWithOnlyABoundedDipAndOptionalPulse() {
        for (density in listOf(.75f, 1f, 2.5f, 4f)) {
            for (step in 0..100) {
                val t = step / 100f
                val frame = play(t, density = density)
                val elastic = play(t, true, density)
                val linearY = mini.center.y + (full.center.y - mini.center.y) * t
                assertEquals(270f - 90f * t, frame.center.x, .001f)
                assertTrue(frame.center.y - linearY in -.001f..(8f * density + .001f))
                assertEquals(48f + 12f * t, frame.width, .001f)
                assertEquals(frame.center.y, elastic.center.y, .001f)
                assertTrue(elastic.width in (frame.width - .001f)..(frame.width * 1.036f))
            }
        }
        assertTrue(play(.5f).center.y > (mini.center.y + full.center.y) / 2)
        assertTrue(play(.86f, true).width > full.width)
        assertEquals(mini, play(0f, true))
        assertEquals(full, play(1f, true))
    }

    @Test fun narrowPhoneCompactLandscapeAndTabletRailNeverCrossPlayEvenInRtl() {
        fun route(startX: Float, endX: Float, startGap: Float, endGap: Float, rail: Boolean) {
            for (direction in listOf(-1f, 1f)) for (pop in listOf(false, true)) {
                val a = box(startX * direction, 290f)
                val b = box(endX * direction, 238f, 60f)
                for (role in listOf(PREVIOUS, NEXT)) {
                    val side = if (role == NEXT) direction else -direction
                    val from = if (rail || role == NEXT) box(a.center.x + (48f + startGap) * side, 290f) else null
                    val to = box(b.center.x + (54f + endGap) * side, 238f)
                    fun at(t: Float) = transportFrame(role, from, to, a, b, t, pop, 1f)
                    if (from != null) assertEquals(from, at(0f))
                    assertEquals(to, at(1f))
                    for (step in 0..200) {
                        val t = step / 200f
                        val center = transportFrame(PLAY, a, b, a, b, t, pop, 1f)
                        val button = at(t)
                        assertTrue("$role @ $t, $button vs $center",
                            if (side > 0f) button.left >= center.right else button.right <= center.left)
                    }
                }
            }
        }
        route(216f, 160f, 8f, 0f, rail = false)
        route(88f, 406f, 8f, 4f, rail = true)
        route(118f, 984f, 23f, 54f, rail = true)
    }

    @Test fun sharedStepsLagInSpacingOnlyAndAnUnpairedStepUnfoldsBesidePlay() {
        val from = box(326f, 712f)
        val to = box(266f, 544f)
        val center = play(.5f)
        val step = transportFrame(NEXT, from, to, mini, full, .5f, false, 1f)
        assertEquals(center.center.y, step.center.y, .001f)
        assertTrue(step.left - center.right in 8f..19.99f) // halfway between 8 and 32 would be 20
        val previous = box(94f, 544f)
        fun missing(t: Float) = transportFrame(PREVIOUS, null, previous, mini, full, t, false, 1f)
        assertEquals(play(.2f).left, missing(.2f).right, .001f)
        assertTrue(missing(.2f).width < missing(.5f).width && missing(.5f).width < previous.width)
        assertEquals(0f, transportAlpha(PREVIOUS, false, .2f), 0f)
        assertTrue(transportAlpha(PREVIOUS, false, .5f) in 0.01f..0.99f)
        assertEquals(1f, transportAlpha(PREVIOUS, false, .8f), 0f)
        assertEquals(previous, missing(1f))
    }

    @Test fun predictiveCancelRetracesBoundsMixAndOpacityWithoutState() {
        val to = box(94f, 544f)
        fun sample(i: Int): Triple<Rect, Float, Float> {
            val t = i / 100f
            assertEquals(1f, transportAlpha(NEXT, true, t), 0f)
            return Triple(transportFrame(PREVIOUS, null, to, mini, full, t, true, 2f),
                transportMix(t), transportAlpha(PREVIOUS, false, t))
        }
        val frames = (0..100).map(::sample)
        assertEquals(frames.take(84).reversed(), (83 downTo 0).map(::sample))
        assertTrue(frames.zipWithNext().all { (a, b) -> a.second <= b.second && a.third <= b.third })
        assertEquals(0f, frames.first().second, 0f)
        assertEquals(1f, frames.last().second, 0f)
    }

    @Test fun invalidProgressDensityAndMissingMeasurementsStayFinite() {
        assertEquals(mini, play(Float.NaN))
        assertEquals(mini, play(-1f))
        assertEquals(full, play(Float.POSITIVE_INFINITY))
        assertEquals(play(.5f), play(.5f, density = Float.NaN))
        assertEquals(0f, transportMix(Float.NaN), 0f)
        val bad = Rect(Float.NaN, 0f, 48f, 48f)
        assertEquals(mini, transportFrame(PLAY, mini, bad, mini, Rect.Zero, .5f, true, -1f))
        assertEquals(Rect.Zero, transportFrame(NEXT, null, bad, mini, full, .5f, true, 1f))
        val step = transportFrame(PREVIOUS, bad, box(94f, 544f), mini, full, .5f, true, 0f)
        assertTrue(step.width > 0f && step.height > 0f && step.center.x.isFinite() && step.center.y.isFinite())
    }
}
