package io.github.lizhongpin167.nightwave

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.orbit.coverTravel
import io.github.lizhongpin167.nightwave.ui.*
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Rule
import org.junit.Test

class AnchoredAlbumTest {
    @get:Rule val compose = createComposeRule()

    @Test fun albumAndGridStayInViewportInBothDirections() {
        Assume.assumeTrue(Build.HARDWARE in setOf("goldfish", "ranchu") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
        val route = mutableStateOf("grid")
        var active: TabArtTrip? = null
        compose.setContent {
            Box(Modifier.size(280.dp, 180.dp).testTag("viewport").background(Color.Black)) {
                ArtworkPage(route.value, "grid", true, { route.value = "grid" },
                    anchored = { from, to -> from == "album" || to == "album" }) { shown ->
                    val grid = shown == "grid"
                    val trip = LocalTabArtwork.current?.trip
                    SideEffect { if (trip != null) active = trip }
                    Box(Modifier.fillMaxSize().testTag(shown),
                        contentAlignment = if (grid) Alignment.BottomEnd else Alignment.TopStart) {
                        Box(Modifier.size(if (grid) 44.dp else 124.dp)
                            .coverTravel("album:fixture").background(Color.Cyan))
                    }
                }
            }
        }
        val viewport = compose.onNodeWithTag("viewport")
        val bounds = viewport.fetchSemanticsNode().boundsInRoot
        compose.mainClock.autoAdvance = false
        fun checkTrip(from: String, to: String) {
            compose.runOnIdle { active = null; route.value = to }
            var checked = 0
            repeat(12) {
                compose.mainClock.advanceTimeByFrame()
                // Force a draw on every tick: the shared layer is recorded by drawWithContent.
                val image = viewport.captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
                val progress = compose.runOnIdle {
                    active?.pair("album:fixture")?.first?.page?.hidden?.value
                } ?: return@repeat
                if (progress !in 0.1f..0.9f) return@repeat
                for (tag in listOf(from, to)) {
                    val page = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
                    assertEquals("$tag moved at $progress ($from -> $to)", bounds, page)
                }
                val cyan = (0 until image.height step 4).any { y ->
                    (0 until image.width step 4).any { x ->
                        val p = image.getPixel(x, y)
                        (p and 255) > 190 && (p shr 8 and 255) > 190 && (p shr 16 and 255) < 32
                    }
                }
                assertTrue("Cover disappeared at $progress ($from -> $to)", cyan)
                checked++
            }
            assertTrue("Missing intermediate frames: $from -> $to ($checked)", checked >= 2)
            compose.mainClock.advanceTimeBy(800)
            compose.onNodeWithTag(to).assertIsDisplayed()
            compose.onNodeWithTag(from).assertDoesNotExist()
        }
        try {
            checkTrip("grid", "album")
            checkTrip("album", "grid")
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }
}
