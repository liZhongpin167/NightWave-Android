package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class SearchFocus22Test {
    @get:Rule val rule = createComposeRule()

    @After fun restore() { rule.mainClock.autoAdvance = true }

    @Test fun clearButtonFadesWithoutChangingTheTextViewport() {
        val nonEmpty = mutableStateOf(false)
        val motion = NightMotion(true)
        rule.setContent {
            CompositionLocalProvider(LocalNightMotion provides motion) {
                Box(Modifier.testTag("slot")) { NightSearchClear(nonEmpty.value) { } }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        fun bounds() = rule.onNodeWithTag("slot").getUnclippedBoundsInRoot()
        val initial = bounds()
        for (value in listOf(true, false)) {
            rule.runOnIdle { nonEmpty.value = value }
            rule.mainClock.advanceTimeBy(64)
            assertEquals(initial, bounds())
            rule.mainClock.advanceTimeBy(260)
            assertEquals(initial, bounds())
        }
    }

    @Test fun aBriefHostInterruptionCancelsOnlyThatOpenIntent() {
        val active = mutableStateOf(true)
        val visible = mutableStateOf(false)
        val motion = NightMotion(true)
        var focusGains = 0
        rule.setContent {
            CompositionLocalProvider(LocalNightMotion provides motion, LocalSearchHostActive provides active.value) {
                NightSearchReveal(visible.value, focusOnOpen = true) { field ->
                    Box(field.size(64.dp).testTag("filter")
                        .onFocusChanged { if (it.isFocused) focusGains++ }.focusable())
                }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.runOnIdle { visible.value = true }
        rule.mainClock.advanceTimeBy(64)
        rule.runOnIdle { active.value = false }
        rule.mainClock.advanceTimeBy(48)
        rule.runOnIdle { active.value = true }
        rule.mainClock.advanceTimeBy(400)
        rule.onNodeWithTag("filter").assertIsNotFocused()
        rule.runOnIdle { assertEquals(0, focusGains); visible.value = false }
        rule.mainClock.advanceTimeBy(350)
        rule.runOnIdle { visible.value = true }
        rule.mainClock.advanceTimeBy(400)
        rule.onNodeWithTag("filter").assertIsFocused()
        rule.runOnIdle { assertEquals(1, focusGains) }
    }
}
