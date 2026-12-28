package io.github.lizhongpin167.nightwave

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.lizhongpin167.nightwave.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BackgroundSliderTest {
    @get:Rule val compose = createComposeRule()

    @Test fun threeSlidersRespectStyleAndFeedbackSwitch() {
        var miuix by mutableStateOf(true)
        var enabled = false
        val pulses = mutableListOf<TouchCue>()
        var time = 0L
        val feedback = TouchFeedback({ enabled }, { time += 45; time }, pulses::add)
        val saved = FloatArray(3)
        compose.setContent {
            CompositionLocalProvider(LocalMiuix provides miuix, LocalTouch provides feedback) {
                Column {
                    listOf("背景不透明度", "背景模糊", "背景亮度").forEachIndexed { i, label ->
                        BackgroundSlider(label, 0f, pixels = i == 1) { saved[i] = it }
                    }
                }
            }
        }
        val sliders = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
        sliders.assertCountEquals(3)
        sliders[0].performTouchInput { swipeRight() }
        compose.runOnIdle { assertTrue(pulses.isEmpty()); enabled = true }
        repeat(3) { i ->
            sliders[i].performTouchInput { swipeLeft() }
            sliders[i].performTouchInput { swipeRight() }
            compose.runOnIdle {
                assertTrue(pulses.isNotEmpty() && pulses.all { it == TouchCue.Scrub })
                assertTrue(saved[i] > if (i == 1) 12f else .5f)
                pulses.clear()
            }
        }
        compose.runOnIdle { miuix = false }
        sliders[2].performTouchInput { swipeLeft() }
        compose.runOnIdle { assertTrue(pulses.isEmpty()) }
    }
}
