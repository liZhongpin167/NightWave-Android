package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class NightSearchReveal20Test {
    @get:Rule val rule = createComposeRule()
    private var open by mutableStateOf(false)
    private var active by mutableStateOf(true)
    private var gains = 0

    private fun render(motion: NightMotion) {
        rule.setContent {
            CompositionLocalProvider(LocalNightMotion provides motion, LocalSearchHostActive provides active) {
                Column(Modifier.fillMaxSize()) {
                    NightSearchReveal(open, focusOnOpen = true) { field ->
                        // A focusable stand-in keeps the real keyboard out of this frame test.
                        Box(field.fillMaxWidth().height(64.dp).testTag("field")
                            .onFocusChanged { if (it.isFocused) gains++ }.focusable())
                    }
                    Box(Modifier.size(20.dp).testTag("list"))
                }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
    }

    @After fun restore() { rule.mainClock.autoAdvance = true }

    private fun top() = rule.onNodeWithTag("list").getUnclippedBoundsInRoot().top.value

    @Test fun fieldAndListTravelTogetherAndOnlyTheSettledFieldGetsFocus() {
        render(NightMotion(true))
        val start = top()
        rule.runOnIdle { open = true }
        rule.mainClock.advanceTimeBy(80)
        assertTrue(top() - start in 1f..63f)
        rule.runOnIdle { assertEquals(0, gains) }
        rule.mainClock.advanceTimeBy(350)
        assertEquals(64f, top() - start, 1f)
        rule.onNodeWithTag("field").assertIsFocused()
        rule.runOnIdle { open = false }
        rule.mainClock.advanceTimeBy(80)
        assertTrue(top() - start in 1f..63f)
        rule.mainClock.advanceTimeBy(350)
        assertEquals(start, top(), 1f)
        rule.onNodeWithTag("field").assertDoesNotExist()
    }

    @Test fun interruptedLightEntryDoesNotStealFocusWhenThePageReturns() {
        render(NightMotion(true, light = true))
        rule.runOnIdle { open = true }
        rule.mainClock.advanceTimeBy(64)
        rule.runOnIdle { active = false }
        rule.mainClock.advanceTimeBy(240)
        rule.runOnIdle { active = true }
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithTag("field").assertIsNotFocused()
        rule.runOnIdle { assertEquals(0, gains) }
    }

    @Test fun restoredVisibleFieldDoesNotGrabFocusAndDisabledMotionClosesDirectly() {
        open = true
        render(NightMotion(false))
        rule.onNodeWithTag("field").assertIsNotFocused()
        rule.runOnIdle { open = false }
        rule.mainClock.advanceTimeBy(64)
        rule.onNodeWithTag("field").assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, gains) }
    }
}
