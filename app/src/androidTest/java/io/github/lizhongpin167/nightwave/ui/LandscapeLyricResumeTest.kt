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

class LandscapeLyricResumeTest {
    @get:Rule val rule = createComposeRule()

    @Before fun isolated() {
        assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    @Test fun resumeClearsTheListWhenNoLayerControlsExist() = checkResume(layers = false)
    @Test fun resumeClearsTheListWithBothLayerControls() = checkResume(layers = true)

    private fun checkResume(layers: Boolean) {
        val resources = InstrumentationRegistry.getInstrumentation().targetContext.resources
        val landscape = Configuration(resources.configuration).apply {
            screenWidthDp = 800
            screenHeightDp = 366
            orientation = Configuration.ORIENTATION_LANDSCAPE
        }
        val language = UiLanguage(Language.ZH, Language.ZH, resources) {}
        val lines = (0..39).map {
            LyricLine(it * 1000L, "Frame $it", translation = if (layers) "译文" else "",
                romanization = if (layers) "Note" else "")
        }
        val now = mutableLongStateOf(8100L)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            CompositionLocalProvider(LocalConfiguration provides landscape, LocalTablet provides false,
                LocalLanguage provides language) {
                Box(Modifier.size(320.dp, 256.dp)) {
                    TideLyrics(lines, now.longValue, 40000L, Appearance(motion = false), Color.Cyan, true) {
                        error("Resuming lyric focus should not seek to $it")
                    }
                }
            }
        }
        fun cueY(index: Int) = rule.onNodeWithText(lines[index].text, useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center.y
        rule.mainClock.advanceTimeBy(160)
        val originalY = cueY(8)
        val list = rule.onNode(hasScrollToIndexAction())
        list.performTouchInput { swipeUp(durationMillis = 650) }
        rule.mainClock.advanceTimeBy(480)
        val resume = rule.onNodeWithText("回到当前歌词")
        val button = resume.assertIsDisplayed().assertHasClickAction().fetchSemanticsNode().boundsInRoot
        val viewport = list.assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Lyrics $viewport overlap action $button", viewport.bottom <= button.top + 1f)

        rule.runOnIdle { now.longValue = 30100L }
        rule.mainClock.advanceTimeBy(96)
        resume.performTouchInput { click() }
        rule.mainClock.advanceTimeBy(240)
        resume.assertDoesNotExist()
        assertEquals(originalY, cueY(30), 3f)
    }
}
