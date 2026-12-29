@file:OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package io.github.lizhongpin167.nightwave.orbit

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import io.github.lizhongpin167.nightwave.ui.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Rule
import org.junit.Test

/** App-bundled illustration only. No account, controller, playlist service or playback. */
class OrbitPlaylistStage131Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun duplicateRailDoesNotStealTheShortcutOnEntryOrTabletReturn() {
        Assume.assumeTrue(Build.HARDWARE in setOf("goldfish", "ranchu") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val cover = "android.resource://${app.packageName}/${R.drawable.voyage_1}"
        val row = Row("Example list", "Owner", "spotify:playlist:" + "a".repeat(22), cover)
        val key = requireNotNull(row.playlistKey(PlaylistEntry.SHORTCUT))
        val lang = UiLanguage(Language.SYSTEM, Language.EN, app.resources) {}
        var detail by mutableStateOf(false)
        var width by mutableIntStateOf(360)
        lateinit var trip: TabArtTrip
        rule.setContent {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val px = minOf(2.5f, constraints.maxWidth.toFloat() / width, constraints.maxHeight / 720f)
                CompositionLocalProvider(LocalDensity provides Density(px, 1.1f), LocalLanguage provides lang,
                    LocalNightMotion provides remember { NightMotion(true) }) {
                    MaterialTheme {
                        SharedTransitionLayout(Modifier.size(width.dp, 720.dp)) {
                            // Like BrowseHost, the outer visibility remains active for editable playlists.
                            AnimatedVisibility(visible = true) {
                                CompositionLocalProvider(LocalArt provides Links(this@SharedTransitionLayout, this)) {
                                    ArtworkPage(detail, false, true, { detail = false },
                                        playlistCover = { a, b -> a != b }) { opened ->
                                        val host = LocalTabArtwork.current
                                        if (host != null) SideEffect { trip = host.trip }
                                        if (!opened) Column {
                                            QuickTile(row, Modifier.fillMaxWidth().testTag("shortcut")) { detail = true }
                                            PlaylistRail(listOf(row), false, PlaylistEntry.HOME) { error("Wrong card") }
                                        } else {
                                            val scroll = rememberLazyListState()
                                            PlaylistCoverFrame(cover, scroll, null) {
                                                LazyColumn(Modifier.fillMaxSize().readingPane(width >= 600), state = scroll,
                                                    contentPadding = PaddingValues(19.dp, 6.dp, 19.dp, 14.dp)) {
                                                    item {
                                                        CollectionBanner(row, false, 42, row.playlistArt(key)) {
                                                            Text("Actions")
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        fun checkFlight(returning: Boolean) {
            rule.mainClock.advanceTimeBy(112)
            rule.waitForIdle()
            rule.mainClock.advanceTimeBy(32)
            rule.runOnIdle {
                assertEquals(returning, trip.playlistReturn)
                val (a, b) = requireNotNull(trip.pair(key))
                assertEquals(returning, requireNotNull(a.bounds).width > requireNotNull(b.bounds).width)
                assertNull(trip.pair(requireNotNull(row.playlistKey(PlaylistEntry.HOME))))
            }
            rule.mainClock.advanceTimeBy(620)
        }
        fun art() = rule.onNodeWithTag("playlist-full-cover").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        fun title() = rule.onNodeWithText(row.title).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        try {
            rule.onNodeWithTag("shortcut").performClick()
            checkFlight(false)
            rule.mainClock.autoAdvance = true
            assertTrue(art().bottom < title().top)
            rule.runOnIdle { width = 980 }
            assertTrue(art().right < title().left)
            rule.onNodeWithText("Actions").assertIsDisplayed()
            rule.mainClock.autoAdvance = false
            rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
            checkFlight(true)
            rule.onNodeWithTag("shortcut").assertIsDisplayed()
        } finally { rule.mainClock.autoAdvance = true }
    }
}
