package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Appearance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DockTapTest {
    @get:Rule val rule = createComposeRule()
    private val commits = mutableListOf<Int>()

    private fun showDock() {
        val selected = mutableIntStateOf(0)
        val progress = mutableFloatStateOf(1f)
        val appearance = Appearance(floatingNavigation = true, liquidNavigation = true)
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val zh = UiLanguage(Language.ZH, Language.ZH, resources) {}
        val motion = NightMotion(true)
        rule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalLanguage provides zh, LocalNightMotion provides motion) {
                    Box(Modifier.widthIn(max = 390.dp)) {
                        NightNavigation(selected.intValue, selected.intValue.toFloat(), {
                            commits += it
                            selected.intValue = it
                        }, appearance, progress, progress)
                    }
                }
            }
        }
    }

    @Test fun subFrameTapStillLiftsOnce() = checkTap(0L)
    @Test fun releasingAVisiblePressDoesNotStartAnotherBounce() = checkTap(96L)

    private fun checkTap(holdMs: Long) {
        showDock()
        val tab = rule.onNodeWithText(waveDestinations[1].title)
        // The floating bar zooms with pressure. A second scale on the clickable
        // slot used to shrink it below rest and then launch it upwards again.
        fun tabWidth() = tab.fetchSemanticsNode().boundsInRoot.width
        val rest = tabWidth()
        val scales = mutableListOf<Float>()
        rule.mainClock.autoAdvance = false
        try {
            if (holdMs == 0L) {
                tab.performTouchInput { click(center.copy(x = width * .74f)) }
            } else {
                tab.performTouchInput { down(center.copy(x = width * .74f)) }
                rule.mainClock.advanceTimeBy(holdMs)
                scales += tabWidth() / rest
                tab.performTouchInput { advanceEventTime(holdMs); up() }
            }
            repeat(20) {
                rule.mainClock.advanceTimeBy(32L)
                scales += tabWidth() / rest
            }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        rule.runOnIdle { assertEquals(listOf(1), commits) }
        val peak = scales.indexOf(scales.maxOrNull()!!)
        assertTrue("missing lift: $scales", scales[peak] > 1.003f)
        assertTrue("second scale: $scales", scales.all { it >= .999f })
        assertTrue("second lift: $scales", scales.drop(peak).zipWithNext().all { (a, b) -> b <= a + .001f })
        assertEquals(1f, scales.last(), .001f)
    }

    @Test fun draggingCommitsOnlyAtTheDestination() {
        showDock()
        val from = rule.onNodeWithText(waveDestinations[0].title)
        val to = rule.onNodeWithText(waveDestinations[2].title)
        val distance = to.fetchSemanticsNode().boundsInRoot.center - from.fetchSemanticsNode().boundsInRoot.center
        from.performTouchInput { down(center); moveTo(center + distance); up() }
        rule.runOnIdle { assertEquals(listOf(2), commits) }
    }
}
