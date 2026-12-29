package io.github.lizhongpin167.nightwave.ui

import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

class ShortLandscapeLyricsTest {
    @get:Rule val rule = createComposeRule()
    private val now = mutableLongStateOf(8100L)
    private val seeks = mutableListOf<Long>()
    private val lines = (0..24).map {
        LyricLine(it * 1000L, if (it == 16) "Frame 16\nDetail\nNote" else "Frame $it")
    }

    @Before fun isolated() {
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    private fun render(tablet: Boolean) {
        val config = Configuration(InstrumentationRegistry.getInstrumentation().targetContext.resources.configuration)
        config.screenWidthDp = 800
        config.screenHeightDp = 366
        val style = Appearance(motion = false, lyricOffset = 100, lyricProgress = false)
        rule.setContent {
            CompositionLocalProvider(LocalConfiguration provides config, LocalTablet provides tablet) {
                Box(Modifier.size(320.dp, 256.dp).testTag("lyrics")) {
                    TideLyrics(lines, now.longValue, 25000L, style, Color.Cyan, true) { seeks += it }
                }
            }
        }
    }

    private fun row(index: Int) = rule.onNodeWithText(lines[index].text, useUnmergedTree = true)
    private fun y(index: Int) = row(index).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center.y

    @Test fun shortPhoneShowsFiveCuesAndCentersTheMeasuredRow() {
        render(tablet = false)
        val center = rule.onNodeWithTag("lyrics").fetchSemanticsNode().boundsInRoot.center.y
        for (index in 6..10) row(index).assertIsDisplayed()
        assertEquals(with(rule.density) { 48.dp.toPx() }, y(9) - y(8), 3f)
        assertEquals(center, y(8), 3f)
        row(9).performTouchInput { click() }
        rule.runOnIdle { assertEquals(listOf(8900L), seeks); now.longValue = 16100L }
        assertEquals(center, y(16), 3f)
        assertTrue(row(16).fetchSemanticsNode().boundsInRoot.height > with(rule.density) { 48.dp.toPx() })
        rule.runOnIdle { now.longValue = 24100L }
        assertEquals(center, y(24), 3f)
    }

    @Test fun tabletKeepsItsExistingThreeRowSpacing() {
        render(tablet = true)
        assertEquals(with(rule.density) { 80.dp.toPx() }, y(9) - y(8), 3f)
    }
}
