package io.github.lizhongpin167.nightwave

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.ui.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.io.File

/** Runs real Canvas and pointer code with deterministic synthetic content on a QA device. */
class PlayerEffectsTest {
    @get:Rule val compose = createComposeRule()

    // The accessibility assertions below are in Chinese. Do not depend on the host device locale.
    private val chinese by lazy {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val config = android.content.res.Configuration(app.resources.configuration).apply {
            setLocale(java.util.Locale.forLanguageTag(Language.ZH.tag))
        }
        UiLanguage(Language.ZH, Language.ZH, app.createConfigurationContext(config).resources) {}
    }

    @Test fun reviewSoftGlowIteration() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalNightMotion provides rememberNightMotion(true)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Box(Modifier.fillMaxSize().background(Color(0xff393e47)), contentAlignment = Alignment.Center) {
                        GlowSeekBar(20_000, 100_000, true, seek = {}, accent = Color(0xffb4c5ff),
                            modifier = Modifier.width(300.dp))
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(960)
        capture("review-selected-3.png")
        compose.mainClock.autoAdvance = true
    }

    private fun capture(name: String): Bitmap {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = app.getExternalFilesDir("qa")!!.apply { mkdirs() }
        val image = compose.onRoot().captureToImage().asAndroidBitmap()
        File(directory, name).outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return image
    }

