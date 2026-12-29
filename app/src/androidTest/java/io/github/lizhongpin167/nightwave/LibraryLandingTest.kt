package io.github.lizhongpin167.nightwave

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.orbit.*
import io.github.lizhongpin167.nightwave.provider.MusicSource
import io.github.lizhongpin167.nightwave.provider.SpotifyProvider
import io.github.lizhongpin167.nightwave.ui.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class LibraryLandingTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun platformStripDoesNotMoveWithIncomingShelf() {
        val offset = mutableFloatStateOf(1f)
        val nav = LibraryNavigation(MusicSource.SPOTIFY, 1, offset, MusicSource.LOCAL) {}
        rule.setContent {
            CompositionLocalProvider(LocalLibraryNavigation provides nav) {
                LibraryLanding { Box(Modifier.fillMaxSize().testTag("shelf")) }
            }
        }
        fun bounds(id: String) = rule.onNodeWithTag(id).getUnclippedBoundsInRoot()
        val strip = bounds("library-switcher")
        val initial = bounds("shelf")
        rule.runOnIdle { offset.floatValue = .5f }
        assertEquals(strip, bounds("library-switcher"))
        val middle = bounds("shelf")
        rule.runOnIdle { offset.floatValue = 0f }
        assertEquals(strip, bounds("library-switcher"))
        val end = bounds("shelf")
        assertTrue(initial.left > middle.left && middle.left > end.left)
    }

    @Test fun spotifyFirstFrameNeverComposesSetupWhileCheckingTheAccount() {
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
        // Never start OAuth or a network session. The fixture has no saved grant.
        assumeTrue(!rule.activity.getSharedPreferences("nw_spotify_config", 0).contains("sealed"))
        val nav = LibraryNavigation(MusicSource.SPOTIFY, 1, mutableFloatStateOf(0f), MusicSource.LOCAL) {}
        val c = rule.runOnIdle { OrbitController(rule.activity) {} }
        val provider = SpotifyProvider(c)
        try {
            rule.runOnIdle {
                c.push(io.github.lizhongpin167.nightwave.orbit.Row("A", "B", "spotify:album:a"))
                c.selectTab(1)
                assertNull(c.trail.current)
            }
            rule.setContent {
                CompositionLocalProvider(LocalLibraryNavigation provides nav) {
                    OnlineHost(provider, c, Appearance(motion = false))
                }
            }
            rule.onNodeWithTag("spotify-restoring").assertIsDisplayed()
            rule.onNodeWithTag("spotify-setup").assertDoesNotExist()
            val initial = rule.onNodeWithTag("library-switcher").getUnclippedBoundsInRoot()
            rule.runOnIdle { provider.start() }
            rule.onNodeWithTag("spotify-restoring").assertDoesNotExist()
            rule.onNodeWithTag("spotify-setup").assertIsDisplayed()
            assertEquals(initial, rule.onNodeWithTag("library-switcher").getUnclippedBoundsInRoot())
        } finally {
            rule.runOnIdle { provider.release() }
        }
    }
}
