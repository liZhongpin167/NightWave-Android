package io.github.lizhongpin167.nightwave

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.provider.MusicSource
import io.github.lizhongpin167.nightwave.ui.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test

class ServerVoyageTest {
    @get:Rule val compose = createComposeRule()
    private fun tap(label: String) {
        compose.onNode(hasText(label) and hasClickAction()).performScrollTo().performClick()
        compose.waitForIdle()
    }
    private fun back() {
        compose.onNodeWithContentDescription("上一步").performClick()
        compose.waitForIdle()
    }
    @Test fun navigateAndReturn() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as NightWaveApp
        val prefs = runBlocking { app.preferences.appearance.first() }
        compose.setContent {
            VoyageLayer(true,prefs.copy(motion=false),MusicSource.LOCAL,finish={_,_->error("replay")})
        }
        tap("开始启航")
        compose.onNodeWithText("继续").assertIsDisplayed().performClick()
        compose.onNodeWithText("继续启航").assertIsDisplayed().performClick()
        tap("我的音乐")
        tap("连接服务器")
        for (name in listOf("飞牛音乐","NightWave Server","Navidrome","Subsonic","WebDAV","SMB","SFTP","FTP","FTPS"))
            compose.onNodeWithText(name).assertExists()
        for(name in listOf("飞牛音乐","NightWave Server","Navidrome","Subsonic","WebDAV","SMB","SFTP","FTP","FTPS")) {
            tap(name)
            compose.onNodeWithText("密码").assertExists()
            compose.onNodeWithText("高级设置").performScrollTo().performClick()
            compose.waitForIdle()
            compose.onNodeWithText("来源名称",substring=true).assertExists()
            val fields = compose.onAllNodes(hasSetTextAction())
            val count = fields.fetchSemanticsNodes().size
            check(count >= 4)
            for (i in 0 until count) {
                fields[i].performScrollTo().performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
                compose.waitForIdle()
                fields[i].assertIsFocused()
            }
            android.util.Log.i("Focus85","$name fields=$count")
            if(name=="飞牛音乐") {
                tap("NAS 授权")
                compose.onNodeWithText("前往飞牛授权").assertExists()
                tap("音乐账号")
            }
            if(name=="Navidrome") {
                tap("连接服务器")
                compose.onNodeWithText("添加真实音乐来源？").assertExists()
                compose.onNodeWithText("取消").performClick()
                compose.waitForIdle()
            }
            android.util.Log.i("Portal85","opened "+name)
            back()
        }
        compose.onNodeWithText("选择服务器").assertExists()
        back()
        tap("本机音乐")
        back()
        compose.onNodeWithText("音乐存在哪里？").assertExists()
        back()
        tap("在线听歌")
        compose.onNodeWithText("用哪个平台听歌？").assertExists()
        compose.onNodeWithText("选择服务器").assertDoesNotExist()
    }
}
