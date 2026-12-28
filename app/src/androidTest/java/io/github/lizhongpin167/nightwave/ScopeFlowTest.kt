package io.github.lizhongpin167.nightwave

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.ui.*
import kotlinx.coroutines.runBlocking
import org.junit.*

class ScopeFlowTest {
    @get:Rule val compose=createComposeRule()
    private fun tap(text:String) {
        compose.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()
        compose.waitForIdle()
    }
    @Test fun twoSources() {
        val reg=InstrumentationRegistry.getInstrumentation()
        val app=reg.targetContext.applicationContext as NightWaveApp
        Assume.assumeTrue(android.os.Build.MODEL.contains("sdk",true) &&
            InstrumentationRegistry.getArguments().getString("scopeFixture")=="isolated")
        val dao=app.repository.dao
        runBlocking {
            dao.saveSource(Source("demoA","Navidrome","NAVIDROME",status="读取完成"))
            dao.saveSource(Source("demoB","FTPS","FTPS",status="读取完成"))
            dao.saveTracks(listOf(Track("one","demoA",path="1",title="First Demo"),Track("two","demoB",path="2",title="Second Demo")))
        }
        val model=PlayerModel(app)
        compose.setContent { NightWave(model) }
        compose.waitUntil(10000) { model.tracks.value?.size==2 && model.sources.value.size>=2 }
        compose.onNode(hasText("管理") and hasClickAction()).performClick()
        compose.waitForIdle()
        tap("音源管理")
        compose.onNodeWithContentDescription("关于夜航").assertDoesNotExist()
        compose.onNodeWithText("打开曲库").assertDoesNotExist()
        tap("Navidrome")
        Assert.assertEquals("demoA",model.libraryScope.value)
        tap("全部歌曲")
        compose.onNodeWithText("First Demo").assertExists()
        compose.onNodeWithText("Second Demo").assertDoesNotExist()
        Assert.assertEquals("demoA",model.libraryScope.value)
        tap("Navidrome")
        tap("FTPS")
        compose.onNodeWithText("Second Demo").assertExists()
        compose.onNodeWithText("First Demo").assertDoesNotExist()
        Assert.assertEquals("demoB",model.libraryScope.value)
        tap("FTPS")
        tap("全部来源")
        compose.onNodeWithText("First Demo").assertExists()
        compose.onNodeWithText("Second Demo").assertExists()
        Assert.assertEquals("",model.libraryScope.value)
    }
}
