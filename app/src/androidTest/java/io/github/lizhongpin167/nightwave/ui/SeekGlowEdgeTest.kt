package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt

class SeekGlowEdgeTest {
    @get:Rule val rule = createComposeRule()

    @Test fun shortLandscapeWakeFadesBeforeTheScrollingClip() {
        rule.setContent {
            CompositionLocalProvider(LocalNightMotion provides remember { NightMotion(true) }) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Box(Modifier.size(328.dp, 80.dp).background(Color.Black).testTag("frame"),
                        contentAlignment = Alignment.Center) {
                        // Same strip and scroll clip as the controls in a short player window.
                        Column(Modifier.width(260.dp).verticalScroll(rememberScrollState())) {
                            GlowSeekBar(17_000L, 192_000L, true, {}, Color.Yellow,
                                Modifier.graphicsLayer().testTag("progress"))
                        }
                    }
                }
            }
        }
        val frame = rule.onNodeWithTag("frame")
        val bar = rule.onNodeWithTag("progress", useUnmergedTree = true)
        val bounds = bar.fetchSemanticsNode().boundsInRoot.translate(-frame.fetchSemanticsNode().boundsInRoot.topLeft)
        val dp = with(rule.density) { 1.dp.toPx() }
        fun checkWake() {
            val image = frame.captureToImage().toPixelMap()
            val y = (bounds.center.y - 5f * dp).roundToInt()
            val head = bounds.left + bounds.width * 17f / 192f
            // Capture the *parent*, not the bar: the old hard edge was 30dp left of its origin.
            val spill = (0 until bounds.left.toInt()).maxOf { image[it, y].red }
            assertTrue("Clipped glow to the left of the track: $spill", spill < .012f)
            assertTrue("Missing plume behind the tip", image[(head - 7f * dp).roundToInt(), y].red > .04f)
        }
        checkWake()
        bar.performTouchInput { down(center.copy(x = width * 17f / 192f)) }
        rule.mainClock.advanceTimeBy(250)
        checkWake()
        bar.performTouchInput { cancel() }
    }
}
