package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Appearance
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class ChipBoundsTest {
    @get:Rule val rule = createComposeRule()

    @Test fun glassFillFollowsRim() {
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish"))
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val language = UiLanguage(Language.ZH, Language.ZH, ctx.resources) {}
        val tabs = listOf("全部", "歌单", "专辑", "歌手", "收藏")
        val filters = listOf("综合", "我的曲库", "云端音乐")
        val selected = mutableIntStateOf(1)
        val scope = mutableIntStateOf(0)
        val density = 2.5f
        rule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density), LocalLanguage provides language,
                LocalNightMotion provides NightMotion(true), LocalFlowGlass provides true
            ) {
                MaterialTheme(colorScheme = previewColors(Appearance(), Color(0xffedfb9a))) {
                    Column(Modifier.testTag("frame").width(370.dp).background(Brush.linearGradient(
                        listOf(Color(0xff696873), Color(0xff666464), Color(0xff303624))
                    )).padding(10.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            tabs.forEachIndexed { i, text ->
                                LibraryModeButton(text, selected.intValue == i) { selected.intValue = i }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            filters.forEachIndexed { i, text ->
                                WaveFilterChip(scope.intValue == i, { scope.intValue = i }, { Text(text) })
                            }
                        }
                    }
                }
            }
        }
        val frame = rule.onNodeWithTag("frame")
        fun labels(names: List<String>): List<Rect> {
            val origin = frame.fetchSemanticsNode().boundsInRoot.topLeft
            val boxes = names.map {
                rule.onNodeWithText(it, useUnmergedTree = true).assertIsDisplayed()
                    .fetchSemanticsNode().boundsInRoot.translate(-origin)
            }
            for ((a, b) in boxes.zipWithNext()) {
                assertTrue("touching labels $a $b", a.right < b.left)
                assertTrue("misaligned labels $a $b", abs(a.center.y - b.center.y) <= 2f)
            }
            return boxes
        }
        fun capture(file: String): Bitmap {
            rule.waitForIdle()
            val bitmap = frame.captureToImage().asAndroidBitmap()
            File(ctx.cacheDir, file).outputStream().use {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            return bitmap
        }
        val before = capture("chips-before.png")
        val original = labels(tabs) + labels(filters)
        rule.onNodeWithText("歌手").performTouchInput { click() }
        rule.onNodeWithText("云端音乐").performTouchInput { click() }
        rule.runOnIdle { assertEquals(3, selected.intValue); assertEquals(2, scope.intValue) }
        val after = capture("chips.png")
        val changed = labels(tabs) + labels(filters)
        original.zip(changed).forEach { (a, b) ->
            assertTrue("selection shifted the label", (a.center - b.center).getDistance() <= 2f)
        }

        // The old Material 40dp/32dp fill left untinted strips inside a 48dp glass rim.
        // Sample both ends of the vertical diameter, 2.5dp inside the rim, away from ink.
        fun delta(i: Int, side: Int): Int {
            val center = original[i].center
            val x = center.x.roundToInt()
            val y = (center.y + side * 21.5f * density).roundToInt()
            val a = before.getPixel(x, y)
            val b = after.getPixel(x, y)
            return listOf(0, 8, 16).sumOf { shift ->
                abs(((a shr shift) and 255) - ((b shr shift) and 255))
            }
        }
        for (i in original.indices) for (side in listOf(-1, 1)) {
            val diff = delta(i, side)
            val toggled = i in setOf(1, 3, 5, 7)
            assertTrue("chip $i side=$side RGB change=$diff", if (toggled) diff >= 9 else diff <= 5)
        }
    }
}
