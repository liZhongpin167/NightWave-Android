package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*

class SourceLayerMotionTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private var open by mutableStateOf(false)
    private var adds = 0
    private var pickerTaps = 0
    private var managementBacks = 0

    @Before fun isolated() {
        Assume.assumeTrue(Build.HARDWARE in setOf("goldfish", "ranchu") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    @After fun restoreClock() { rule.mainClock.autoAdvance = true }

    // Same sibling order as NightWave: management stays mounted below the source layer.
    private fun render(motion: Boolean = true, model: PlayerModel? = null, predictive: Boolean = false) {
        val timing = NightMotion(motion)
        rule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalNightMotion provides timing, LocalLayoutDirection provides LayoutDirection.Ltr,
                    LocalPredictiveBack provides predictive) {
                    val layer = rememberSourceLayer(open)
                    val size = if (model == null) Modifier.size(220.dp) else Modifier.fillMaxSize()
                    Box(size.clipToBounds().testTag("stage").background(Color.Black)) {
                        BackHandler { managementBacks++ }
                        Box(layer.backdrop().then(if (layer.present) Modifier.clearAndSetSemantics {} else Modifier)) {
                            Box(Modifier.fillMaxSize().testTag("add").clickable(null, null) {
                                adds++
                                open = true
                            })
                        }
                        layer.Display {
                            if (model != null) SourceForm(model, null) { open = false }
                            else {
                                layer.HandleBack { open = false }
                                Box(Modifier.fillMaxSize().background(Color.White).testTag("picker")
                                    .clickable(null, null) { pickerTaps++ })
                            }
                        }
                    }
                }
            }
        }
        rule.onNodeWithTag("add").assertIsDisplayed()
        rule.mainClock.autoAdvance = false
    }

    private fun advance(ms: Long) {
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun back() = rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
    private fun drag(side: Int) {
        rule.runOnUiThread {
            rule.activity.onBackPressedDispatcher.dispatchOnBackStarted(BackEventCompat(0f, 200f, 0f, side))
        }
        rule.runOnUiThread {
            rule.activity.onBackPressedDispatcher.dispatchOnBackProgressed(BackEventCompat(90f, 200f, .42f, side))
        }
        advance(128)
    }

    @Test fun pickerFollowsBothEdgesWithoutClosingManagementOnCancelOrCommit() {
        render(predictive = true)
        tap(.5f)
        advance(650)
        val picker = rule.onNodeWithTag("picker")
        val origin = picker.getUnclippedBoundsInRoot()
        drag(BackEventCompat.EDGE_LEFT)
        assertEquals(.42f, edgeAfter(16), .015f)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
        advance(400)
        assertEquals(origin, picker.getUnclippedBoundsInRoot())
        assertTrue(open)
        drag(BackEventCompat.EDGE_RIGHT)
        assertTrue(picker.getUnclippedBoundsInRoot().left < origin.left)
        back()
        advance(420)
        picker.assertDoesNotExist()
        rule.onNodeWithTag("add").assertIsDisplayed()
        assertEquals(0, managementBacks)
    }

    @Test fun cancellingLoginBackKeepsFormThenCommitsOnlyToPicker() {
        val model = rule.runOnUiThread { ViewModelProvider(rule.activity)[PlayerModel::class.java] }
        render(model = model, predictive = true)
        tap(.5f)
        advance(650)
        val choice = rule.onNode(hasText("Navidrome") and hasClickAction())
        choice.performScrollTo().performTouchInput { click() }
        advance(1800)
        val field = rule.onAllNodes(hasSetTextAction())[0]
        val origin = field.getUnclippedBoundsInRoot()
        drag(BackEventCompat.EDGE_LEFT)
        choice.assertExists()
        assertTrue(field.getUnclippedBoundsInRoot().left > origin.left)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.dispatchOnBackCancelled() }
        advance(650)
        choice.assertDoesNotExist()
        assertEquals(origin, field.getUnclippedBoundsInRoot())
        drag(BackEventCompat.EDGE_RIGHT)
        back()
        advance(650)
        choice.assertExists()
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        assertTrue(open)
        assertEquals(0, managementBacks)
    }
    private fun tap(x: Float) {
        rule.onNodeWithTag("stage").performTouchInput { click(Offset(width * x, center.y)) }
    }

    // The whole row fading in place would have no moving boundary. Read the actual
    // left edge of the white picker on black, from 1 (off screen) to 0 (full width).
    private fun edgeAfter(ms: Long): Float {
        advance(ms)
        val frame = rule.onNodeWithTag("stage").captureToImage().asAndroidBitmap()
            .copy(Bitmap.Config.ARGB_8888, false)
        val x = (0 until frame.width).firstOrNull { (frame.getPixel(it, frame.height / 2) and 255) > 128 }
        return (x ?: frame.width).toFloat() / frame.width
    }

    @Test fun pickerMovesBothWaysAndBlocksTapsUntilManagementReturns() {
        render()
        tap(.5f)
        val entering = edgeAfter(96)
        val later = edgeAfter(80)
        assertTrue("enter: 1 -> $entering -> $later -> 0", 1f > entering && entering > later && later > 0f)
        assertEquals(0f, edgeAfter(500), .005f)
        tap(.5f)
        rule.runOnIdle { assertEquals(1, pickerTaps) }

        back()
        val leaving = edgeAfter(96)
        val departing = edgeAfter(80)
        assertTrue("exit: 0 -> $leaving -> $departing -> 1", 0f < leaving && leaving < departing && departing < 1f)
        // Real pointer dispatch on both sides of the edge, not a semantics click.
        tap((1f + departing) / 2f)
        tap(departing / 2f)
        assertEquals(1f, edgeAfter(500), 0f)
        rule.onNodeWithTag("picker").assertDoesNotExist()
        rule.onNodeWithTag("add").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals("Departing picker accepted a tap", 1, pickerTaps)
            assertEquals("Exposed management reopened the picker", 1, adds)
        }
    }

    @Test fun backDuringEntryDoesNotDropTheLayerOrPopManagementTwice() {
        render()
        tap(.5f)
        val enter = edgeAfter(128)
        assertTrue("enter=$enter", enter > 0f && enter < 1f)
        tap(enter / 2f)
        back()
        val exit = edgeAfter(80)
        assertTrue("interrupted exit=$exit", exit > 0f && exit < 1f)
        back()
        assertEquals(1f, edgeAfter(1000), 0f)
        rule.onNodeWithTag("add").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(1, adds)
            assertEquals(0, managementBacks)
        }
        back()
        rule.runOnIdle { assertEquals(1, managementBacks) }
    }

    @Test fun reducedMotionSettlesInBothDirectionsWithoutWaitingForPageTravel() {
        render(motion = false)
        tap(.5f)
        assertEquals(0f, edgeAfter(64), .005f)
        back()
        assertEquals(1f, edgeAfter(64), 0f)
        rule.onNodeWithTag("picker").assertDoesNotExist()
        rule.onNodeWithTag("add").assertIsDisplayed()
    }

    @Test fun loginReturnsToServerChoicesBeforeClosingTheSourceLayer() {
        val model = rule.runOnUiThread { ViewModelProvider(rule.activity)[PlayerModel::class.java] }
        render(model = model)
        tap(.5f)
        advance(650)
        val choice = rule.onNode(hasText("Navidrome") and hasClickAction())
        choice.performScrollTo().assertIsDisplayed().performTouchInput { click() }
        advance(1800)
        choice.assertDoesNotExist()
        assertTrue(rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty())
        rule.onNodeWithTag("add").assertDoesNotExist()

        back()
        advance(1400)
        rule.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        choice.assertExists()
        rule.onNodeWithTag("add").assertDoesNotExist()
        back()
        advance(96)
        rule.onNodeWithTag("add").assertDoesNotExist()
        advance(500)
        choice.assertDoesNotExist()
        rule.onNodeWithTag("add").assertIsDisplayed()
        rule.runOnIdle { assertEquals(0, managementBacks) }
    }
}
