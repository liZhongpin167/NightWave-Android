package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Appearance
import java.io.File
import org.junit.*
import org.junit.Assert.*

class GlassAndDragTest {
    @get:Rule val rule = createComposeRule()
    @Before fun isolated() { Assume.assumeTrue(Build.HARDWARE in setOf("ranchu","goldfish")) }

    private fun image(file: String): Bitmap {
        val bmp = rule.onNodeWithTag("frame").captureToImage().asAndroidBitmap()
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(dir, file).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return bmp
    }

    @Test fun pinCoverAcrossCollapseThenResetWithoutClick() {
        val expanded = mutableStateOf(true)
        val motion = mutableStateOf(true)
        var clicks = 0
        rule.setContent {
            val tilt = rememberCoverTilt(motion.value)
            Box(Modifier.size(280.dp).testTag("frame").background(Color.Black), contentAlignment = Alignment.Center) {
                if (expanded.value) InteractiveArtwork(motion.value, { clicks++ }, "显示歌词",
                    Modifier.size(215.dp).testTag("art"), tilt) {
                    Box(Modifier.fillMaxSize().background(Color(0xff40bbcf)))
                    Box(Modifier.size(68.dp).background(Color(0xffff8851)))
                }
            }
        }
        val art = rule.onNodeWithTag("art")
        val rest = image("cover-flat.png")
        art.performTouchInput { down(center); moveTo(Offset(width*.8f,height*.2f)); advanceEventTime(2400); up() }
        rule.waitForIdle()
        assertTrue(rest.sameAs(image("cover-short.png")))
        art.performTouchInput { down(Offset(width*.8f,height*.2f)) }
        val held = image("cover-held.png")
        assertFalse(rest.sameAs(held))
        // Compose delays and synthetic MotionEvent timestamps have independent clocks.
        // Advance the timer before moving, and send a matching elapsed time for UP.
        rule.mainClock.advanceTimeBy(3120)
        art.performTouchInput { advanceEventTime(3120); moveTo(Offset(width*.25f,height*.75f)); up() }
        rule.waitForIdle()
        assertTrue(held.sameAs(image("cover-pinned.png")))
        rule.runOnIdle { expanded.value = false }
        art.assertDoesNotExist()
        rule.runOnIdle { expanded.value = true }
        art.assertExists()
        assertTrue(held.sameAs(image("cover-reopened.png")))
        art.performTouchInput { click() }
        rule.waitForIdle()
        assertTrue(rest.sameAs(image("cover-reset.png")))
        assertEquals(0,clicks)
        art.performTouchInput { click() }
        rule.runOnIdle { assertEquals(1,clicks) }
        art.performTouchInput { down(Offset(width*.8f,height*.2f)); advanceEventTime(3000); up() }
        assertTrue(held.sameAs(image("cover-threshold.png")))
        art.performClick()
        rule.waitForIdle()
        assertTrue(rest.sameAs(image("cover-semantic-reset.png")))
        art.performTouchInput { down(center); advanceEventTime(3010); cancel() }
        rule.waitForIdle()
        assertTrue(rest.sameAs(image("cover-cancel.png")))
        rule.runOnIdle { motion.value = false }
        art.performTouchInput { down(center); advanceEventTime(3010); up() }
        assertTrue(rest.sameAs(image("cover-off.png")))
        assertEquals(1, clicks)
    }

    @Test fun horizontalAndVerticalInkBendLocallyThenReset() {
        val pressure = mutableFloatStateOf(0f)
        val vertical = mutableStateOf(false)
        val focus = mutableFloatStateOf(.30f)
        rule.setContent {
            val size = if (vertical.value) Modifier.size(180.dp,180.dp) else Modifier.size(300.dp,60.dp)
            Box(size.testTag("frame").background(Color.White)) {
                Box(Modifier.fillMaxSize().warpTabs(1f,3,pressure.floatValue,false,vertical.value,focus.floatValue),
                    contentAlignment = Alignment.Center) { Text("音乐库", color = Color.Black) }
            }
        }
        for (rail in listOf(false,true)) {
            rule.runOnIdle { vertical.value = rail }
            val label = if (rail) "rail" else "tab"
            val flat = image("$label-rest.png")
            rule.runOnIdle { pressure.floatValue = 1f; focus.floatValue = .30f }
            val pressed = image("$label-press.png")
            assertFalse("No ink refraction: $label",flat.sameAs(pressed))
            rule.runOnIdle { focus.floatValue = .70f }
            assertFalse(pressed.sameAs(image("$label-shift.png")))
            rule.runOnIdle { pressure.floatValue = 0f }
            assertTrue(flat.sameAs(image("$label-return.png")))
        }
        assertEquals(0f,inkPressure(0f,1f),0f)
        assertTrue(inkPressure(0f,.33f) > .5f)
        assertEquals(1f,inkPressure(1f,.5f),0f)
    }