    @Test fun coverTracksHeldFingerAndDragNeverBecomesTap() {
        var clicks = 0
        val motion = mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalLanguage provides chinese, LocalNightMotion provides rememberNightMotion(motion.value)) {
                Box(Modifier.fillMaxSize().background(Color(0xff18232b)), contentAlignment = Alignment.Center) {
                    InteractiveArtwork(motion.value, { clicks++ }, "切换歌词", Modifier.size(280.dp)) {
                        Box(Modifier.fillMaxSize().background(Color(0xffeeb84b)))
                        Box(Modifier.align(Alignment.TopStart).size(70.dp).background(Color(0xffef684a)))
                        Box(Modifier.align(Alignment.BottomEnd).size(70.dp).background(Color(0xff378ca4)))
                    }
                }
            }
        }
        val cover = compose.onNodeWithContentDescription("专辑封面，点击切换歌词")
        val resting = capture("cover-rest.png")
        cover.performTouchInput { down(center); moveTo(Offset(width * .82f, height * .18f)) }
        assertFalse("Held touch must visibly tilt the artwork", resting.sameAs(capture("cover-held-top-right.png")))
        cover.performTouchInput { moveTo(Offset(width * .18f, height * .82f)) }
        capture("cover-held-bottom-left.png")
        cover.performTouchInput { moveTo(center); up() }
        compose.waitForIdle()
        assertEquals("Returning a drag to its origin must not click", 0, clicks)
        assertTrue("Released artwork must return to its original image", resting.sameAs(capture("cover-returned.png")))
        cover.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, clicks) }
        cover.performTouchInput { down(center); moveTo(Offset(width * .8f, height * .2f)); cancel() }
        compose.runOnIdle { assertEquals(1, clicks); motion.value = false }
        cover.performTouchInput { down(center); moveTo(Offset(width * .8f, height * .2f)) }
        capture("cover-motion-disabled.png")
        cover.performTouchInput { up() }
        compose.runOnIdle { assertEquals(1, clicks) }
        cover.performClick()
        compose.runOnIdle { assertEquals("Accessibility click remains available", 2, clicks) }
    }

    @Test fun glowEndpointsHeldDraggingAndBufferingUseOneTrack() {
        val position = mutableStateOf(0L)
        val accent = mutableStateOf(Color(0xffef805e))
        val buffering = mutableStateOf(false)
        var seeks = 0
        var target = -1L
        compose.setContent {
            CompositionLocalProvider(LocalLanguage provides chinese, LocalNightMotion provides rememberNightMotion(true)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Box(Modifier.fillMaxSize().background(Color(0xff17212b)), contentAlignment = Alignment.Center) {
                        GlowSeekBar(position.value, 100_000, false,
                            seek = { seeks++; target = it; position.value = it }, accent = accent.value,
                            modifier = Modifier.width(300.dp), buffering = buffering.value)
                    }
                }
            }
        }
        val bar = compose.onNodeWithContentDescription("歌曲进度")
        for (color in listOf(Color(0xffef805e), Color(0xffe8c44e), Color(0xff65c6ec))) {
            compose.runOnIdle { accent.value = color }
            for (percent in listOf(0, 1, 50, 99, 100)) {
                compose.runOnIdle { position.value = percent * 1000L }
                capture("glow-${color.value}-$percent.png")
                val bitmap = bar.captureToImage().asAndroidBitmap()
                val background = bitmap.getPixel(0, 0)
                for (x in 0 until bitmap.width) {
                    assertEquals("No rectangular glow top edge at $percent%", background, bitmap.getPixel(x, 0))
                    assertEquals("No rectangular glow bottom edge at $percent%", background,
                        bitmap.getPixel(x, bitmap.height - 1))
                }
                if (percent in 1..99) {
                    val head = bitmap.width * percent / 100
                    val before = bitmap.getPixel((head - 3).coerceAtLeast(0), bitmap.height / 2)
                    val after = bitmap.getPixel((head + bitmap.width / 12).coerceAtMost(bitmap.width - 1), bitmap.height / 2)
                    assertTrue("Bright head must meet the actual progress end", android.graphics.Color.red(before) >
                        android.graphics.Color.red(after) + 20)
                }
                if (percent == 50) {
                    val head = bitmap.width / 2
                    fun light(x: Int): Int {
                        val pixel = bitmap.getPixel(x, bitmap.height / 2)
                        return android.graphics.Color.red(pixel) + android.graphics.Color.green(pixel) +
                            android.graphics.Color.blue(pixel)
                    }
                    val crossing = (head - 5..head + 5).first { light(it) < 510 }
                    assertTrue("White cap must end at the seek position", kotlin.math.abs(crossing - head) <= 1)
                    for (x in crossing - 2..crossing + 2) {
                        assertTrue("No second bright rim or dark gap", light(x + 1) <= light(x) + 3)
                    }
                }
            }
        }
        for (fraction in listOf(.25f, .75f)) {
            bar.performTouchInput { down(center.copy(x = width * fraction)) }
            capture("glow-held-${(fraction * 100).toInt()}.png")
            bar.performTouchInput { up() }
            compose.runOnIdle { assertEquals((100_000 * fraction).toLong(), target) }
        }
        compose.mainClock.autoAdvance = false
        bar.performTouchInput { down(center.copy(x = width * .3f)) }
        compose.mainClock.advanceTimeBy(160)
        capture("comet-forward-30.png")
        bar.performTouchInput { moveTo(center.copy(x = width * .75f)) }
        compose.mainClock.advanceTimeBy(64)
        capture("comet-forward-75.png")
        bar.performTouchInput { moveTo(center.copy(x = width * .5f)) }
        compose.mainClock.advanceTimeBy(64)
        capture("comet-backward-50.png")
        val held = bar.captureToImage().asAndroidBitmap()
        val density = held.width / 300f
        val row = held.height / 2 - (5 * density).toInt()
        val background = held.getPixel(0, 0)
        val head = held.width / 2
        val left = head - (12 * density).toInt()
        assertNotEquals("Comet must have a visible tail on the left", background, held.getPixel(left, row))
        for (x in head + (5 * density).toInt() until held.width) {
            assertEquals("Only the rounded cap halo may extend forward; the wake stays on the left",
                background, held.getPixel(x, row))
        }
        val tailLeft = head - (65 * density).toInt()
        fun brightness(pixel: Int) = android.graphics.Color.red(pixel) +
            android.graphics.Color.green(pixel) + android.graphics.Color.blue(pixel)
        assertTrue("The visible plume must touch the cap shoulder, not begin farther back",
            brightness(held.getPixel(head - (3.5f * density).toInt(), row)) > brightness(background) + 10)
        val joinStart = head - (10.5f * density).toInt()
        for (y in held.height / 2 - (2 * density).toInt()..held.height / 2 + (2 * density).toInt()) {
            val step = (joinStart - 3..joinStart + 3).maxOf { x ->
                kotlin.math.abs(brightness(held.getPixel(x + 1, y)) - brightness(held.getPixel(x, y)))
            }
            assertTrue("No vertical AA seam where the body meets the head, step=$step", step < 45)
        }
        val lowerEdge = (held.height / 2f + 3.5f * density).toInt()
        assertTrue("Body and head join must share the same lower edge",
            kotlin.math.abs(brightness(held.getPixel(joinStart - 3, lowerEdge)) -
                brightness(held.getPixel(joinStart + 2, lowerEdge))) < 90)
        assertTrue("The diffuse tail must fade away from the bright head",
            brightness(held.getPixel(left, row)) > brightness(held.getPixel(tailLeft, row)))
        assertTrue("Reversed dragging still leaves the longer light plume on the left",
            brightness(held.getPixel(left, row)) > brightness(held.getPixel(head + (12 * density).toInt(), row)))
        bar.performTouchInput { up() }
        compose.mainClock.advanceTimeBy(16)
        capture("comet-release-16ms.png")
        compose.mainClock.advanceTimeBy(144)
        capture("comet-release-160ms.png")
        compose.mainClock.advanceTimeBy(200)
        capture("comet-release-360ms.png")
        val settled = bar.captureToImage().asAndroidBitmap()
        assertEquals("The trail must disappear after 300ms", background, settled.getPixel(left, row))
        compose.runOnIdle {
            assertEquals(3, seeks)
            assertEquals(50_000L, target)
            accent.value = Color(0xfff59889)
            buffering.value = true
        }
        compose.mainClock.advanceTimeBy(200)
        capture("buffering-outbound.png")
        compose.mainClock.advanceTimeBy(700)
        capture("buffering-end.png")
        val loadingBar = bar.captureToImage().asAndroidBitmap()
        assertNotEquals("Loading must draw a continuous filled segment from the left",
            loadingBar.getPixel(loadingBar.width - 2, loadingBar.height / 2),
            loadingBar.getPixel(loadingBar.width / 8, loadingBar.height / 2))
        compose.mainClock.advanceTimeBy(464)
        capture("buffering-fading.png")
        compose.mainClock.advanceTimeBy(80)
        capture("buffering-restart.png")
        compose.onAllNodesWithContentDescription("歌曲进度").assertCountEquals(1)
        compose.runOnIdle { assertEquals("Buffering must never submit a seek", 3, seeks); buffering.value = false }
        compose.mainClock.autoAdvance = true
        capture("buffering-completed.png")
        bar.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(4, seeks); assertEquals(50_000L, target) }
    }

    @Test fun cachedSoftLightHasTransparentBorders() {
        val joint = createSeekHeadJoin(Color.White).asAndroidBitmap()
        val body = createSeekBody(Color(0xfff59889), Color.White).asAndroidBitmap()
        assertEquals(255, android.graphics.Color.alpha(joint.getPixel(0, joint.height / 2)))
        for (y in 0 until joint.height) {
            assertEquals("Straight edge must continue into the round cap on every row",
                body.getPixel(body.width - 1, y), joint.getPixel(0, y))
            assertEquals("The cap must not cover the halo with an opaque gray rectangle", 0,
                android.graphics.Color.alpha(joint.getPixel(joint.width - 1, y)))
        }
        val bitmap = createSeekGlow(Color(0xfff59889)).asAndroidBitmap()
        for (x in 0 until bitmap.width) {
            assertEquals(0, android.graphics.Color.alpha(bitmap.getPixel(x, 0)))
            assertEquals(0, android.graphics.Color.alpha(bitmap.getPixel(x, bitmap.height - 1)))
        }
        for (y in 0 until bitmap.height) {
            assertEquals(0, android.graphics.Color.alpha(bitmap.getPixel(0, y)))
            assertEquals(0, android.graphics.Color.alpha(bitmap.getPixel(bitmap.width - 1, y)))
        }
        val center = bitmap.height / 2
        val head = bitmap.width * 96 / 100
        fun alpha(x: Int, y: Int) = android.graphics.Color.alpha(bitmap.getPixel(x, y))
        for (x in head + 1 until bitmap.width) {
            for (y in 0 until bitmap.height) assertEquals(0, alpha(x, y))
        }
        assertTrue("Mist meets the shoulder", alpha(head - 7, center - 8) > 10)
        assertTrue("Mist opens behind the cap", alpha(head - 56, center - 32) > 10)
        assertTrue("Tail fades toward the left", alpha(head - 56, center) > alpha(head - 180, center))
        assertTrue("Mist stays translucent", (0 until bitmap.width).maxOf { alpha(it, center) } in 60..120)
    }

    @Test fun bufferingPreservesPlayedPositionAndShowsOnlyTheKnownBufferedRange() {
        compose.mainClock.autoAdvance = false
        val buffering = mutableStateOf(false)
        val duration = mutableLongStateOf(100000L)
        var seeks = 0
        compose.setContent {
            CompositionLocalProvider(LocalLanguage provides chinese, LocalNightMotion provides NightMotion(true)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Box(Modifier.fillMaxSize().background(Color(0xff17212b)), contentAlignment = Alignment.Center) {
                        GlowSeekBar(25_000L, duration.longValue, false, { seeks++ }, Color(0xff65c6ec),
                            Modifier.width(300.dp), buffering = buffering.value, buffered = 60_000L)
                    }
                }
            }
        }
        val bar = compose.onNodeWithContentDescription("歌曲进度")
        compose.mainClock.advanceTimeBy(320)
        fun colourAt(percent: Int): Int {
            val bmp = bar.captureToImage().asAndroidBitmap()
            return bmp.getPixel(bmp.width * percent / 100, bmp.height / 2)
        }
        val actual = colourAt(20)
        val ahead = colourAt(45)
        assertNotEquals(ahead, colourAt(85))
        assertNotEquals(actual, ahead)
        compose.runOnIdle { buffering.value = true }
        repeat(4) {
            compose.mainClock.advanceTimeBy(370)
            assertEquals("Buffering must not rewind the displayed time", actual, colourAt(20))
            assertTrue("Not yet played", android.graphics.Color.red(colourAt(45)) < 180)
        }
        compose.runOnIdle { duration.longValue = 0L }
        compose.mainClock.advanceTimeBy(32)
        bar.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals("Unknown duration cannot seek to 1ms", 0, seeks) }
    }

    @Test fun bufferedTintHasNoSecondCapOnFullRailOrDock() {
        compose.mainClock.autoAdvance = false
        val position = mutableLongStateOf(42_000L)
        val buffered = mutableLongStateOf(0L)
        val tags = listOf("full", "rail", "dock")
        compose.setContent {
            CompositionLocalProvider(LocalLanguage provides chinese, LocalNightMotion provides NightMotion(true)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    val accent = Color(0xff68eed1)
                    Box(Modifier.fillMaxSize().background(Color(0xff17212b)), contentAlignment = Alignment.Center) {
                        Column {
                            GlowSeekBar(position.longValue, 358_000L, false, {}, accent,
                                Modifier.width(300.dp).testTag("full"), buffered = buffered.longValue)
                            GlowSeekBar(position.longValue, 358_000L, false, {}, accent,
                                Modifier.width(180.dp).testTag("rail"), compact = true, buffered = buffered.longValue)
                            DockGlowProgress(position, 358_000L, false, accent,
                                Modifier.width(260.dp).height(12.dp).testTag("dock"), buffered.longValue)
                        }
                    }
                }
            }
        }
        fun pixels(tag: String): IntArray {
            val bmp = compose.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
            return IntArray(bmp.width) { android.graphics.Color.green(bmp.getPixel(it, bmp.height / 2)) }
        }
        compose.mainClock.advanceTimeBy(64)
        val original = tags.associateWith { pixels(it) }
        compose.runOnIdle { buffered.longValue = 134_000L }
        compose.mainClock.advanceTimeBy(300)
        for (tag in tags) {
            val before = original.getValue(tag)
            val now = pixels(tag)
            fun change(x: Int) = kotlin.math.abs(now[x] - before[x])
            val peak = change(now.size * 18 / 100)
            assertTrue("$tag should show real buffer, not a second played bar: $peak", peak in 5..35)
            assertTrue("$tag must not recolor the played cap", (0 until now.size * 11 / 100).all { change(it) <= 2 })
            assertTrue("$tag should already be fading before 134 s", change(now.size * 33 / 100) < peak / 2)
            val edge = (now.size * 30 / 100 until now.size * 42 / 100)
                .maxOf { kotlin.math.abs(now[it] - now[it + 1]) }
            assertTrue("$tag has a hard buffer edge: $edge", edge <= 5)
            assertTrue("$tag painted beyond the renderer buffer", change(now.size / 2) <= 2)
        }
        compose.runOnIdle { buffered.longValue = 60_000L }
        compose.mainClock.advanceTimeBy(32)
        for (tag in tags) {
            val now = pixels(tag)
            val x = now.size / 5
            assertTrue("$tag retained a stale buffer after retreat",
                kotlin.math.abs(now[x] - original.getValue(tag)[x]) <= 2)
        }
    }

    @Test fun qualityFeedbackStaysInTheCapsuleButItsWholeTargetClicks() {
        compose.mainClock.autoAdvance = false
        var taps = 0
        compose.setContent {
            CompositionLocalProvider(LocalLanguage provides chinese, LocalNightMotion provides NightMotion(true)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Box(Modifier.fillMaxSize().background(Color(0xff17212b)), contentAlignment = Alignment.Center) {
                        QqQualityBadge("SD", Modifier.testTag("badge")) { taps++ }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(64)
        val badge = compose.onNodeWithTag("badge").assertHasClickAction()
        val bounds = badge.fetchSemanticsNode().boundsInRoot
        val min = with(compose.density) { 48.dp.toPx() } - 1f
        assertTrue(bounds.width >= min && bounds.height >= min)
        val rest = badge.captureToImage().asAndroidBitmap()
        val background = rest.getPixel(0, 0)
        badge.performTouchInput { down(center.copy(y = height * .12f)) }
        compose.mainClock.advanceTimeBy(180)
        val held = badge.captureToImage().asAndroidBitmap()
        assertFalse("The compact badge should still acknowledge pressure", rest.sameAs(held))
        val widths = (0 until held.height).map { y ->
            (0 until held.width).count { x -> held.getPixel(x, y) != background }
        }
        val painted = widths.filter { it > 0 }
        assertTrue("Feedback filled the rectangular touch target", painted.size < held.height * .75f)
        assertTrue("Quality capsule should have curved ends", painted.isNotEmpty() && painted.first() < painted.max())
        badge.performTouchInput { up() }
        compose.runOnIdle { assertEquals(1, taps) }
    }

    @Test fun normalPlaybackGlowStaysProportionalToTheThinCore() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            CompositionLocalProvider(LocalLanguage provides chinese, LocalNightMotion provides rememberNightMotion(true)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    Box(Modifier.fillMaxSize().background(Color(0xff17212b)), contentAlignment = Alignment.Center) {
                        GlowSeekBar(50_000, 100_000, true, seek = {}, accent = Color(0xff65c6ec),
                            modifier = Modifier.width(300.dp))
                    }
                }
            }
        }
        val bar = compose.onNodeWithContentDescription("歌曲进度")
        for (step in 0..3) {
            compose.mainClock.advanceTimeBy(280)
            capture("normal-playing-phase-$step.png")
            val bitmap = bar.captureToImage().asAndroidBitmap()
            val density = bitmap.width / 300f
            val head = bitmap.width / 2
            val center = bitmap.height / 2
            val background = bitmap.getPixel(0, 0)
            // Nothing in front of the comet should spill outside the thin track.
            for (offset in 2..12) for (sign in listOf(-1,1)) {
                assertEquals("No oval highlight ahead of the tip",background,
                    bitmap.getPixel(head+(offset*density).toInt(),center+sign*(4*density).toInt()))
            }
            // Keep the cap compact; the separate album-color mist may spread farther behind it.
            for (x in head - (4 * density).toInt()..head + (8 * density).toInt()) {
                for (sign in listOf(-1, 1)) {
                    val pixel = bitmap.getPixel(x, center + sign * (8 * density).toInt())
                    assertEquals("Normal playback must not produce an oversized vertical bubble", background, pixel)
                }
            }
            assertNotEquals("The thin bar must still have visible light behind its head", background,
                bitmap.getPixel(head - (8 * density).toInt(), center - (3 * density).toInt()))
        }
        compose.mainClock.autoAdvance = true
    }
}


