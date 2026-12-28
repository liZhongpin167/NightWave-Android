package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.*

class BackdropPauseTest {
    @get:Rule val rule = createComposeRule()

    @Test fun pauseHoldsPositionAndResumeKeepsDirection() {
        Assume.assumeTrue(Build.HARDWARE in setOf("goldfish", "ranchu"))
        val art = Bitmap.createBitmap(IntArray(256 * 256) {
            if (it % 256 < 128) 0xff000000.toInt() else 0xffffffff.toInt()
        }, 256, 256, Bitmap.Config.ARGB_8888)
        val seed = mutableStateOf<Bitmap?>(art)
        val playing = mutableStateOf(false)
        val motion = NightMotion(true)
        rule.setContent {
            CompositionLocalProvider(LocalFlowGlass provides true, LocalNightMotion provides motion) {
                FlowBackground("split", 0f, 1f, Modifier.fillMaxWidth().height(120.dp).testTag("art"),
                    motion = playing.value, prepared = seed)
            }
        }
        fun edge(label: String): Int {
            val frame = rule.onNodeWithTag("art").captureToImage().asAndroidBitmap()
            val x = (0 until frame.width).firstOrNull {
                android.graphics.Color.red(frame.getPixel(it, frame.height / 2)) > 110
            } ?: -1
            android.util.Log.i("NightWavePauseTest", "$label=$x")
            return x
        }
        rule.waitUntil(5000) { edge("ready") > 0 }
        rule.mainClock.autoAdvance = false
        fun advance(ms: Long, label: String): Int {
            rule.mainClock.advanceTimeBy(ms)
            return edge(label)
        }
        val initial = edge("initial")
        playing.value = true
        val moving = advance(10000, "before pause")
        playing.value = false
        val paused = advance(100, "paused")
        val held = advance(5000, "held")
        playing.value = true
        val resumed = advance(100, "resumed")
        val forward = advance(5000, "forward")
        val reverse = advance(9000, "reverse")
        playing.value = false
        val again = advance(1000, "pause on return")
        playing.value = true
        val later = advance(5000, "resume on return")
        Assert.assertTrue(moving > initial + 2)
        Assert.assertEquals("pause moved the image", moving, paused)
        Assert.assertEquals(paused, held)
        Assert.assertTrue(kotlin.math.abs(held - resumed) <= 1)
        Assert.assertTrue(forward > resumed)
        Assert.assertTrue(reverse < forward)
        Assert.assertEquals(reverse, again)
        Assert.assertTrue(later < again)
    }
}
