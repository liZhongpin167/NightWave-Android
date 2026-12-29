package io.github.lizhongpin167.nightwave.ui

import android.os.Build
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Source
import io.github.lizhongpin167.nightwave.data.Track
import org.junit.Assume
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class LibraryQueryBackTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun searchPreviewsUnfilteredLibraryWithoutSavingUntilCommit() {
        Assume.assumeTrue(Build.HARDWARE in setOf("goldfish", "ranchu") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
        val model = rule.runOnUiThread { ViewModelProvider(rule.activity)[PlayerModel::class.java] }
        val page = rule.activity.getSharedPreferences("isolated-library-query-back", 0)
        page.edit().clear().putString("source", "local").putString("search", "River").apply()
        val songs = listOf("River", "Ocean").map { Track(it, "local", path = it, title = it, artist = "Demo") }
        var exits = 0
        rule.setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalPredictiveBack provides true) {
                    BackHandler { exits++ }
                    LibraryPager(songs, listOf(Source("local", "Device", "LOCAL")), emptyList(), model,
                        page, true, true, {}, {}, {}, null, { exits++ }) {}
                }
            }
        }
        val dispatcher = rule.activity.onBackPressedDispatcher
        fun drag(edge: Int) {
            rule.runOnUiThread { dispatcher.dispatchOnBackStarted(BackEventCompat(0f, 200f, 0f, edge)) }
            rule.runOnUiThread { dispatcher.dispatchOnBackProgressed(BackEventCompat(90f, 200f, .5f, edge)) }
            rule.waitForIdle()
        }
        val hidden = rule.onNodeWithText("Ocean")
        hidden.assertDoesNotExist()
        drag(BackEventCompat.EDGE_LEFT)
        hidden.assertExists()
        assertEquals("River", page.getString("search", null))
        rule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        hidden.assertDoesNotExist()
        assertEquals("River", page.getString("search", null))
        drag(BackEventCompat.EDGE_RIGHT)
        hidden.assertExists()
        rule.runOnUiThread { dispatcher.onBackPressed() }
        hidden.assertIsDisplayed()
        assertEquals("", page.getString("search", null))
        assertEquals(0, exits)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        rule.runOnIdle { assertEquals(1, exits) }
    }
}
