package io.github.lizhongpin167.nightwave

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.ui.*
import org.junit.Rule
import org.junit.Test

class Lyrics111Test {
    @get:Rule val compose = createComposeRule()
    private val position = mutableLongStateOf(1000)
    private fun browse() {
        val lines=(0..39).map { LyricLine(it*1000L,"Frame $it") }
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val ui=UiLanguage(Language.EN,Language.EN,ctx.resources) {}
        compose.setContent {
            CompositionLocalProvider(LocalLanguage provides ui) {
                Box(Modifier.size(336.dp,396.dp)) {
                    TideLyrics(lines,position.longValue,40000,Appearance(),Color.Cyan,true) {}
                }
            }
        }
        compose.onNodeWithText("Frame 1").assertIsDisplayed()
        compose.mainClock.autoAdvance=false
        compose.onNode(hasScrollAction()).performTouchInput { swipeUp(durationMillis=650) }
        compose.mainClock.advanceTimeBy(450)
        compose.onNodeWithText("Now singing").assertIsDisplayed()
        compose.runOnUiThread { position.longValue=22000 }
        compose.mainClock.advanceTimeBy(200)
        compose.onNodeWithText("Frame 22").assertDoesNotExist()
    }
    @Test fun resumeAtLiveLine() {
        browse()
        compose.onNodeWithText("Now singing").performClick()
        compose.mainClock.autoAdvance=true
        compose.waitForIdle()
        compose.onNodeWithText("Frame 22").assertIsDisplayed()
        compose.onNodeWithText("Now singing").assertDoesNotExist()
    }
    @Test fun automaticRecoveryAfterIdle() {
        browse()
        compose.mainClock.advanceTimeBy(6500)
        compose.mainClock.autoAdvance=true
        compose.waitUntil(6500) { compose.onAllNodesWithText("Now singing").fetchSemanticsNodes().isEmpty() }
        compose.waitForIdle()
        compose.onNodeWithText("Frame 22").assertIsDisplayed()
    }
}
