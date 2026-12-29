package io.github.lizhongpin167.nightwave

import android.os.Build
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.orbit.OrbitController
import io.github.lizhongpin167.nightwave.orbit.Row
import io.github.lizhongpin167.nightwave.ui.*
import org.junit.Assert.*
import org.junit.*

/** Exercise the same page transition with a manual clock, without accounts or the audio service. */
class BackMotion131Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dispatcher get() = rule.activity.onBackPressedDispatcher
    private var current by mutableStateOf("artist")
    private val taps = mutableListOf<String>()
    private val commits = mutableListOf<String>()

    @Before fun isolated() {
        Assume.assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    private fun render(motion: Boolean = true) {
        rule.setContent {
            val page = current
            val parent = if (page == "artist") "home" else "artist"
            CompositionLocalProvider(LocalNightMotion provides remember(motion) { NightMotion(motion) },
                LocalPredictiveBack provides true) {
                SlidePage(page, parent, page != "home", {
                    commits.add(page)
                    current = parent
                }) { shown ->
                    Box(Modifier.fillMaxSize().testTag(shown).clickable { taps.add(shown) })
                }
            }
        }
        rule.onNodeWithTag(current).assertIsDisplayed()
    }

    @Test fun albumRevisitedFromArtistHasThatArtistAsImmediateParent() {
        rule.runOnUiThread {
            val controller = OrbitController(rule.activity) {}
            try {
                val album = Row("Album A", "Artist B", "spotify:album:a")
                val artist = Row("Artist B", "Artist", "spotify:artist:b")
                controller.push(album)
                controller.push(artist)
                controller.push(album)
                val visits = controller.trail.entries.map { it.item }
                assertEquals(listOf(album, artist, album), visits)
                assertEquals(artist, visits[visits.lastIndex - 1])
            } finally {
                controller.release()
            }
        }
    }

    @Test fun outgoingArtistCannotStealTheNextTap() {
        render()
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { current = "album" }
            rule.mainClock.advanceTimeBy(80)
            val old = rule.onNodeWithTag("artist").fetchSemanticsNode().boundsInRoot
            assertTrue("Expected a visible part of the departing artist", old.width > 2f)
            rule.onRoot().performTouchInput { click(Offset(old.left + 1f, old.center.y)) }
            rule.runOnIdle { assertFalse("Click passed to outgoing artist", taps.contains("artist")) }
        } finally { rule.mainClock.autoAdvance = true }
        rule.onNodeWithTag("album").performTouchInput { click() }
        rule.runOnIdle { assertEquals("album", taps.last()) }
    }

    private fun seek(edge: Int) {
        val event = BackEventCompat(200f, 400f, .43f, edge)
        rule.runOnUiThread { dispatcher.dispatchOnBackStarted(event) }
        rule.waitForIdle()
        rule.runOnUiThread { dispatcher.dispatchOnBackProgressed(event) }
        rule.waitForIdle()
    }

    @Test fun gestureStartedBeforeANewVisitCannotPopTheNewVisit() {
        render()
        seek(BackEventCompat.EDGE_LEFT)
        rule.runOnIdle { current = "album" }
        rule.onNodeWithTag("album").assertIsDisplayed()
        rule.runOnUiThread { dispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.runOnIdle {
            assertTrue("Wrong gesture committed: $commits", commits.isEmpty())
            assertEquals("album", current)
        }
    }

    @Test fun cancelledLeftEdgeRestoresPositionThenRightEdgeReturnsOneLevel() {
        current = "album"
        render()
        val before = rule.onNodeWithTag("album").getUnclippedBoundsInRoot()
        seek(BackEventCompat.EDGE_LEFT)
        assertTrue(rule.onNodeWithTag("album").getUnclippedBoundsInRoot().left > before.left)
        rule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        rule.waitForIdle()
        assertEquals(before, rule.onNodeWithTag("album").getUnclippedBoundsInRoot())
        rule.runOnIdle { assertTrue(commits.isEmpty()) }
        seek(BackEventCompat.EDGE_RIGHT)
        assertTrue(rule.onNodeWithTag("album").getUnclippedBoundsInRoot().left < before.left)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        rule.onNodeWithTag("artist").assertIsDisplayed()
        rule.runOnIdle { assertEquals(listOf("album"), commits) }
    }

    @Test fun albumGestureSlidesTheWholeFrontPageEvenWhenTapNavigationSharesArtwork() {
        current = "album"
        rule.setContent {
            CompositionLocalProvider(LocalNightMotion provides remember { NightMotion(true) },
                LocalPredictiveBack provides true) {
                val page = current
                val parent = if (page == "album") "artist" else "home"
                ArtworkPage(page, parent, page != "home", { commits.add(page); current = parent },
                    playlistCover = { _, _ -> true }) { shown ->
                    Box(Modifier.fillMaxSize().testTag(shown))
                }
            }
        }
        val album = rule.onNodeWithTag("album", useUnmergedTree = true)
        val origin = album.getUnclippedBoundsInRoot()
        for (side in listOf(BackEventCompat.EDGE_LEFT, BackEventCompat.EDGE_RIGHT)) {
            seek(side)
            val progress = if (side == BackEventCompat.EDGE_LEFT) .43f else -.43f
            val bounds = album.getUnclippedBoundsInRoot()
            assertEquals(origin.left.value + (origin.right.value - origin.left.value) * progress, bounds.left.value, 2f)
            assertEquals((origin.right.value - origin.left.value), (bounds.right.value - bounds.left.value), 1f)
            rule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
            rule.waitForIdle()
            assertEquals(origin, album.getUnclippedBoundsInRoot())
        }
        rule.runOnIdle { assertTrue(commits.isEmpty()) }
        seek(BackEventCompat.EDGE_LEFT)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        rule.onNodeWithTag("artist").assertIsDisplayed()
        rule.runOnIdle { assertEquals(listOf("album"), commits) }
    }

    @Test fun disablingMotionStillPopsOnlyTheCurrentPage() {
        current = "playlist"
        render(motion = false)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        rule.onNodeWithTag("artist").assertIsDisplayed()
        rule.onNodeWithTag("playlist").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("playlist"), commits) }
    }
}
