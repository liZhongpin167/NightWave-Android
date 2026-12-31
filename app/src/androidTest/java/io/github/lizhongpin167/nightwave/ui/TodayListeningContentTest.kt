package io.github.lizhongpin167.nightwave.ui

import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.playback.ListeningDay
import io.github.lizhongpin167.nightwave.playback.ListeningSong
import org.junit.*
import org.junit.Assert.*
import java.time.LocalDate
import java.util.Locale

/** Synthetic snapshots only. No recorder, playback, account, storage or system language changes. */
class TodayListeningContentTest {
    @get:Rule val rule = createComposeRule()
    private val date = LocalDate.of(2026, 1, 5)
    private val song = ListeningSong("first", "local", "Blue Hour", "NightWave", 61_000, 71_000)

    @Before fun isolated() {
        Assume.assumeTrue(Build.HARDWARE in setOf("goldfish", "ranchu") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    @Composable private fun Window(day: ListeningDay, width: Int, scale: Float, lang: Language,
                                   openEntry: (() -> Unit)? = null) {
        val context = LocalContext.current
        val language = remember(context, lang) {
            val config = Configuration(context.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(lang.tag))
            }
            UiLanguage(lang, lang, context.createConfigurationContext(config).resources) {}
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val px = minOf(constraints.maxWidth.toFloat() / width, constraints.maxHeight / 720f)
            CompositionLocalProvider(LocalLanguage provides language, LocalDensity provides Density(px, scale)) {
                MaterialTheme {
                    Box(Modifier.size(width.dp, 720.dp)) {
                        if (openEntry != null) TodayListeningRow(day.songCount, openEntry)
                        else TodayListeningContent(day) {}
                    }
                }
            }
        }
    }

    @Test fun entryShowsOnlySongCountAndOpensTheSummaryWithDuration() {
        val day = ListeningDay(date, listOf(song))
        var opened by mutableStateOf(false)
        rule.setContent {
            if (opened) Window(day, 360, 1f, Language.EN)
            else Window(day, 360, 1f, Language.EN) { opened = true }
        }
        rule.onNodeWithText("1 song").assertIsDisplayed()
        rule.onNodeWithText("1:01", substring = true).assertDoesNotExist()
        rule.onNodeWithText("1 song").performClick()
        rule.onNodeWithText("Total listening time").assertIsDisplayed()
        rule.onAllNodesWithText("1:01").assertCountEquals(2)
    }

    @Test fun phoneAndTabletShowRealTimesAndNoPlaybackAction() {
        val earlier = song.copy(key = "second", sourceId = "spotify", title = "Waves",
            listenedMs = 10_000, lastPlayedAtMs = 10_000)
        val day = ListeningDay(date, listOf(song, earlier))
        var narrow by mutableStateOf(true)
        rule.setContent {
            if (narrow) Window(day, 300, 1.3f, Language.ZH) else Window(day, 620, 1f, Language.EN)
        }
        fun bounds(text: String) = rule.onNodeWithText(text, useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        rule.onNodeWithText("今日听歌").assertIsDisplayed()
        rule.onNodeWithText("2 首").assertIsDisplayed()
        rule.onNodeWithText("1:11").assertIsDisplayed()
        rule.onNodeWithText("最近播放").assertIsDisplayed()
        rule.onNodeWithText("在同一音源重听", substring = true).assertDoesNotExist()
        rule.onNodeWithText("圆环表示", substring = true).assertDoesNotExist()
        rule.onNode(hasText("Blue Hour") and hasClickAction()).assertDoesNotExist()
        assertTrue(bounds("Blue Hour").top < bounds("Waves").top)
        assertTrue(bounds("NightWave · 本机音乐").bottom <= bounds("1:01").top)
        rule.runOnIdle { narrow = false }
        rule.onNodeWithText("2 songs").assertIsDisplayed()
        rule.onNodeWithText("Recently Played").assertIsDisplayed()
        rule.onNodeWithText("Replays from", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Rings show", substring = true).assertDoesNotExist()
        rule.onNodeWithText("NightWave · Spotify").assertIsDisplayed()
        assertTrue(bounds("Waves").right < bounds("0:10").left)
    }

    @Test fun kugouAndPrivateServersKeepDifferentLabelsAcrossLanguages() {
        val day = ListeningDay(date, listOf(
            song.copy(sourceId = "kugou"),
            song.copy(key = "another", sourceId = "server", title = "Private")
        ))
        var language by mutableStateOf(Language.ZH)
        rule.setContent { Window(day, 620, 1f, language) }
        rule.onNodeWithText("NightWave · 酷狗音乐").assertIsDisplayed()
        rule.runOnIdle { language = Language.EN }
        rule.onNodeWithText("NightWave · KuGou Music").assertIsDisplayed()
        rule.onNodeWithText("NightWave · Server").assertIsDisplayed()
        rule.onNodeWithText("2 songs").assertIsDisplayed()
    }

    @Test fun aTickAndAnotherSongKeepTheScrollAnchorButMidnightClearsIt() {
        val songs = List(80) { i -> song.copy(key = "row:$i", title = "Song $i", lastPlayedAtMs = 71_000L - i) }
        var day by mutableStateOf(ListeningDay(date, songs))
        rule.setContent { Window(day, 360, 1f, Language.ZH) }
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(42)
        fun anchor() = rule.onNodeWithText("Song 41").assertIsDisplayed().fetchSemanticsNode().boundsInRoot.top
        val before = anchor()
        rule.runOnIdle {
            day = day.copy(songs = listOf(songs.first().copy(listenedMs = 62_000)) + songs.drop(1))
        }
        assertEquals(before, anchor(), 1f)
        rule.runOnIdle { day = day.copy(songs = listOf(song) + day.songs) }
        assertEquals(before, anchor(), 1f)
        rule.runOnIdle { day = ListeningDay(date.plusDays(1)) }
        rule.onNodeWithText("今天还没听歌").assertIsDisplayed()
        rule.onNodeWithText("0:00").assertIsDisplayed()
        rule.onNodeWithText("Song 41").assertDoesNotExist()
    }
}
