package io.github.lizhongpin167.nightwave.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.Playlist
import io.github.lizhongpin167.nightwave.data.Track
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.Locale
import java.util.UUID

/** Actual Home -> playlist -> artist -> playlist -> Home, on an isolated offline emulator. */
class HomeJourneyTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun returnToBothAnchors() {
        Assume.assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
        val model = rule.runOnUiThread { ViewModelProvider(rule.activity)[PlayerModel::class.java] }
        val app = model.app
        val dao = app.repository.dao
        val id = UUID.randomUUID().toString()
        val rows = List(72) { index ->
            Track("$id-$index", "local", path = "fixture-$index", title = "Session " + index.toString().padStart(2, '0'),
                artist = if (index % 2 == 0) "Blue Test" else "Orange Test", album = "Samples", duration = 120000,
                cover = "android.resource://${app.packageName}/${R.drawable.voyage_1}", recent = index.toLong(),
                favorite = index % 3 == 0)
        }
        val list = Playlist(id, "local", "Night Run", JSONArray(rows.map { it.id }).toString())
        fun shot(name: String) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            instrumentation.waitForIdleSync()
            val frame = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            File(app.cacheDir, "qq104-journey-$name.png").outputStream().use { check(frame.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
        fun transition(label: String, tap: () -> Unit) {
            rule.mainClock.autoAdvance = false
            try {
                tap()
                rule.mainClock.advanceTimeBy(32)
                // Past the popup's exit, still halfway through the page animation.
                rule.mainClock.advanceTimeBy(176)
                shot(label)
            } finally {
                rule.mainClock.autoAdvance = true
            }
            rule.waitForIdle()
        }
        fun back() {
            rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
            rule.waitForIdle()
        }
        // A narrow window recycles the first card during scrollToNode. Match
        // the list itself, never an off-screen descendant or its horizontal shelf.
        fun vertical() = rule.onNode(hasScrollToIndexAction() and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        try {
            runBlocking {
                app.repository.initialize()
                dao.saveTracks(rows)
                dao.savePlaylist(list)
            }
            rule.waitUntil(12000) { model.tracks.value?.any { it.id == rows.last().id } == true &&
                model.lists.value?.any { it.id == id } == true && model.sources.value.any { it.id == "local" } }
            val c = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(Language.ZH.tag)) }
            val lang = UiLanguage(Language.ZH, Language.ZH, app.createConfigurationContext(c).resources) {}
            rule.setContent {
                NightWaveTheme(Appearance(), "") { _, _, _ ->
                    CompositionLocalProvider(LocalLanguage provides lang, LocalNightMotion provides NightMotion(true)) {
                        NightWave(model)
                    }
                }
            }
            rule.waitForIdle()
            rule.onNodeWithText("夜航漫游").assertIsDisplayed()
            val home = vertical()
            shot("01-home")
            home.performScrollToNode(hasText(list.name))
            val card = rule.onNodeWithText(list.name).performScrollTo().assertIsDisplayed()
            rule.waitForIdle()
            val cardTop = card.getUnclippedBoundsInRoot().top
            shot("02-card")
            transition("02-to-list") { card.performClick() }
            shot("03-playlist")
            rule.onNodeWithText("Session 00").assertIsDisplayed()
            vertical().performScrollToIndex(42)
            rule.waitForIdle()
            val anchor = rule.onNodeWithText("Session 44").assertIsDisplayed()
            val offset = anchor.getUnclippedBoundsInRoot().top
            shot("04-scrolled")
            val centre = anchor.fetchSemanticsNode().boundsInRoot.center.y
            val menus = rule.onAllNodesWithContentDescription("歌曲操作")
            val nearest = menus.fetchSemanticsNodes().indices.minByOrNull { index ->
                kotlin.math.abs(menus[index].fetchSemanticsNode().boundsInRoot.center.y - centre)
            } ?: error("No song menu")
            menus[nearest].performClick()
            rule.waitForIdle()
            val showArtist = rule.onNodeWithText("查看歌手").assertIsDisplayed()
            transition("04-to-artist") { showArtist.performClick() }
            shot("05-artist")
            rule.onNodeWithText("Session 00").assertIsDisplayed()
            rule.onNodeWithText("Session 01").assertDoesNotExist()
            transition("05-to-parent") { back() }
            shot("06-restored")
            assertEquals(offset, anchor.assertIsDisplayed().getUnclippedBoundsInRoot().top)
            transition("06-to-home") { back() }
            shot("07-home-restored")
            assertEquals(cardTop, card.assertIsDisplayed().getUnclippedBoundsInRoot().top)
            rule.onNodeWithContentDescription("编辑歌单").assertDoesNotExist()
        } finally {
            runBlocking {
                dao.deletePlaylist(id)
                rows.forEach { dao.deleteTrack(it.id) }
            }
        }
    }
}
