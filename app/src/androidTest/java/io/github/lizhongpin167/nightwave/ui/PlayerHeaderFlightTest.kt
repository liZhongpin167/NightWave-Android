package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class PlayerHeaderFlightTest {
    @get:Rule val rule = createComposeRule()

    private data class Band(val top: Int, val height: Int, val peak: Int)
    private data class Frame(val back: Band, val player: Band, val rim: Band)

    @Test fun backRisesAndPlayerArrivesWholeAfterMaskClearsInBothDirections() {
        assumeTrue(Build.VERSION.SDK_INT == 36 && Build.HARDWARE in setOf("goldfish", "ranchu") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
        val progress = mutableFloatStateOf(0f)
        val window = TideWindow(progress)
        rule.setContent {
            Box(Modifier.size(168.dp, 290.dp).testTag("headers").background(Color.Black),
                contentAlignment = Alignment.TopCenter) {
                Box(Modifier.align(Alignment.BottomCenter).size(140.dp, 40.dp).then(window.anchor))
                Box(Modifier.offset(y = 26.dp).size(32.dp).then(window.browserHeader).background(Color.Red))
                Box(Modifier.fillMaxSize().then(window.mask), contentAlignment = Alignment.TopCenter) {
                    // The green rim is covered until the expanding player reaches the very top.
                    Box(Modifier.size(16.dp, 4.dp).background(Color.Green))
                    Box(Modifier.offset(y = 10.dp).size(32.dp).then(window.playerHeader).background(Color.Blue))
                }
            }
        }
        fun frame(t: Float): Frame {
            rule.runOnIdle { progress.floatValue = t }
            val image = rule.onNodeWithTag("headers").captureToImage().asAndroidBitmap()
                .copy(Bitmap.Config.ARGB_8888, false)
            val column = IntArray(image.height) { image.getPixel(image.width / 2, it) }
            fun band(shift: Int): Band {
                val values = column.map { (it ushr shift) and 255 }
                val peak = values.max()
                val threshold = maxOf(8, peak / 2)
                return Band(values.indexOfFirst { it >= threshold }, values.count { it >= threshold }, peak)
            }
            return Frame(band(16), band(0), band(8))
        }
        val stops = listOf(0f, .25f, .60f, .78f, .85f, 1f)
        val forward = stops.associateWith(::frame)
        val start = forward.getValue(0f).back
        val leaving = forward.getValue(.25f).back
        val arriving = forward.getValue(.85f).player
        val end = forward.getValue(1f).player
        assertTrue("Back must rise and fade: $forward", start.peak >= 250 &&
            leaving.top in 0..(start.top - 3) && leaving.peak in 20..235)
        assertTrue("Header overlap: $forward", forward.all { (t, f) ->
            (t < .60f || f.back.peak < 8) && (t > .78f || f.player.peak < 8)
        })
        assertTrue("Mask did not clear before arrival: $forward",
            forward.getValue(.60f).rim.peak < 8 && forward.getValue(.78f).rim.peak >= 250)
        assertTrue("Player must rise into place: $forward",
            arriving.top > end.top + 2 && arriving.peak in 12..235 && end.peak >= 250)
        val height = with(rule.density) { 32.dp.roundToPx() }
        for (band in listOf(start, leaving, arriving, end)) {
            assertTrue("Partly clipped header: $band", band.height in (height - 2)..(height + 2))
        }
        for (t in stops.asReversed().drop(1)) {
            val expected = forward.getValue(t)
            val actual = frame(t)
            for ((a, b) in listOf(expected.back to actual.back, expected.player to actual.player, expected.rim to actual.rim)) {
                assertEquals("top at $t", a.top.toDouble(), b.top.toDouble(), 2.0)
                assertEquals("height at $t", a.height.toDouble(), b.height.toDouble(), 2.0)
                assertEquals("intensity at $t", a.peak.toDouble(), b.peak.toDouble(), 3.0)
            }
        }
    }
}
