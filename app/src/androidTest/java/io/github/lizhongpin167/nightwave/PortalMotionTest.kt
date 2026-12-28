package io.github.lizhongpin167.nightwave

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.ui.*
import org.junit.*

class PortalMotionTest {
    @get:Rule val compose=createComposeRule()
    private fun open(kind:SourceKind) {
        val app=InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as NightWaveApp
        val model=PlayerModel(app)
        compose.mainClock.autoAdvance=false
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalNightMotion provides NightMotion(true)) {
                LoginForm(model,null,kind,false,{},{})
            }
        }
        advance(1700)
    }
    private fun advance(ms:Long) {
        compose.mainClock.advanceTimeBy(ms)
        compose.waitForIdle()
    }
    private fun spacing()=compose.onNodeWithText("高级设置").fetchSemanticsNode().positionInRoot.y -
        compose.onAllNodes(hasSetTextAction())[0].fetchSemanticsNode().positionInRoot.y
    private fun animate(click:()->Unit) {
        val start=spacing()
        click()
        advance(165)
        val mid=spacing()
        advance(500)
        val end=spacing()
        android.util.Log.i("Portal87","spacing: $start -> $mid -> $end")
        Assert.assertTrue("$start -> $mid -> $end",mid>minOf(start,end) && mid<maxOf(start,end))
    }
    @Test fun protocolPreservesPathAndMovesPanel() {
        open(SourceKind.NAVIDROME)
        val addr=compose.onAllNodes(hasSetTextAction())[0]
        addr.performTextReplacement("https://fixture.invalid:4533/music")
        advance(500)
        val toggle=compose.onNodeWithContentDescription("切换协议")
        animate { toggle.performClick() }
        addr.assertTextContains("http://fixture.invalid:4533/music")
        compose.onNodeWithText("连接不会加密").assertExists()
        animate { toggle.performClick() }
        addr.assertTextContains("https://fixture.invalid:4533/music")
        compose.onNodeWithText("连接不会加密").assertDoesNotExist()
    }
    @Test fun nasModeAnimatesInBothDirections() {
        open(SourceKind.FNMUSIC)
        animate { compose.onNodeWithText("NAS 授权").performClick() }
        compose.onNodeWithText("密码").assertDoesNotExist()
        compose.onNodeWithText("前往飞牛授权").assertExists()
        animate { compose.onNodeWithText("音乐账号").performClick() }
        compose.onNodeWithText("密码").assertExists()
    }
}
