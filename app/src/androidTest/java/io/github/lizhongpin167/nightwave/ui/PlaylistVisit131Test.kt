package io.github.lizhongpin167.nightwave.ui

import android.os.Build
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*

/** No account or playback. Exercise real page transitions, state saving and lazy measurement. */
class PlaylistVisit131Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dispatcher get() = rule.activity.onBackPressedDispatcher
    private val directory = LibraryDetail()
    private val list = LibraryDetail(playlist = "A")
    private val artist = list.copy(artist = "B")
    private var current by mutableStateOf(directory)
    private var loading by mutableStateOf(false)
    private lateinit var visible: LazyListState

    @Before fun isolated() {
        Assume.assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    private fun render(motion: Boolean) {
        rule.setContent {
            val visits = rememberSaveableStateHolder()
            val shown = current
            val parent = shown.parent(null)
            CompositionLocalProvider(LocalNightMotion provides remember { NightMotion(motion) },
                LocalPredictiveBack provides motion) {
                ArtworkPage(shown, parent, true, { if (current == shown) current = parent },
                    playlistCover = { a, b -> a.playlist != b.playlist },
                    artistLift = { a, b -> a.playlist == b.playlist && a.playlistArtist != b.playlistArtist }) { page ->
                    visits.SaveableStateProvider(page.toString()) {
                        val waiting = page == list && loading
                        val scroll = rememberVisitScroll(waiting)
                        SideEffect { if (page == current) visible = scroll }
                        LazyColumn(Modifier.fillMaxSize().testTag(page.toString()), state = scroll) {
                            items(if (waiting) 1 else 200) {
                                Box(Modifier.fillMaxWidth().height(54.dp).clickable {
                                    current = if (page == directory) list else artist
                                })
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun position(page: LibraryDetail, index: Int, offset: Int) {
        rule.onNodeWithTag(page.toString()).assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(page, current)
            assertEquals(index, visible.firstVisibleItemIndex)
            assertEquals(offset, visible.firstVisibleItemScrollOffset)
        }
    }

    private fun enter(page: LibraryDetail, index: Int, offset: Int) {
        rule.runOnIdle { visible.requestScrollToItem(index, offset) }
        position(page, index, offset)
        rule.onNodeWithTag(page.toString()).performTouchInput { click() }
        rule.waitForIdle()
    }

    @Test fun cancelledReturnThenReloadKeepsBothParentOffsets() {
        render(true)
        enter(directory, 41, 9)
        enter(list, 76, 17)
        rule.runOnIdle { visible.requestScrollToItem(23, 6) }
        position(artist, 23, 6)
        val event = BackEventCompat(120f, 340f, .55f, BackEventCompat.EDGE_LEFT)
        rule.runOnUiThread { dispatcher.dispatchOnBackStarted(event) }
        rule.waitForIdle()
        rule.runOnUiThread { dispatcher.dispatchOnBackProgressed(event) }
        rule.waitForIdle()
        rule.onNodeWithTag(list.toString()).assertExists()
        rule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        position(artist, 23, 6)
        rule.runOnIdle { loading = true }
        rule.runOnUiThread { dispatcher.onBackPressed() }
        position(list, 0, 0)
        rule.runOnIdle { loading = false }
        position(list, 76, 17)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        position(directory, 41, 9)
    }

    @Test fun disabledMotionRetainsBothParentOffsets() {
        render(false)
        enter(directory, 31, 8)
        enter(list, 42, 13)
        position(artist, 0, 0)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        position(list, 42, 13)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        position(directory, 31, 8)
    }
}
