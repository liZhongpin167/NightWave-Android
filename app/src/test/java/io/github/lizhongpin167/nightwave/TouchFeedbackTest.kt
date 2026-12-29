package io.github.lizhongpin167.nightwave

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.readAppearance
import io.github.lizhongpin167.nightwave.ui.TouchCue
import io.github.lizhongpin167.nightwave.ui.TouchFeedback
import io.github.lizhongpin167.nightwave.ui.sliderMark
import org.junit.Assert.*
import org.junit.Test

class TouchFeedbackTest {
    @Test fun sliderStopsMatchLabelsAndClampEndpoints() {
        assertEquals(21, sliderMark(.218f, 0f..1f, 0))
        assertEquals(0, sliderMark(-1f, 0f..32f, 0))
        assertEquals(31, sliderMark(31.8f, 0f..32f, 0))
        assertEquals(24, sliderMark(24f, 0f..24f, 23))
        assertEquals(1, sliderMark(220f, 200f..800f, 29))
        assertEquals(9, sliderMark(0f, -9f..9f, 17))
        assertEquals(50, sliderMark(0f, -5000f..5000f, 99))
        assertEquals(100, sliderMark(101f, 0f..100f, 99))
    }
    @Test fun sliderPulseUsesExistingGateAndThrottle() {
        var time=0L
        var enabled=true
        val received=mutableListOf<TouchCue>()
        val touch=TouchFeedback({enabled}, {time}) {received.add(it)}
        for(i in 0L..100) {
            time=i
            enabled=i<70
            touch.play(TouchCue.Scrub)
        }
        assertEquals(listOf(TouchCue.Scrub,TouchCue.Scrub),received)
    }

    @Test fun enabledByDefaultButKeepsAnExplicitOptOut() {
        val stored = mutablePreferencesOf()
        assertTrue(Appearance().touchFeedback)
        assertTrue(stored.readAppearance().touchFeedback)
        stored[booleanPreferencesKey("touchFeedback")] = false
        assertFalse(stored.readAppearance().touchFeedback)
    }

    @Test fun immediatelySilentWhenDisabled() {
        var enabled = Appearance().touchFeedback
        val calls = mutableListOf<TouchCue>()
        var time = 0L
        val feedback = TouchFeedback({ enabled }, { time }) { calls.add(it) }
        feedback.play(TouchCue.Favorite)
        enabled = false
        time = 200
        TouchCue.values().forEach { feedback.play(it) }
        assertEquals(listOf(TouchCue.Favorite), calls)
    }

    @Test fun scrubTicksAreThrottledAndReleaseDoesNotDoubleFire() {
        var time = 0L
        val calls = mutableListOf<TouchCue>()
        val feedback = TouchFeedback({ true }, { time }) { calls.add(it) }
        for (i in 0L..180L) {
            time = i
            feedback.play(TouchCue.Tick)
        }
        feedback.play()
        assertEquals(List(3) { TouchCue.Tick }, calls)
        time += 45
        feedback.play()
        assertEquals(TouchCue.Tap, calls.last())
    }
}
