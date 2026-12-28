package io.github.lizhongpin167.nightwave

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.ui.*
import org.junit.*

class About87Test {
    @get:Rule val compose = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as NightWaveApp
    @Test fun commonSettingsCanOpenAboutWithoutProviderAccount() {
        compose.setContent { Panel { CommonPreferences(true, {}, {}) } }
        compose.onNodeWithText("关于夜航").performClick()
        val build = "Build ${BuildConfig.VERSION_CODE}"
        compose.onNodeWithText(build).assertExists()
        compose.onNodeWithText("Android  ${BuildConfig.VERSION_NAME}", substring = true).assertExists()
        compose.onNodeWithText("完成").performClick()
        compose.onNodeWithText(build).assertDoesNotExist()
        compose.onNodeWithText("重看启航").assertDoesNotExist()
    }

    @Test fun letterBeforeSourceAndBack() {
        val label=app.packageManager.getApplicationLabel(app.applicationInfo).toString()
        Assert.assertEquals(if(BuildConfig.FORMAL_TRIAL) "夜航 · 正式版测试" else if(BuildConfig.BETA) "夜航 Beta" else "夜航",label)
        compose.setContent { VoyageLayer(true, Appearance(motion=false),finish={_,_->error("unexpected completion")}) }
        compose.onNodeWithContentDescription("关于夜航").assertDoesNotExist()
        compose.onNodeWithText("关于夜航").assertDoesNotExist()
        compose.onNodeWithText("跳过引导").assertDoesNotExist()
        compose.onNodeWithText("开始启航").performScrollTo().performClick()
        compose.onNodeWithText("继续").assertIsDisplayed().performClick()
        compose.onNodeWithText("你好，很高兴在这里遇见你。").assertExists()
        compose.onNodeWithText("夜色很长，愿音乐伴你远航。").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("继续启航").performClick()
        compose.onNodeWithText("我的音乐").assertExists()
        compose.onNodeWithContentDescription("上一步").performClick()
        compose.onNodeWithText("来信").assertExists()
        compose.onNodeWithContentDescription("上一步").performClick()
        compose.onNodeWithText("选择你的语言").assertExists()
        compose.onNodeWithContentDescription("上一步").performClick()
        compose.onNodeWithText("开始启航").assertExists()
    }

    @Test fun equalTabsAndAlignedForm() {
        val model=PlayerModel(app)
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalNightMotion provides NightMotion(false)) {
                SourceForm(model,null,SourceKind.FNMUSIC) {}
            }
        }
        compose.onNodeWithContentDescription("关于夜航").assertDoesNotExist()
        compose.onNodeWithText("高级设置").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("连接服务器").assertIsDisplayed()
        compose.onNodeWithText("查看证书").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("高级设置").performScrollTo().performClick()
        compose.onNodeWithText("音乐账号").performScrollTo()
        repeat(2) { i ->
            val left=compose.onNodeWithText("音乐账号").fetchSemanticsNode().boundsInRoot
            val right=compose.onNodeWithText("NAS 授权").fetchSemanticsNode().boundsInRoot
            val field=compose.onAllNodes(hasSetTextAction())[0].fetchSemanticsNode().boundsInRoot
            val action=compose.onNodeWithText(if(i==0)"连接服务器" else "前往飞牛授权")
            action.assertIsDisplayed()
            android.util.Log.i("Fn88","left=$left right=$right field=$field")
            Assert.assertEquals(left.width,right.width,1f)
            Assert.assertEquals(field.center.x,(left.left+right.right)/2,1f)
            Assert.assertEquals(field.center.x,action.fetchSemanticsNode().boundsInRoot.center.x,1f)
            compose.onNodeWithText("NAS 授权").performClick()
        }
    }
}
