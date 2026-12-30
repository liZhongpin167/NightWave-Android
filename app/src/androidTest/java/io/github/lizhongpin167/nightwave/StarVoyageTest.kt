package io.github.lizhongpin167.nightwave

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.provider.MusicSource
import io.github.lizhongpin167.nightwave.ui.VoyageLayer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class StarVoyageTest {
    @get:Rule val compose = createComposeRule()

    private fun click(label: String) {
        compose.onNodeWithText(label).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test fun replayOnlyPersistsTouchAndSelectsTheActualProvider() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as NightWaveApp
        val prefs = app.preferences
        val original = runBlocking { prefs.appearance.first() }
        val visible = mutableStateOf(true)
        try {
            compose.setContent {
                VoyageLayer(visible.value, original.copy(motion = false), MusicSource.QQ,
                    close = { visible.value = false }, finish = { _, _ -> error("Replay must not switch source") })
            }
            compose.onNodeWithText("关闭预览").assertDoesNotExist()
            click("开始启航")
            compose.onNodeWithText("继续").assertIsDisplayed().performClick()
            compose.onNodeWithText("继续启航").assertIsDisplayed().performClick()
            click("在线听歌")
            compose.onNode(hasText("QQ 音乐") and hasClickAction()).assertIsSelected()
            compose.onNodeWithText("手机号、QQ 或微信扫码登录").assertExists()
            compose.onNodeWithText("NAS", substring = true).assertDoesNotExist()
            compose.onNodeWithText("继续").assertIsDisplayed()
            compose.onNode(hasText("Spotify") and hasClickAction()).performScrollTo().performClick()
            compose.waitForIdle()
            click("继续")
            compose.onNodeWithText("Client ID").assertExists()
            click("继续")
            click("继续")
            click("预测性返回")
            click("触感反馈")
            val expected = original.copy(touchFeedback = !original.touchFeedback)
            val updated = runBlocking {
                withTimeout(5000) { prefs.appearance.first { it.touchFeedback == expected.touchFeedback } }
            }
            assertEquals(expected, updated)
            click("继续")
            compose.onNode(hasSetTextAction()).performTextInput("Test")
            click("返回夜航")
            compose.runOnIdle { assertEquals(false, visible.value) }
            assertEquals(expected, runBlocking { prefs.appearance.first() })
        } finally {
            runBlocking { prefs.setTouchFeedback(original.touchFeedback) }
        }
    }
}
