package io.github.lizhongpin167.nightwave

import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.provider.MusicSource
import io.github.lizhongpin167.nightwave.provider.SourceCenter
import io.github.lizhongpin167.nightwave.ui.*
import java.util.Locale
import org.junit.Rule
import org.junit.Test
import org.junit.Assume.assumeTrue

class Voyage110Test {
    @get:Rule val compose = createComposeRule()

    private fun tap(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performClick()
        compose.waitForIdle()
    }

    private fun start(english: Boolean = false, replay: Boolean = false) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val lang = if (english) Language.EN else Language.ZH
        val cfg = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang.tag)) }
        val ui = UiLanguage(lang, lang, app.createConfigurationContext(cfg).resources) {}
        compose.setContent {
            CompositionLocalProvider(LocalLanguage provides ui) {
                VoyageLayer(true, Appearance(motion = false), if (replay) MusicSource.QQ else null,
                    finish = { _, _ -> error("Should not commit preferences at this step") })
            }
        }
        tap(if (english) "Get Started" else "开始启航")
        tap(if (english) "Continue" else "继续")
        tap(if (english) "Continue" else "继续启航")
        tap(if (english) "Online Music" else "在线听歌")
    }

    @Test fun qqBeforeStyleAndBackThroughPhone() {
        start()
        tap("QQ 音乐")
        tap("继续")
        compose.waitUntil(8000) { compose.onAllNodesWithText("手机号登录").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("连接 QQ 音乐").assertIsDisplayed()
        compose.onNodeWithText("选一个您喜欢的界面风格").assertDoesNotExist()
        for (text in listOf("用 QQ 扫码","用微信扫码","手机号登录"))
            compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        tap("手机号登录")
        compose.onNode(hasSetTextAction()).assertExists()
        compose.onNodeWithContentDescription("上一步").performClick()
        compose.onNodeWithText("稍后登录").assertIsDisplayed()
        tap("稍后登录")
        compose.onNodeWithText("选一个您喜欢的界面风格").assertExists()
        compose.onNodeWithContentDescription("上一步").performClick()
        compose.onNodeWithText("连接 QQ 音乐").assertExists()
        compose.onNodeWithContentDescription("上一步").performClick()
        compose.onNode(hasText("QQ 音乐") and hasClickAction()).assertIsSelected()
        tap("Spotify")
        tap("继续")
        compose.onNodeWithText("Client ID").assertExists()
        compose.onNodeWithText("选一个您喜欢的界面风格").assertDoesNotExist()
        tap("稍后配置")
        compose.onNodeWithText("选一个您喜欢的界面风格").assertExists()
        compose.onNodeWithContentDescription("上一步").performClick()
        compose.onNodeWithText("Client ID").assertExists()
        compose.onNodeWithContentDescription("上一步").performClick()
        compose.onNode(hasText("Spotify") and hasClickAction()).assertIsSelected()
    }

    @Test fun englishFirstLaunchCanDeferConnection() {
        start(english = true)
        tap("QQ Music")
        tap("Continue")
        compose.waitUntil(8000) { compose.onAllNodesWithText("Sign in with phone").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Connect to QQ Music").assertExists()
        tap("Sign in later")
        compose.onNodeWithText("Choose your style").assertExists()
    }

    @Test fun replayDescribesLoginWithoutStartingIt() {
        start(replay = true)
        compose.onNode(hasText("QQ 音乐") and hasClickAction()).assertIsSelected()
        tap("继续")
        compose.onNodeWithText("重看引导不会切换账号", substring = true).assertExists()
        compose.onNodeWithText("手机号登录").assertDoesNotExist()
        tap("继续")
        compose.onNodeWithText("选一个您喜欢的界面风格").assertExists()
    }
}
