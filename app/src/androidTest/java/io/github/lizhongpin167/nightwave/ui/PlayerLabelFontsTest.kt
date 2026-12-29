package io.github.lizhongpin167.nightwave.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.*
import org.junit.Assert.*

class PlayerLabelFontsTest {
    @get:Rule val compose = createComposeRule()

    private fun layout(tag: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithTag(tag).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            assertTrue(it(results))
        }
        return results.single()
    }

    @Test fun changingFontsDuringTitleFadeDropsOldGlyphsAndMatchesOrdinaryText() {
        Assume.assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
        val motion = PlayerLabelMotion(mutableStateOf(0f))
        val title = mutableStateOf("旧标题 · Previous")
        val fonts = mutableStateOf(DisplayFonts())
        val style = TextStyle(fontSize = 20.sp)
        compose.setContent {
            CompositionLocalProvider(LocalDisplayFonts provides fonts.value) {
                Column(Modifier.background(Color.White)) {
                    val width = Modifier.width(168.dp)
                    motion.Label(false, false, title.value, style, Color.Black, 1, width.testTag("mini"))
                    Text(title.value, width.testTag("ordinary"), color = Color.Black,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, style = style)
                }
            }
        }
        compose.waitForIdle()
        fun frame() = compose.onNodeWithTag("mini").captureToImage().asAndroidBitmap()
        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { title.value = "夜航 · Cafe\u0301 NightWave 23:08" }
            compose.mainClock.advanceTimeBy(48)
            compose.runOnIdle { fonts.value = DisplayFonts(FontFamily.Serif, FontFamily.Monospace) }
            compose.mainClock.advanceTimeBy(32)
            val during = frame()
            val mini = layout("mini")
            val ordinary = layout("ordinary")
            assertEquals(fonts.value.annotate(title.value), mini.layoutInput.text)
            assertEquals(ordinary.layoutInput.text, mini.layoutInput.text)
            assertEquals(ordinary.size, mini.size)
            assertEquals(ordinary.getLineEnd(0, visibleEnd = true), mini.getLineEnd(0, visibleEnd = true))
            compose.mainClock.advanceTimeBy(500)
            assertTrue("An old title survived a font change", during.sameAs(frame()))
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }
}
