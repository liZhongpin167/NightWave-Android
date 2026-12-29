package io.github.lizhongpin167.nightwave

import android.os.Build
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.orbit.coverTravel
import io.github.lizhongpin167.nightwave.ui.*
import org.junit.*
import org.junit.Assert.*

/** Pixel samples stay in RAM. Only synthetic rectangles and icons, no accounts or audio. */
class TideFrameTest {
    @get:Rule val compose = createComposeRule()

    @Before fun isolated() {
        Assume.assumeTrue(Build.HARDWARE in setOf("goldfish","ranchu") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    private fun sample() = compose.onNodeWithTag("stage").captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
    private fun surface(content: @Composable BoxScope.() -> Unit) {
        compose.setContent {
            MaterialTheme {
                Box(Modifier.size(240.dp).testTag("stage").background(Color.Black),
                    contentAlignment = Alignment.Center, content = content)
            }
        }
        compose.waitForIdle()
    }

    @Test fun vectorHasAnIntermediateFrameAndReverses() {
        val pause = mutableStateOf(false)
        surface { TideTransport(pause.value, Color.White, 80.dp, true) }
        val initial = sample()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { pause.value = true }
        compose.mainClock.advanceTimeBy(96)
        val mid = sample()
        compose.mainClock.advanceTimeBy(350)
        val end = sample()
        assertFalse(initial.sameAs(mid))
        assertFalse(end.sameAs(mid))
        assertFalse(initial.sameAs(end))
        compose.runOnIdle { pause.value = false }
        compose.mainClock.advanceTimeBy(80)
        compose.runOnIdle { pause.value = true }
        compose.mainClock.advanceTimeBy(350)
        assertTrue(end.sameAs(sample()))
        compose.mainClock.autoAdvance = true
    }

    @Test fun revealedSurfaceGrowsAndRetracesSamePixels() {
        val fraction = mutableFloatStateOf(0f)
        val window = TideWindow(fraction)
        surface {
            Box(Modifier.align(Alignment.BottomCenter).size(180.dp, 48.dp).then(window.anchor))
            Box(Modifier.fillMaxSize().then(window.mask).background(Color.White))
        }
        fun count(t: Float): Int {
            compose.runOnIdle { fraction.floatValue = t }
            val frame = sample()
            return (0 until frame.height step 4).sumOf { y ->
                (0 until frame.width step 4).count { x -> (frame.getPixel(x,y) and 255) > 200 }
            }
        }
        val start = count(0f)
        val small = count(.22f)
        val large = count(.68f)
        val end = count(1f)
        assertTrue("$start $small $large $end", start < small && small < large && large < end)
        assertEquals(small, count(.22f))
        assertEquals(start, count(0f))
    }

    @Test fun bottomBarLeavesNoHorizontalBackdropSeam() = backdropRoundTrip(rail = false)
    @Test fun sideRailLeavesNoVerticalBackdropSeam() = backdropRoundTrip(rail = true)

    private fun backdropRoundTrip(rail: Boolean) {
        val expanded = mutableStateOf(false)
        val style = Appearance(motion = true)
        val art = mutableStateOf<Bitmap?>(null)
        compose.setContent {
            MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(background = Color.White)) {
                val frame = if (rail) Modifier.size(240.dp, 156.dp) else Modifier.size(156.dp, 240.dp)
                Box(frame.testTag("stage").background(Color.Black)) {
                    PlayerStage(null, expanded.value, style, false, true, { expanded.value = false }, art) { full, links ->
                        Box(Modifier.fillMaxSize()) {
                            if (full) {
                                // This foreground control should only become visible near the end.
                                Box(Modifier.align(Alignment.TopEnd).size(24.dp).background(Color.Red))
                            } else {
                                val bar = if (rail) Modifier.align(Alignment.BottomStart).size(48.dp, 92.dp)
                                    else Modifier.align(Alignment.BottomCenter).size(116.dp, 40.dp)
                                Box(bar.then(links.bar))
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        fun Bitmap.blue(x: Int, y: Int) = getPixel(width * x / 100, height * y / 100) and 255
        assertEquals(0, sample().blue(30, 75))
        compose.mainClock.autoAdvance = false
        for (open in listOf(true, false)) {
            compose.runOnIdle { expanded.value = open }
            compose.mainClock.advanceTimeBy(32L + style.playerTransitionMs / 3)
            val mid = sample()
            // Compare inside the growing window with the far corner. A clipped backdrop
            // leaves the corner black. An unmasked foreground would turn it red instead.
            val inside = mid.blue(30, 75)
            val corner = mid.blue(95, 5)
            assertTrue("open=$open inner=$inside corner=$corner",
                inside in 8..247 && kotlin.math.abs(inside - corner) <= 2)
            compose.mainClock.advanceTimeBy(style.playerTransitionMs.toLong() + 80)
            val end = sample()
            assertEquals(if (open) 255 else 0, end.blue(30, 75))
            assertEquals(0, end.blue(95, 5))
        }
        compose.mainClock.autoAdvance = true
    }

    @Test fun sharedAlbumReturnsToOriginalSlot() {
        val page = mutableStateOf("")
        var active: TabArtTrip? = null
        surface {
            ArtworkPage(page.value, "", true, { page.value = "" }) { shown ->
                val home = shown.isEmpty()
                val trip = LocalTabArtwork.current?.trip
                SideEffect { if (trip != null) active = trip }
                Box(Modifier.fillMaxSize(), contentAlignment = if (home) Alignment.BottomStart else Alignment.TopCenter) {
                    Box(Modifier.size(if (home) 46.dp else 156.dp)
                        .coverTravel(qqArtKey("", false, "fixture")).background(Color.Cyan))
                }
            }
        }
        val first = sample()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { page.value = "album" }
        // Render every 16 ms, not just the final frame of a seven-tick leap.
        val frames = (1..7).map {
            compose.mainClock.advanceTimeByFrame()
            sample()
        }
        val mid = frames.last()
        val slots = compose.runOnIdle { active?.slots?.map {
            listOf(it.page.outgoing, it.page.hidden.value, it.bounds, it.layer?.size, it.recorded)
        } }
        compose.mainClock.advanceTimeBy(850)
        val full = sample()
        assertFalse(first.sameAs(mid))
        assertFalse(full.sameAs(first))
        assertFalse(full.sameAs(mid))
        // A plain slide can also produce three different images. Check the
        // shared artwork itself, between its two resting centers on both axes.
        fun centerOfArt(frame: Bitmap): Pair<Float, Float> {
            var sx = 0L
            var sy = 0L
            var count = 0
            for (y in 0 until frame.height step 2) for (x in 0 until frame.width step 2) {
                val p = frame.getPixel(x, y)
                if ((p and 255) > 190 && (p shr 8 and 255) > 190 && (p shr 16 and 255) < 32) {
                    sx += x
                    sy += y
                    count++
                }
            }
            check(count > 20) { "Missing cyan cover, frame="+frames.indexOf(frame)+" slots="+slots }
            return sx.toFloat() / count to sy.toFloat() / count
        }
        val a = centerOfArt(first)
        val b = centerOfArt(mid)
        for (frame in frames) centerOfArt(frame)
        val c = centerOfArt(full)
        check(a.first < b.first && b.first < c.first && c.second < b.second && b.second < a.second) {
            "Expected cover between endpoints: $a -> $b -> $c"
        }
        compose.runOnIdle { page.value = "" }
        compose.mainClock.advanceTimeBy(950)
        assertTrue(first.sameAs(sample()))
        compose.mainClock.autoAdvance = true
    }

    @Test fun confirmationBurstSettlesAndDoesNotReplayOnRecomposition() {
        val liked = mutableStateOf(false)
        surface { TideHeart(liked.value, Color.White, 88.dp, animate = true, pendingTap = true) }
        val empty = sample()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { liked.value = true }
        compose.mainClock.advanceTimeBy(220)
        val burst = sample()
        compose.mainClock.advanceTimeBy(480)
        val filled = sample()
        assertFalse(empty.sameAs(filled))
        assertFalse(burst.sameAs(filled))
        compose.runOnIdle { liked.value = false }
        compose.mainClock.advanceTimeBy(460)
        assertTrue(empty.sameAs(sample()))
        compose.mainClock.autoAdvance = true
    }

    @Test fun coverSurvivesBriefLoadingButDoesNotStickAfterFailure() {
        val id = mutableIntStateOf(0)
        val red = BitmapPainter(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply {
            eraseColor(android.graphics.Color.RED)
        }.asImageBitmap())
        val pending = androidx.compose.ui.graphics.painter.ColorPainter(Color.Transparent)
        surface {
            TideSleeve(if (id.intValue == 0) red else pending, "cover-" + id.intValue,
                Modifier.size(165.dp), false)
        }
        fun center() = sample().let { it.getPixel(it.width / 2, it.height / 2) }
        assertEquals(android.graphics.Color.RED, center())
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { id.intValue++ }
        compose.mainClock.advanceTimeBy(112)
        assertEquals(android.graphics.Color.RED, center())
        compose.mainClock.advanceTimeBy(520)
        assertFalse(center() == android.graphics.Color.RED)
        compose.mainClock.autoAdvance = true
    }

    @Test fun fastTrackSkipOnlyShowsFinalArtwork() {
        val id = mutableIntStateOf(0)
        val colors = listOf(android.graphics.Color.RED,android.graphics.Color.GREEN,android.graphics.Color.BLUE)
        val painters = colors.map { c ->
            BitmapPainter(Bitmap.createBitmap(8,8,Bitmap.Config.ARGB_8888).apply { eraseColor(c) }.asImageBitmap())
        }
        surface { TideSleeve(painters[id.intValue], "sample-"+id.intValue, Modifier.size(165.dp), false) }
        fun center(): Int = sample().let { it.getPixel(it.width / 2, it.height / 2) }
        assertEquals(colors[0], center())
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { id.intValue = 1 }
        compose.mainClock.advanceTimeBy(112)
        assertFalse(center() in colors)
        compose.runOnIdle { id.intValue = 2 }
        compose.mainClock.advanceTimeBy(950)
        assertEquals(colors[2],center())
        compose.mainClock.autoAdvance = true
    }

    @Test fun reducedMotionRendersFinalIconImmediately() {
        val pause = mutableStateOf(false)
        surface {
            CompositionLocalProvider(LocalNightMotion provides NightMotion(false)) {
                TideTransport(pause.value, Color.White, 72.dp, true)
            }
        }
        val first = sample()
        compose.mainClock.autoAdvance = false
        compose.runOnIdle { pause.value = true }
        compose.mainClock.advanceTimeBy(48)
        val end = sample()
        assertFalse(first.sameAs(end))
        compose.mainClock.advanceTimeBy(400)
        assertTrue(end.sameAs(sample()))
        compose.mainClock.autoAdvance = true
    }
}
