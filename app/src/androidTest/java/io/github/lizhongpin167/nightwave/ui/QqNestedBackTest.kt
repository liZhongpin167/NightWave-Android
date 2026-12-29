package io.github.lizhongpin167.nightwave.ui

import android.os.Build
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.test.platform.app.InstrumentationRegistry
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.provider.qq.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.*
import org.junit.Assert.*

/** Exercise the real QQ section, tapped row and back dispatcher, without an account. */
class QqNestedBackTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val dispatcher get() = rule.activity.onBackPressedDispatcher
    private val gateway = QqGateway("qqmusic:back") { error("Unexpected service call") }
    private val lists = List(60) { index ->
        MusicPlaylistSummary(MusicResourceId(MusicSource.QQMusic, "id$index"), "List $index", dirId = index + 1)
    }
    private val target = lists[23]
    private val released = mutableListOf<String>()
    private lateinit var hub: QqHub
    private lateinit var section: String
    private lateinit var detail: QqPlace
    private var returningPage: TabArtPage? = null
    private var route by mutableStateOf("")

    @Before fun isolated() {
        Assume.assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    private fun openScrolledList(predictive: Boolean) {
        rule.setContent {
            val vm: QqLibrary = viewModel()
            val player: PlayerModel = viewModel()
            val pages = rememberSaveableStateHolder()
            val root = rememberLazyListState()
            hub = remember(vm) {
                // Leave owner unset so open() cannot start an account read.
                @Suppress("UNCHECKED_CAST")
                val seed = QqLibrary::class.java.getDeclaredField("state").apply { isAccessible = true }
                    .get(vm) as MutableStateFlow<QqScreen>
                seed.value = QqScreen(QqStep.LIBRARY, gateway = gateway, shelf = QqShelf(lists = lists),
                    opened = target, songs = List(120) { i ->
                        Track("qqmusic:test$i", gateway.owner, path = "", title = "Song $i", artist = "Test")
                    })
                QqHub(vm, gateway, { released += it; pages.removeState(it) }, { route = it })
                    .apply { library(QqLibrarySection.MINE) }
            }
            val shown = route
            CompositionLocalProvider(LocalQqHub provides hub, LocalPredictiveBack provides predictive,
                LocalNightMotion provides remember { NightMotion(true) }) {
                ArtworkPage(shown, hub.parent(), true, { route = hub.pop(shown) },
                    playlistCover = hub::playlistCover) { screen ->
                    val art = LocalTabArtwork.current
                    if (art?.outgoing == true) SideEffect { returningPage = art }
                    pages.SaveableStateProvider(screen) {
                        val parent = hub.here(screen)?.fromPage.orEmpty()
                        CompositionLocalProvider(LocalCardPage provides screen, LocalCardParent provides parent) {
                            Box(Modifier.fillMaxSize().testTag("visit:$screen")) {
                                QqPage(vm, 1, screen, root, player, {}, false, {}, {}, true)
                            }
                        }
                    }
                }
            }
        }
        section = rule.runOnIdle { route }
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(24) // creation entry + index 23
        rule.onNodeWithText(target.title).assertIsDisplayed().performClick()
        detail = rule.runOnIdle { checkNotNull(hub.current) }
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(51)
        rule.runOnIdle {
            assertTrue(detail.compact)
            assertEquals(section, detail.fromPage)
            assertEquals(section, hub.parent())
            assertTrue(hub.playlistCover(detail.key, section))
            assertFalse(hub.playlistCover(detail.key, ""))
        }
    }

    private fun assertSectionRestored() {
        rule.runOnIdle {
            assertEquals(section, route)
            assertEquals(QqLibrarySection.MINE, hub.current?.section)
            assertEquals(listOf(detail.key), released)
            assertTrue(detail.compact)
        }
        rule.onNodeWithText(target.title).assertIsDisplayed()
        rule.onNodeWithTag("visit:" + detail.key).assertDoesNotExist()
    }

    @Test fun previewCancelThenCommitRevealsTheSectionNotTheLibrary() {
        openScrolledList(true)
        val page = rule.onNodeWithTag("visit:" + detail.key)
        val origin = page.getUnclippedBoundsInRoot()
        for (edge in listOf(BackEventCompat.EDGE_LEFT, BackEventCompat.EDGE_RIGHT)) {
            rule.runOnUiThread { dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 200f, 0f, edge)) }
            rule.runOnUiThread { dispatcher.dispatchOnBackProgressed(BackEventCompat(120f, 200f, .55f, edge)) }
            rule.waitForIdle()
            rule.onNodeWithTag("visit:$section").assertExists()
            rule.onNodeWithTag("visit:").assertDoesNotExist()
            val shift = if (edge == BackEventCompat.EDGE_LEFT) .55f else -.55f
            assertEquals(origin.left.value + (origin.right.value - origin.left.value) * shift,
                page.getUnclippedBoundsInRoot().left.value, 2f)
            rule.runOnIdle {
                assertSame(detail, hub.current)
                assertTrue(detail.compact)
                assertTrue(released.isEmpty())
            }
            if (edge == BackEventCompat.EDGE_LEFT) {
                rule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
                rule.waitForIdle()
                assertEquals(origin, page.getUnclippedBoundsInRoot())
                rule.onNodeWithTag("visit:$section").assertDoesNotExist()
                rule.onNodeWithText("Song 50").assertIsDisplayed()
            } else rule.runOnUiThread { dispatcher.onBackPressed() }
        }
        assertSectionRestored()
    }

    @Test fun ordinaryBackKeepsBothPagesAliveDuringReturn() {
        openScrolledList(false)
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnUiThread { dispatcher.onBackPressed() }
            rule.mainClock.advanceTimeBy(160)
            rule.onNodeWithTag("visit:" + detail.key).assertExists()
            rule.onNodeWithTag("visit:$section").assertExists()
            rule.onNodeWithTag("visit:").assertDoesNotExist()
            rule.runOnIdle {
                val art = checkNotNull(returningPage)
                assertEquals(true, art.trip.playlistReturn)
                assertTrue(art.hidden.value in 0.01f..0.99f)
            }
        } finally {
            rule.mainClock.autoAdvance = true
        }
        assertSectionRestored()
    }
}