    @Test fun whiteDockRefraction() {
        Assume.assumeTrue(Build.VERSION.SDK_INT >= 33)
        if (Build.VERSION.SDK_INT >= 33) DockOptics().effect(listOf(Rect(0f,0f,80f,40f)), 1f)
        val appearance = Appearance(theme = "mono_light")
        val masks = DockMasks()
        val optical = mutableStateOf(false)
        val blur = mutableFloatStateOf(0f)
        val shape = RoundedCornerShape(24.dp)
        val motion = NightMotion(true)
        val solid = NightMotion(false)
        rule.setContent {
            MaterialTheme(colorScheme = nightColors(appearance)) {
                CompositionLocalProvider(LocalDockMasks provides masks,
                    LocalNightMotion provides if (optical.value) motion else solid) {
                    Box(Modifier.fillMaxWidth().height(186.dp).testTag("frame").background(Color.White)) {
                        Canvas(Modifier.fillMaxSize().frostBehindDock(masks, blur.floatValue)) {
                            for(i in 0..21) {
                                val x = size.width * i / 21
                                drawLine(if(i%2==0) Color.Blue else Color.Red, Offset(x,0f),
                                    Offset(x,size.height), 5.dp.toPx())
                            }
                        }
                        Column(Modifier.fillMaxWidth().align(Alignment.Center).padding(horizontal=16.dp),
                            verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            repeat(2) {
                                Box(Modifier.fillMaxWidth().height(58.dp).dockMask(shape).clip(shape)) {
                                    GlassBarBackground(shape,1f,1f)
                                    Text(if(it==0) "NightWave" else "Library", Modifier.align(Alignment.Center))
                                }
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        val before = image("flat.png")
        rule.runOnIdle { assertEquals(2,masks.panes.size); optical.value = true }
        val after = image("refracted.png")
        fun changes(a: Bitmap,b: Bitmap, start:Int, end:Int): Int {
            var n=0
            for (y in a.height*start/100 until a.height*end/100 step 3)
                for (x in 0 until a.width step 3) if(a.getPixel(x,y)!=b.getPixel(x,y)) n++
            return n
        }
        assertEquals(0,changes(before,after,0,12))
        assertTrue(changes(before,after,18,44)>150)
        assertTrue(changes(before,after,56,82)>150)
        rule.runOnIdle { blur.floatValue=24f }
        assertTrue(changes(after,image("frosted.png"),18,80)>150)
    }

    @Test fun rowTracksFingerAndCommitsOnce() {
        val rows=mutableStateOf(listOf("Now","Travel","No stay","Finale","Eyes"))
        val moves=mutableListOf<Pair<Int,Int>>()
        rule.setContent {
            MaterialTheme {
                val state=rememberLazyListState()
                LazyColumn(Modifier.fillMaxWidth().height(340.dp).testTag("frame"), state=state) {
                    itemsIndexed(rows.value,key={_, name->name}) { i,name ->
                        val drag=rememberRowDrag(state,name)
                        Box(Modifier.rowMotion(this, drag)) {
                            QueueSwipe(i>0, null, {}) {
                                Row(Modifier.fillMaxWidth().height(64.dp).testTag(name),verticalAlignment=Alignment.CenterVertically) {
                                    Text(name,Modifier.weight(1f))
                                    if (i>0) Box(Modifier.testTag("grip"+name)) {
                                        DragGrip(name,drag,i,rows.value.lastIndex,{from,to->
                                            moves.add(from to to)
                                            rows.value=rows.value.moved(from,to)
                                        },first=1)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        val frame=rule.onNodeWithTag("frame")
        val item=rule.onNodeWithTag("Travel",useUnmergedTree=true)
        val orig=item.fetchSemanticsNode().boundsInRoot
        val grip=rule.onNodeWithTag("gripTravel",useUnmergedTree=true).fetchSemanticsNode().boundsInRoot
        val start=grip.center-frame.fetchSemanticsNode().boundsInRoot.topLeft
        rule.mainClock.autoAdvance=false
        try {
            frame.performTouchInput { down(start) }
            rule.mainClock.advanceTimeBy(700)
            frame.performTouchInput { advanceEventTime(700); moveTo(start+Offset(0f,orig.height*.35f)) }
            rule.mainClock.advanceTimeBy(130)
            val delta=item.fetchSemanticsNode().boundsInRoot.center.y-orig.center.y
            assertEquals(orig.height*.35f,delta,orig.height*.08f)
            frame.performTouchInput { moveTo(start+Offset(0f,orig.height*.82f)) }
            rule.mainClock.advanceTimeBy(480)
            frame.performTouchInput { up() }
            rule.mainClock.advanceTimeBy(420)
        } finally { rule.mainClock.autoAdvance=true }
        rule.waitForIdle()
        assertEquals(listOf(1 to 2),moves)
        assertEquals(listOf("Now","No stay","Travel","Finale","Eyes"),rows.value)
    }
}
