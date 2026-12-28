package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.ui.NightMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NightMotionTest {
    @Test fun transitionFlowsThroughTheFormerHold() {
        val ease = NightMotion(true).transition<Float>(220).easing
        assertEquals(0f, ease.transform(0f), .00001f)
        assertEquals(1f, ease.transform(1f), .00001f)
        val middle = (58..70).map { ease.transform(it / 100f) }
        assertTrue(middle.zipWithNext().all { (left, right) -> left < right })
    }

    @Test fun disablingMotionSkipsTheTransition() {
        assertEquals(220, NightMotion(true).transition<Float>(220).durationMillis)
        assertEquals(0, NightMotion(false).transition<Float>(220).durationMillis)
    }
}
