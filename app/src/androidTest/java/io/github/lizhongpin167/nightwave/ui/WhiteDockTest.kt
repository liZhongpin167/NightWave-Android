package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.painter.BrushPainter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.Track
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.*

class WhiteDockTest {
    @get:Rule val rule = createComposeRule()

    @Test fun miniAndNav() = exercise(20f, "white-dock.png")
    @Test fun clearMiniAndNav() = exercise(1f, "white-dock-clear.png")

    private fun exercise(blur: Float, output: String) {
        Assume.assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish"))
        val appearance = Appearance(theme = "mono_light", navigationBlur = blur)
        val track = Track(id="wave", sourceId="local", path="", title="夜航漫游", artist="NightWave", duration=120000L)
        val player = object : PlayerPort {
            override val state = MutableStateFlow(Playing(id=track.id,duration=track.duration))
            override val position = MutableStateFlow(38000L)
            override val actions = PlayerActions()
            override fun toggle() = Unit
            override fun next() = Unit
            override fun previous() = Unit
            override fun seek(value: Long) = Unit
        }
        val masks = DockMasks()
        val paint = Brush.linearGradient(listOf(Color(0xffffb244),Color(0xffef6420),Color(0xff363584)))
        val links = PlayerLinks(BrushPainter(paint), Modifier, Modifier, null, false)
        val picked = mutableIntStateOf(1)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val zh = UiLanguage(Language.ZH,Language.ZH,context.resources) {}
        rule.setContent {
            MaterialTheme(colorScheme = nightColors(appearance)) {
                CompositionLocalProvider(LocalDockMasks provides masks, LocalLanguage provides zh,
                    LocalContentColor provides Color.Black) {
                    Box(Modifier.fillMaxWidth().height(248.dp).testTag("frame").background(Color(0xffeef1f0))) {
                        Column(Modifier.fillMaxSize().frostBehindDock(masks,appearance.navigationBlur).padding(18.dp)) {
                            Text("最近添加",style=MaterialTheme.typography.titleLarge)
                            repeat(3) {
                                Row(Modifier.padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically) {
                                    Box(Modifier.size(44.dp).background(paint, waveShape(12.dp)))
                                    Text("曲目 · Track "+(it+1),Modifier.padding(start=12.dp))
                                }
                            }
                        }
                        Box(Modifier.align(Alignment.BottomCenter)) {
                            NightWaveDock(track,player.state.collectAsState().value,player,appearance,links,
                                picked.intValue,picked.intValue.toFloat(),{picked.intValue=it},{})
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.runOnIdle { Assert.assertEquals(2,masks.panes.size) }
        val bmp=rule.onNodeWithTag("frame").captureToImage().asAndroidBitmap()
        File(context.cacheDir,output).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG,100,it) }
        for (index in listOf(2,0,1)) {
            rule.onNodeWithText(waveDestinations[index].title).performTouchInput { click() }
            rule.runOnIdle { Assert.assertEquals(index,picked.intValue) }
        }
    }
}
