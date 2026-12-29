package io.github.lizhongpin167.nightwave.ui

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SheetBackTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private lateinit var dispatcher: OnBackPressedDispatcher
    private val reveal = mutableFloatStateOf(0f)
    private val depth = mutableIntStateOf(0)
    private var open by mutableStateOf(true)
    private var busy by mutableStateOf(false)
    private var closes = 0

    private fun render() {
        rule.setContent {
            CompositionLocalProvider(
                LocalPredictiveBack provides true, LocalFlowGlass provides true,
                LocalSheetFrost provides depth, LocalSheetBackAmount provides reveal
            ) {
                if (open) WaveSheet(
                    close = { closes++; open = false },
                    frost = true, reading = true, allowDismiss = { !busy }
                ) {
                    dispatcher = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                    Box(Modifier.fillMaxWidth().height(180.dp).testTag("panel"))
                }
            }
        }
        rule.onNodeWithTag("panel").assertIsDisplayed()
        rule.runOnIdle { assertNotSame(rule.activity.onBackPressedDispatcher, dispatcher) }
    }

    private fun seek(edge: Int) {
        rule.runOnUiThread { dispatcher.dispatchOnBackStarted(BackEventCompat(100f, 300f, 0f, edge)) }
        rule.waitForIdle()
        rule.runOnUiThread { dispatcher.dispatchOnBackProgressed(BackEventCompat(150f, 300f, .4f, edge)) }
        rule.waitForIdle()
    }

    @Test fun cancelRestoresSheetAndFrostThenOppositeEdgeCommitsOnce() {
        render()
        val panel = rule.onNodeWithTag("panel")
        val before = panel.getUnclippedBoundsInRoot()
        seek(BackEventCompat.EDGE_LEFT)
        val during = panel.getUnclippedBoundsInRoot()
        assertTrue(during.left > before.left)
        assertEquals(before.top, during.top)
        assertEquals(.4f, reveal.floatValue, .01f)
        rule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        rule.waitForIdle()
        assertEquals(before, panel.getUnclippedBoundsInRoot())
        assertEquals(0f, reveal.floatValue, .01f)
        assertEquals(0, closes)
        seek(BackEventCompat.EDGE_RIGHT)
        assertTrue(panel.getUnclippedBoundsInRoot().left < before.left)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        rule.waitForIdle()
        panel.assertDoesNotExist()
        assertEquals(1, closes)
        assertEquals(0, depth.intValue)
        assertEquals(0f, reveal.floatValue, 0f)
    }

    @Test fun buttonBackStartsARealExitAndBusyChangeRewindsIt() {
        render()
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnUiThread { dispatcher.onBackPressed() }
            rule.mainClock.advanceTimeBy(80)
            rule.runOnIdle {
                assertTrue(reveal.floatValue > 0f && reveal.floatValue < 1f)
                assertEquals(0, closes)
                busy = true
            }
            rule.mainClock.advanceTimeBy(350)
            rule.runOnIdle {
                assertEquals(0f, reveal.floatValue, .01f)
                assertEquals(0, closes)
                busy = false
            }
            rule.mainClock.advanceTimeBy(64)
            rule.runOnUiThread { dispatcher.onBackPressed() }
            rule.mainClock.advanceTimeBy(400)
            rule.runOnIdle { assertEquals(1, closes) }
        } finally { rule.mainClock.autoAdvance = true }
    }

    @Test fun busyUpdateCannotBeDismissedByBack() {
        busy = true
        render()
        seek(BackEventCompat.EDGE_LEFT)
        assertEquals(0f, reveal.floatValue, 0f)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        rule.onNodeWithTag("panel").assertIsDisplayed()
        assertEquals(0, closes)
    }
}
