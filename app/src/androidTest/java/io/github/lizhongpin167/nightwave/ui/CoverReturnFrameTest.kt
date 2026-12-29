package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class CoverReturnFrameTest {
    @get:Rule val rule = createComposeRule()

    private fun pixel(): Int {
        val picture = rule.onNodeWithTag("playlist-full-cover").captureToImage().asAndroidBitmap()
        return picture.getPixel(picture.width / 2, picture.height / 2)
    }

    @Test fun inheritedOwnerIsSharedDuringLoadingAndAfterDecode() {
        val frame = mutableStateOf<Bitmap?>(null)
        val parent = PlaylistImage("fixture-shared", frame, mutableStateOf(false))
        var inherited: PlaylistImage? = null
        rule.setContent {
            CompositionLocalProvider(LocalPlaylistImage provides parent) {
                val art = rememberPlaylistImage(parent.url)
                SideEffect { inherited = art }
                ImmersivePlaylistCover(parent.url, Modifier.size(128.dp))
            }
        }
        rule.onNodeWithTag("playlist-cover-fallback").assertDoesNotExist()
        rule.runOnIdle {
            assertSame(parent, inherited)
            frame.value = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        }
        assertEquals(Color.GREEN, pixel())
        rule.runOnIdle { assertSame(parent, inherited) }
    }

    @Test fun emptyPlayerPreviewAllowsRealMissingFileFailureAndLateRecovery() {
        val url = "file:///android_asset/nightwave-test-missing-cover-18725.png"
        val preview = mutableStateOf<Bitmap?>(null)
        rule.setContent {
            CompositionLocalProvider(LocalArtworkPreview provides (url to preview)) {
                val owner = rememberPlaylistImage(url)
                CompositionLocalProvider(LocalPlaylistImage provides owner) {
                    ImmersivePlaylistCover(url, Modifier.size(128.dp))
                }
            }
        }
        rule.waitUntil(timeoutMillis = 5_000) {
            rule.onAllNodesWithTag("playlist-cover-fallback").fetchSemanticsNodes().isNotEmpty()
        }
        rule.onNodeWithTag("playlist-cover-fallback").assertIsDisplayed()
        rule.runOnIdle {
            preview.value = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        }
        assertEquals(Color.BLUE, pixel())
        rule.onNodeWithTag("playlist-cover-fallback").assertDoesNotExist()
    }

    @Test fun remountHoldsRealPixelsUntilNewDecodeAndNeverBorrowsAnotherCover() {
        val original = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.CYAN) }
        val replacement = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }
        var leg by mutableIntStateOf(0)
        var url by mutableStateOf("fixture-a")
        val next = mutableStateOf<Bitmap?>(null)
        rule.setContent {
            CompositionLocalProvider(
                LocalCoverScope provides rememberCoroutineScope(),
                LocalCoverHandoff provides remember { CoverHandoff<Bitmap>() }
            ) {
                key(leg) {
                    val frame = if (leg == 0) remember { mutableStateOf<Bitmap?>(original) } else next
                    // Simulate an in-progress decode without racing a real failed request.
                    val edge = with(LocalDensity.current) { 248.dp.roundToPx().coerceIn(384, 960) }
                    val owner = PlaylistImage(url, transitionFrame(url, edge, frame))
                    CompositionLocalProvider(LocalPlaylistImage provides owner) {
                        ImmersivePlaylistCover(url, Modifier.size(128.dp))
                    }
                }
            }
        }
        assertEquals(Color.CYAN, pixel())
        rule.mainClock.autoAdvance = false
        try {
            rule.runOnIdle { leg++ }
            rule.mainClock.advanceTimeByFrame()
            assertEquals(Color.CYAN, pixel())
            rule.mainClock.advanceTimeBy(120)
            assertEquals(Color.CYAN, pixel())
            rule.runOnIdle { next.value = replacement }
            rule.mainClock.advanceTimeByFrame()
            assertEquals(Color.RED, pixel())
            rule.runOnIdle { url = "fixture-b"; next.value = null; leg++ }
            rule.mainClock.advanceTimeByFrame()
            assertNotEquals(Color.RED, pixel())
            assertNotEquals(Color.CYAN, pixel())
            rule.onNodeWithTag("playlist-cover-fallback").assertDoesNotExist()
            rule.mainClock.advanceTimeBy(1000)
            rule.runOnIdle { url = "fixture-a"; leg++ }
            rule.mainClock.advanceTimeByFrame()
            assertNotEquals(Color.RED, pixel())
            rule.runOnIdle { url = ""; leg++ }
            rule.mainClock.advanceTimeByFrame()
            rule.onNodeWithTag("playlist-cover-fallback").assertIsDisplayed()
        } finally {
            rule.mainClock.autoAdvance = true
        }
    }
}
