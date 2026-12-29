package io.github.lizhongpin167.nightwave.ui

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.*
import org.junit.Assert.*

class ArtworkSwipeTest {
    @get:Rule val rule = createComposeRule()
    @Before fun isolated() = Assume.assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish"))
    private val calls = mutableListOf<String>()
    private val port = object : PlayerPort {
        override val state = MutableStateFlow(Playing("A"))
        override val position = MutableStateFlow(0L)
        override val actions = PlayerActions()
        override fun seek(value: Long) { calls += "seek:$value" }
        override fun toggle() { error("unexpected play") }
        override fun previous() { calls += "previous" } // rejected, no metadata change
        override fun next() { calls += "next"; state.value = Playing("B") }
    }
    private val art get() = rule.onNodeWithTag("sleeve")

    private fun render(motion: Boolean = true) {
        rule.setContent {
            val now by port.state.collectAsState()
            CompositionLocalProvider(LocalNightMotion provides remember(motion) { NightMotion(motion) }) {
                Box(Modifier.size(280.dp).background(Color.Black).testTag("frame"), contentAlignment = Alignment.Center) {
                    InteractiveArtwork(motion, { calls += "tap" }, "显示歌词",
                        Modifier.size(200.dp).testTag("sleeve"), player = port, trackId = now.id) {
                        Box(Modifier.fillMaxSize().background(if (now.id == "A") Color.Red else Color.Green))
                    }
                }
            }
        }
    }

    private fun centerX(): Int {
        val pixels = rule.onNodeWithTag("frame").captureToImage().toPixelMap()
        val positions = (0 until pixels.width).filter {
            val color = pixels[it, pixels.height / 2]
            color.red > .8f || color.green > .8f
        }
        return (positions.first() + positions.last()) / 2
    }

    @Test fun oneStepOnUpAndOnlyActualChangesEnterFromTheOtherSide() {
        render()
        val origin = centerX()
        rule.mainClock.autoAdvance = false
        art.performTouchInput { down(center); moveTo(Offset(width * .1f, center.y)) }
        rule.mainClock.advanceTimeBy(80)
        assertTrue(centerX() < origin - 5)
        assertTrue(calls.isEmpty())
        art.performTouchInput { up() }
        rule.mainClock.advanceTimeBy(160)
        assertEquals(listOf("next"), calls)
        assertTrue("new sleeve did not enter from right", centerX() > origin + 2)
        rule.mainClock.advanceTimeBy(500)
        assertEquals(origin, centerX())
        art.performTouchInput { down(center); moveTo(Offset(width * .9f, center.y)); up() }
        rule.mainClock.advanceTimeBy(500)
        assertEquals(listOf("next", "previous"), calls)
        assertEquals(origin, centerX())
        rule.mainClock.autoAdvance = true
    }

    @Test fun cancelledRetreatedAndVerticalDragsAreNeverClicksOrSkips() {
        render()
        art.performTouchInput {
            down(center); moveTo(Offset(width * .1f, center.y)); cancel()
            down(center); moveTo(Offset(width * .9f, center.y)); moveTo(center); up()
            down(center); moveTo(Offset(center.x, height * .7f)); moveTo(Offset(width * .9f, center.y)); up()
            down(center); advanceEventTime(700); moveTo(Offset(width * .1f, center.y)); up()
            click()
        }
        rule.runOnIdle { assertEquals(listOf("tap"), calls) }
    }

    @Test fun motionOffAndRemoteRestrictionsMatchTheStepButtons() {
        port.state.value = Playing("A", previewDevice = "TV", canNext = false, canPrevious = false)
        render(motion = false)
        art.performTouchInput {
            down(center); moveTo(Offset(width * .1f, center.y)); up()
            down(center); moveTo(Offset(width * .9f, center.y)); up()
        }
        rule.runOnIdle {
            assertEquals(listOf("seek:0"), calls)
            port.state.value = port.state.value.copy(canSeek = false)
        }
        art.performTouchInput { down(center); moveTo(Offset(width * .9f, center.y)); up() }
        rule.runOnIdle { assertEquals(listOf("seek:0"), calls) }
    }
}
