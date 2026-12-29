package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.Track
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt

class DockSeekLightTest {
    @get:Rule val rule = createComposeRule()

    @Test fun miniSpillsThroughRimAndPressureOnlyBendsThePaint() {
        val song = Track("demo", "test", path = "", title = "Glass", duration = 100_000L)
        val playing = Playing(song.id, playing = true, duration = song.duration)
        val port = object : PlayerPort {
            override val state = MutableStateFlow(playing)
            override val position = MutableStateFlow(50_000L)
            override val actions = PlayerActions()
            override fun seek(value: Long) { error("Unexpected seek") }
            override fun previous() { error("Unexpected previous") }
            override fun next() { error("Unexpected next") }
            override fun toggle() { error("Unexpected toggle") }
        }
        val depth = mutableFloatStateOf(0f)
        val field = DockPressure().apply { follow(depth) }
        val light = mutableStateOf(false)
        var window = Offset.Zero
        rule.setContent {
            CompositionLocalProvider(LocalDockPressure provides field,
                LocalNightMotion provides NightMotion(true, light.value), LocalSeekAccent provides Color.Cyan) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Box(Modifier.fillMaxSize().background(Color.Black).onGloballyPositioned {
                        window = it.positionInWindow()
                    }, contentAlignment = Alignment.Center) {
                        val links = remember { PlayerLinks(ColorPainter(Color.Blue), Modifier, Modifier, null, false) }
                        MiniPlayer(song, playing, port, Appearance(), remember { mutableFloatStateOf(1f) },
                            links, { error("Unexpected expand") })
                    }
                }
            }
        }
        val key = SemanticsProperties.ProgressBarRangeInfo
        val bar = rule.onNode(SemanticsMatcher.keyIsDefined(key), useUnmergedTree = true)
        val box = bar.fetchSemanticsNode().boundsInRoot
        val dp = rule.density.density
        val x = (box.left + box.width / 4f).roundToInt()
        fun frame() = rule.onRoot().captureToImage().asAndroidBitmap()
        fun green(image: Bitmap, dy: Int) =
            android.graphics.Color.green(image.getPixel(x, (box.center.y + dy * dp).roundToInt()))
        val rest = frame()
        assertEquals(12f * dp, box.height, 1f)
        assertTrue("Light must cross the 6dp rim", green(rest, 9) > 10)
        assertTrue("Light must fade into the gap", green(rest, 9) > green(rest, 15))
        assertEquals(0, green(rest, 20))
        rule.runOnIdle {
            field.track(window + Offset(box.left, box.bottom + 10 * dp),
                Offset(box.width / 4f, 24 * dp), box.width, 48 * dp, dp)
            depth.floatValue = 1f
        }
        val pressed = frame()
        assertTrue("The crest rises above the resting stroke", green(pressed, -3) > green(rest, -3) + 50)
        assertEquals(box, bar.fetchSemanticsNode().boundsInRoot)
        assertEquals(.5f, bar.fetchSemanticsNode().config[key].current, .001f)
        rule.runOnIdle { depth.floatValue = 0f }
        assertEquals(green(rest, -3), green(frame(), -3))
        rule.runOnIdle { light.value = true }
        assertEquals("Light motion keeps the glow inside the pane", 0, green(frame(), 9))
    }
}
