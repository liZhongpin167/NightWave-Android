package io.github.lizhongpin167.nightwave.ui

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.orbit.coverTravel
import org.junit.*
import org.junit.Assert.*
import java.util.Locale

/** Synthetic rows, app-bundled artwork and local click counters; no PlayerModel or media service. */
class LocalCollectionStage131Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Before fun isolated() {
        Assume.assumeTrue(Build.HARDWARE in setOf("goldfish", "ranchu") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    @Test fun titleGetsItsOwnLineAndActionsRemainReachableOnPhoneAndTablet() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val cfg = Configuration(app.resources.configuration).apply { setLocale(Locale.ENGLISH) }
        val lang = UiLanguage(Language.EN, Language.EN, app.createConfigurationContext(cfg).resources) {}
        val title = "Full album title, second edition"
        val play = lang.res.getString(R.string.s_play_all)
        val download = lang.res.getString(R.string.download_all)
        var width by mutableIntStateOf(360)
        var available by mutableStateOf(true)
        val taps = mutableListOf<String>()
        val save: () -> Unit = { taps += "download" }
        rule.setContent {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val px = minOf(2.5f, constraints.maxWidth.toFloat() / width, constraints.maxHeight / 760f)
                CompositionLocalProvider(LocalDensity provides Density(px, 1.3f), LocalLanguage provides lang,
                    LocalNightMotion provides remember { NightMotion(false) }) {
                    MaterialTheme {
                        Box(Modifier.size(width.dp, 760.dp).testTag("window")) {
                            Column(Modifier.fillMaxSize().readingPane(width >= 600).padding(horizontal = 16.dp)) {
                                LocalCollectionHeader(title, "Artist · NAS", "", "album:fixture", null,
                                    available, { taps += "play" }, if (available) save else null)
                            }
                        }
                    }
                }
            }
        }
        fun bounds(label: String) = rule.onNodeWithText(label).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        fun artwork() = rule.onNodeWithTag("local-collection-cover").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val window = rule.onNodeWithTag("window").fetchSemanticsNode().boundsInRoot
        assertTrue(artwork().width > window.width * .5f)
        assertTrue(artwork().bottom < bounds(title).top)
        assertTrue(bounds(title).bottom < bounds(play).top)
        assertTrue(bounds(play).bottom < bounds(download).top)
        rule.onNodeWithText(play).performClick()
        rule.runOnIdle { width = 1040 }
        assertTrue(artwork().right < bounds(title).left)
        assertTrue(bounds(title).bottom < bounds(download).top)
        assertTrue(bounds(play).right < bounds(download).left)
        rule.onNodeWithText(download).performClick()
        rule.runOnIdle {
            assertEquals(listOf("play", "download"), taps)
            available = false
        }
        rule.onNodeWithText(play).assertIsNotEnabled()
        rule.onNodeWithText(download).assertDoesNotExist()
    }

    @Test fun playlistCoverTravelsBothWaysAndTheFrameLeavesControlsClickable() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val cover = "android.resource://${app.packageName}/${R.drawable.voyage_1}"
        val lang = UiLanguage(Language.SYSTEM, Language.EN, app.resources) {}
        val directory = LibraryDetail()
        val playlist = LibraryDetail(playlist = "fixture")
        var route by mutableStateOf(directory)
        var plays = 0
        lateinit var trip: TabArtTrip
        rule.setContent {
            CompositionLocalProvider(LocalNightMotion provides remember { NightMotion(true) },
                LocalLanguage provides lang) {
                MaterialTheme {
                    ArtworkPage(route, directory, true, { route = directory },
                        playlistCover = { from, to -> from.playlist != to.playlist }) { shown ->
                        val host = LocalTabArtwork.current
                        if (host != null) SideEffect { trip = host.trip }
                        if (shown.directory) {
                            Cover(cover, Modifier.size(58.dp).testTag("card")
                                .clickable { route = playlist }.coverTravel("playlist:fixture"))
                        } else {
                            val scroll = rememberLazyListState()
                            PlaylistCoverFrame(cover = cover, scroll = scroll, host = host) {
                                LazyColumn(Modifier.fillMaxSize().testTag("songs"), state = scroll) {
                                    item {
                                        LocalCollectionHeader("Mix", "NAS", cover, shown.artworkKey,
                                            host, true, { plays++ }, null)
                                    }
                                    items(50) { Box(Modifier.fillMaxWidth().height(64.dp)) }
                                }
                            }
                        }
                    }
                }
            }
        }
        fun checkTrip(returning: Boolean) {
            rule.mainClock.advanceTimeBy(112)
            rule.waitForIdle() // Let the outgoing endpoint record its layer before pairing.
            rule.mainClock.advanceTimeBy(32)
            rule.runOnIdle {
                assertEquals(returning, trip.playlistReturn)
                val (a, b) = requireNotNull(trip.pair("playlist:fixture"))
                assertEquals(returning, requireNotNull(a.bounds).width > requireNotNull(b.bounds).width)
            }
            rule.mainClock.advanceTimeBy(620)
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("card").performClick()
            checkTrip(false)
            rule.mainClock.autoAdvance = true
            rule.onNodeWithText(lang.res.getString(R.string.s_play_all)).performScrollTo().performTouchInput { click() }
            rule.runOnIdle { assertEquals(1, plays) }
            rule.onNodeWithTag("songs").performScrollToIndex(0)
            rule.onNodeWithTag("playlist-full-cover").assertIsDisplayed()
            rule.mainClock.autoAdvance = false
            rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
            checkTrip(true)
            rule.onNodeWithTag("card").assertIsDisplayed()
        } finally { rule.mainClock.autoAdvance = true }
    }

    @Test fun gridReturnsWithSameCardAndOffsetEvenAfterWindowChanges() {
        val prefs = rule.activity.getSharedPreferences("fixture-collection-131", Context.MODE_PRIVATE)
        val grid = LibraryDetail()
        val album = LibraryDetail("Title", "Artist", "nas")
        var route by mutableStateOf(grid)
        var columns by mutableIntStateOf(5)
        lateinit var shown: LazyListState
        rule.setContent {
            CompositionLocalProvider(LocalNightMotion provides remember { NightMotion(false) }) {
                ArtworkPage(route, route.parent(null), true, { route = grid },
                    playlistCover = { from, to -> from.album != to.album }) { detail ->
                    if (detail.directory) {
                        val scroll = rememberLibraryScroll(prefs, "grid", columns)
                        SideEffect { shown = scroll }
                        LazyColumn(state = scroll, modifier = Modifier.fillMaxSize().testTag("grid")) {
                            items(150) { Box(Modifier.fillMaxWidth().height(78.dp)) }
                        }
                    } else Box(Modifier.fillMaxSize().testTag("detail"))
                }
            }
        }
        fun checkRow(index: Int) {
            rule.onNodeWithTag("grid").assertIsDisplayed()
            rule.runOnIdle {
                assertEquals(index, shown.firstVisibleItemIndex)
                assertEquals(13, shown.firstVisibleItemScrollOffset)
            }
        }
        fun visit(nextColumns: Int, expected: Int) {
            rule.runOnIdle { route = album }
            rule.onNodeWithTag("detail").assertIsDisplayed()
            rule.onNodeWithTag("grid").assertDoesNotExist()
            rule.runOnIdle { columns = nextColumns }
            rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
            checkRow(expected)
        }
        rule.runOnIdle { shown.requestScrollToItem(24, 13) }
        checkRow(24)
        visit(5, 24)
        visit(3, 39) // 1 header + card 115 / 3
        visit(5, 24)
    }
}
