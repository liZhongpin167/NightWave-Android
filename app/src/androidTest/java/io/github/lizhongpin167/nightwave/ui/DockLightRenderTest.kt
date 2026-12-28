package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Appearance
import org.junit.*
import java.io.File

/** Two covers with identical dark bottom edges. Only the left/right hues change.
 * A fixed scheme isolates the dock from the rest of the theme. */
class DockLightRenderTest {
    @get:Rule val rule = createComposeRule()

    @Test fun swappedSleevesMoveTheLight() {
        Assume.assumeTrue(Build.HARDWARE in setOf("goldfish", "ranchu"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val warm = 0xffff4514.toInt()
        val cold = 0xff1261fa.toInt()
        fun image(left: Int, right: Int): Bitmap {
            val pixels = IntArray(48 * 48) { i ->
                when {
                    i / 48 >= 36 -> 0xff111111.toInt()
                    i % 48 < 30 -> left
                    else -> right
                }
            }
            return Bitmap.createBitmap(pixels, 48, 48, Bitmap.Config.ARGB_8888)
        }
        val seed = mutableStateOf<Bitmap?>(null)
        val progress = mutableFloatStateOf(1f)
        val a = Appearance()
        val ready = mutableStateOf<CoverTones?>(null)
        rule.setContent {
            val tones = rememberCoverTones(seed)
            SideEffect { ready.value = tones }
            val motion = NightMotion(true)
            val light = rememberDockLight("fixture", tones, a.dockIntensity(), motion)
            MaterialTheme(colorScheme = nightColors(a)) {
                CompositionLocalProvider(LocalDockLight provides light, LocalFlowGlass provides true,
                    LocalNightMotion provides motion) {
                    Box(Modifier.fillMaxWidth().background(Color(0xff101626)).testTag("bar")) {
                        NightNavigation(1, 1f, {}, a, progress, progress)
                    }
                }
            }
        }
        fun capture(name: String): Bitmap {
            rule.waitForIdle()
            val bmp = rule.onNodeWithTag("bar").captureToImage().asAndroidBitmap()
            if (InstrumentationRegistry.getArguments().getString("dockPreview") == "1") {
                File(context.cacheDir, "dock-$name.png").outputStream().use {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
            return bmp
        }
        fun redMinusBlue(b: Bitmap, percent: Int): Int {
            val x = b.width * percent / 100
            val pixel = b.getPixel(x, b.height / 3)
            return android.graphics.Color.red(pixel) - android.graphics.Color.blue(pixel)
        }
        capture("plain")
        rule.runOnIdle { seed.value = image(warm, cold) }
        rule.waitUntil(5000) { (ready.value?.lead?.red ?: 0f) > .9f }
        val first = capture("amber")
        rule.runOnIdle { seed.value = image(cold, warm) }
        rule.waitUntil(5000) { (ready.value?.lead?.blue ?: 0f) > .9f }
        val second = capture("blue")
        Assert.assertTrue(redMinusBlue(first, 14) > redMinusBlue(second, 14) + 25)
        Assert.assertTrue(redMinusBlue(second, 86) > redMinusBlue(first, 86) + 25)
    }
}
