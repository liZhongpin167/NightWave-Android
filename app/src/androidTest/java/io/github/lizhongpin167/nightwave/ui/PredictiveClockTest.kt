package io.github.lizhongpin167.nightwave.ui

import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Drive the real dispatcher and transition without a music account, player or network. */
class PredictiveClockTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dispatcher get() = rule.activity.onBackPressedDispatcher
    private val pose = SeekableTransitionState("detail")
    private var page by mutableStateOf("detail")
    private var parent by mutableStateOf("artist")
    private val pops = mutableListOf<String>()
    private val resumed = mutableListOf<Float>()
    private var edge = 0f
    private lateinit var position: State<Float>

    private fun render(motion: Boolean = true, player: Boolean = false) {
        rule.setContent {
            CompositionLocalProvider(LocalPredictiveBack provides true,
                LocalNightMotion provides remember { NightMotion(motion) }) {
                val destination = parent
                val transition = backTransition(page, destination, true, {
                    pops += destination
                    page = destination
                }, state = pose, remainder = if (player) {
                    { fraction ->
                        resumed += fraction
                        remainingPlayerTravel(fraction, 450)
                    }
                } else null) { edge = it }
                position = transition.animateFloat({ tween(450, easing = LinearEasing) }, label = "position") {
                    if (it == "detail") 0f else 1f
                }
            }
        }
        rule.waitForIdle()
    }

    private fun drag(fraction: Float, side: Int = BackEventCompat.EDGE_LEFT) {
        rule.runOnUiThread { dispatcher.dispatchOnBackStarted(BackEventCompat(10f, 100f, 0f, side)) }
        rule.runOnUiThread { dispatcher.dispatchOnBackProgressed(BackEventCompat(100f, 100f, fraction, side)) }
        if (!rule.mainClock.autoAdvance) rule.mainClock.advanceTimeBy(64)
        rule.waitForIdle()
    }

    @Test fun cancelledPreviewRewindsAndCanBeGrabbedAgainBeforeItSettles() {
        render()
        drag(.7f)
        rule.runOnIdle { assertEquals(.7f, position.value, .01f) }
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
            rule.mainClock.advanceTimeBy(80)
            rule.runOnIdle {
                assertEquals("detail", pose.currentState)
                assertTrue(position.value > 0f && position.value < .7f)
            }
            drag(.35f, BackEventCompat.EDGE_RIGHT)
            rule.mainClock.advanceTimeBy(320)
            rule.runOnIdle {
                assertEquals(-1f, edge, 0f)
                assertEquals(.35f, position.value, .01f)
                assertTrue(pops.isEmpty())
            }
            rule.runOnUiThread { dispatcher.onBackPressed() }
            rule.mainClock.advanceTimeBy(64)
            rule.runOnIdle {
                assertTrue(position.value >= .35f && position.value < 1f)
                assertEquals(listOf("artist"), pops)
            }
        } finally { rule.mainClock.autoAdvance = true }
        rule.runOnIdle { assertEquals("artist", pose.currentState) }
    }

    @Test fun replacingOnlyTheParentInvalidatesTheGestureAndResetsThePreview() {
        render()
        drag(.6f)
        rule.runOnIdle { parent = "library" }
        rule.waitForIdle()
        rule.runOnUiThread { dispatcher.onBackPressed() }
        rule.runOnIdle {
            assertTrue(pops.isEmpty())
            assertEquals("detail", pose.targetState)
            assertEquals(0f, position.value, .01f)
        }
        drag(.5f)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        rule.runOnIdle { assertEquals(listOf("library"), pops) }
    }

    @Test fun playerResumesItsOwnClockOnlyOnCommit() {
        render(player = true)
        drag(.65f)
        rule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        rule.runOnIdle {
            assertTrue(resumed.isEmpty())
            assertEquals("detail", pose.targetState)
            assertEquals(0f, position.value, .01f)
        }
        drag(.45f)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        rule.runOnIdle {
            assertEquals(.45f, resumed.single(), .01f)
            assertEquals(listOf("artist"), pops)
        }
    }

    @Test fun motionOffSkipsThePreviewAndStillDistinguishesCancelFromCommit() {
        render(motion = false)
        drag(.8f)
        rule.runOnIdle { assertEquals(0f, edge, 0f) }
        rule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        rule.runOnIdle { assertTrue(pops.isEmpty()) }
        drag(.5f)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        rule.runOnIdle {
            assertEquals(listOf("artist"), pops)
            assertEquals("artist", pose.currentState)
        }
    }

    @Test fun finishCompletesOnceBeforePopAndDoesNotRunOnCancel() {
        val calls = mutableListOf<String>()
        rule.setContent {
            CompositionLocalProvider(LocalPredictiveBack provides true) {
                NightBackHandler(true, { _, _ -> }, { calls += "restore" }, {
                    withFrameNanos { }
                    calls += "finish"
                }) { calls += "pop" }
            }
        }
        drag(.4f)
        rule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        rule.runOnIdle { assertEquals(listOf("restore"), calls) }
        drag(.6f)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        rule.runOnIdle { assertEquals(listOf("restore", "finish", "pop"), calls) }
    }

    @Test fun zeroOnlyGestureKeepsTheButtonCoverReturnToTheNestedParent() {
        lateinit var clock: PageClock<String>
        rule.setContent {
            CompositionLocalProvider(LocalPredictiveBack provides true) {
                val named = page
                val destination = if (named == "detail") parent else "library"
                val back = { pops.add(named); page = destination }
                clock = rememberPageClock(named, destination, true, back, true, { _, _ -> true }, { _, _ -> false })
                ArtworkPage(named, destination, true, back, playlistCover = { _, _ -> true }, clock = clock) {
                    Box(Modifier.size(120.dp).testTag(it))
                }
            }
        }
        // A restored stack may be reparented without changing the top visit.
        rule.runOnIdle { parent = "created" }
        rule.waitForIdle()
        drag(0f, BackEventCompat.EDGE_RIGHT)
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnUiThread { dispatcher.onBackPressed() }
            rule.mainClock.advanceTimeBy(128)
            rule.runOnIdle {
                assertTrue(clock.returning)
                assertEquals(0f, clock.direction.value, 0f)
                assertEquals("detail", clock.pages.currentState)
                assertEquals("created", clock.pages.targetState)
                assertEquals(listOf("detail"), pops)
            }
            rule.onNodeWithTag("detail").assertExists()
            rule.onNodeWithTag("created").assertExists()
        } finally { rule.mainClock.autoAdvance = true }
        rule.onNodeWithTag("detail").assertDoesNotExist()
        rule.onNodeWithTag("created").assertIsDisplayed()
    }

    @Test fun plainBackKeepsBothFramesAliveAndOnlyPopsOnce() {
        render()
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnUiThread {
                dispatcher.onBackPressed()
                dispatcher.onBackPressed()
            }
            rule.mainClock.advanceTimeBy(144)
            rule.runOnIdle {
                assertTrue(position.value > 0f && position.value < 1f)
                assertEquals(listOf("artist"), pops)
                assertEquals(0f, edge, 0f)
            }
        } finally { rule.mainClock.autoAdvance = true }
        rule.runOnIdle { assertEquals("artist", pose.currentState) }
    }

    @Test fun dialogOwnsTheGestureAndAnimatesEvenWithoutSamples() {
        lateinit var window: OnBackPressedDispatcher
        rule.setContent {
            CompositionLocalProvider(LocalPredictiveBack provides true) {
                if (page == "detail") NightDialog({
                    pops.add(page)
                    page = "artist"
                }) {
                    window = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
                    Box(Modifier.size(160.dp).testTag("dialog"))
                }
            }
        }
        val panel = rule.onNodeWithTag("dialog")
        val origin = panel.getUnclippedBoundsInRoot()
        rule.runOnIdle { assertNotSame(dispatcher, window) }
        rule.runOnUiThread { window.dispatchOnBackStarted(BackEventCompat(0f, 100f, 0f, BackEventCompat.EDGE_RIGHT)) }
        rule.runOnUiThread { window.dispatchOnBackProgressed(BackEventCompat(100f, 100f, .4f, BackEventCompat.EDGE_RIGHT)) }
        rule.waitForIdle()
        assertTrue(panel.getUnclippedBoundsInRoot().left < origin.left)
        rule.runOnUiThread { window.dispatchOnBackCancelled() }
        rule.waitForIdle()
        assertEquals(origin, panel.getUnclippedBoundsInRoot())
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnUiThread { window.onBackPressed() }
            rule.mainClock.advanceTimeBy(64)
            assertNotEquals(origin, panel.getUnclippedBoundsInRoot())
            rule.runOnIdle { assertTrue(pops.isEmpty()) }
        } finally { rule.mainClock.autoAdvance = true }
        panel.assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("detail"), pops) }
    }
}
