package io.github.lizhongpin167.nightwave.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.Track
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.Locale

/** Real player composables, but no service, account, audio, or image loader. */
class TransportStage131Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val dispatcher get() = rule.activity.onBackPressedDispatcher
    private lateinit var port: SilentPlayer

    @Before fun isolated() {
        Assume.assumeTrue(Build.VERSION.SDK_INT == 36 && Build.HARDWARE in setOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    private class SilentPlayer(playing: Boolean) : PlayerPort {
        val song = Track("stage", "fixture", path = "", title = "Blue Hour", artist = "NightWave",
            album = "Afterglow", duration = 180000L, cover = "fixture-stage")
        val calls = mutableListOf<String>()
        override val state = MutableStateFlow(Playing(song.id, playing = playing, playRequested = playing,
            duration = song.duration, metadata = song))
        override val position = MutableStateFlow(63000L)
        override val actions = PlayerActions()
        override fun toggle() {
            calls += "toggle"
            val old = state.value
            state.value = old.copy(playing = !old.playing, playRequested = !old.playRequested)
        }
        override fun next() { calls += "next" }
        override fun previous() { calls += "previous" }
        override fun seek(value: Long) { calls += "seek:$value" }
    }

    private fun artwork() = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val canvas = Canvas(this)
        paint.shader = LinearGradient(0f, 0f, 128f, 256f, 0xff14265c.toInt(), 0xff49c1cd.toInt(), Shader.TileMode.CLAMP)
        canvas.drawPaint(paint)
        paint.shader = null
        paint.color = 0xffffd58f.toInt()
        canvas.drawCircle(158f, 98f, 48f, paint)
        paint.color = 0xff1a5376.toInt()
        canvas.drawCircle(23f, 330f, 204f, paint)
        paint.color = 0xff102851.toInt()
        canvas.drawCircle(237f, 355f, 198f, paint)
    }

    private fun render(playing: Boolean = false, motion: Boolean = true, predictive: Boolean = false,
                       rail: Rail = Rail.Bottom, seekTint: Color? = null, realWindow: Boolean = false,
                       durationMs: Int = 800) {
        port = SilentPlayer(playing)
        val track = port.song
        val art = mutableStateOf<Bitmap?>(artwork())
        val style = Appearance(motion = motion, predictiveBack = predictive, playerTransitionMs = durationMs)
        val cfg = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(Language.ZH.tag)) }
        val language = UiLanguage(Language.ZH, Language.ZH, app.createConfigurationContext(cfg).resources) {}
        rule.mainClock.autoAdvance = false
        rule.setContent {
            var expanded by remember { mutableStateOf(false) }
            val state by port.state.collectAsState()
            val close = { expanded = false }
            NightWaveTheme(style, "") { _, _, _ ->
                // A distinct primary lets us locate the actual transport glyph, not its invisible hit box.
                MaterialTheme(colorScheme = MaterialTheme.colorScheme.copy(primary = Color(0xffff57b0))) {
                    CompositionLocalProvider(LocalLanguage provides language, LocalTablet provides (realWindow && LocalTablet.current),
                        LocalSeekAccent provides (seekTint ?: LocalSeekAccent.current),
                        LocalArtworkPreview provides (track.cover to art),
                        LocalNightMotion provides remember { NightMotion(motion) },
                        LocalPredictiveBack provides predictive) {
                        PlayerStage(track.cover, expanded, style, state.playing, true, close, art,
                            expand = { expanded = true }) { full, links ->
                            if (full) {
                                ExpandedPlayer(track, state, style, port, null, links, expanded, null, null, close)
                            } else if (realWindow) {
                                WaveFrame(track, state, port, style, links, 0, 0f, {}, { expanded = true }) { dock ->
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) { dock() }
                                }
                            } else Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
                                Box(if (rail == Rail.Bottom) Modifier else Modifier.width(rail.width.dp)) {
                                    MiniPlayer(track, state, port, style, remember { mutableFloatStateOf(1f) },
                                        links, { expanded = true }, rail)
                                }
                            }
                        }
                    }
                }
            }
        }
        advance(80)
    }

    private fun advance(ms: Long = 1100) {
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun open() {
        rule.onNodeWithText(port.song.title, useUnmergedTree = true).assertIsDisplayed().performTouchInput { click() }
    }

    private fun button(label: String) = rule.onNodeWithContentDescription(label)
        .assertIsDisplayed().assertIsEnabled().assertHasClickAction()
    private fun bounds(label: String) = button(label).fetchSemanticsNode().boundsInRoot
    private fun tap(label: String) { button(label).performTouchInput { click() } }

    private fun commands(vararg expected: String) = rule.runOnIdle {
        assertEquals(expected.toList(), port.calls)
        assertEquals(63000L, port.position.value)
    }

    private fun checkRow(toggle: String): Rect {
        val play = bounds(toggle)
        val prev = bounds("上一首")
        val next = bounds("下一首")
        assertTrue(prev.right <= play.left && play.right <= next.left)
        assertEquals(play.center.y, prev.center.y, 1f)
        assertEquals(play.center.y, next.center.y, 1f)
        return play
    }

    private fun frame(name: String? = null): Rect {
        rule.waitForIdle()
        val image = rule.onRoot().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
        if (name != null) File(app.cacheDir, "qq104-transport-$name.png").outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        val row = IntArray(image.width)
        var left = image.width
        var top = image.height
        var right = -1
        var bottom = -1
        for (y in 0 until image.height) {
            image.getPixels(row, 0, image.width, 0, y, image.width, 1)
            for (x in row.indices) {
                val pixel = row[x]
                val green = (pixel shr 8) and 255
                if (((pixel shr 16) and 255) - green > 110 && (pixel and 255) - green > 60) {
                    left = minOf(left, x)
                    right = maxOf(right, x)
                    top = minOf(top, y)
                    bottom = y
                }
            }
        }
        assertTrue("Missing play/pause glyph in $name", right > left && bottom > top)
        return Rect(left.toFloat(), top.toFloat(), right + 1f, bottom + 1f)
    }

    private fun halfway(name: String): Rect {
        // Give both anchors a layout pass. NightMotion.Player reaches 50% at ~251 ms of 800.
        repeat(2) { advance(16) }
        advance(256)
        return frame(name)
    }

    private fun between(mini: Rect, mid: Rect, full: Rect) {
        val path = full.center - mini.center
        val moved = mid.center - mini.center
        val fraction = (moved.x * path.x + moved.y * path.y) / path.getDistanceSquared()
        assertTrue("Glyph did not travel: $mini -> $mid -> $full", fraction in .12f.. .88f)
        // Crossfading two buttons can also put their average halfway along the path.
        assertTrue("Double image: $mid", mid.width < mini.width && mid.height < mini.height)
    }

    @Test fun seekStripTravelsBothWaysWithoutDoublingOrJumpingToZero() {
        render(seekTint = Color(0xff10ff28))
        fun strip(tag: String): Int {
            val screen = rule.onRoot().captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
            File(app.cacheDir, "qq104-strip-$tag.png").outputStream().use {
                check(screen.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            val row = IntArray(screen.width)
            val band = (0 until screen.height).filter { y ->
                screen.getPixels(row, 0, screen.width, 0, y, screen.width, 1)
                row.count { pixel ->
                    val green = pixel shr 8 and 255
                    green - (pixel shr 16 and 255) > 90 && green - (pixel and 255) > 90
                } > screen.width / 25
            }
            assertTrue("Timeline vanished in $tag", band.isNotEmpty())
            assertTrue("Two tracks visible in $tag", band.last() - band.first() < screen.height / 32)
            return (band.first() + band.last()) / 2
        }
        val bottom = strip("01-dock")
        open()
        advance(32); advance(320)
        val rising = strip("02-lift")
        advance()
        val top = strip("03-full")
        assertTrue("No upward travel: $bottom, $rising, $top", rising in (top + 5)..(bottom - 5))
        tap("收起播放页")
        advance(32); advance(320)
        val sinking = strip("04-drop")
        assertTrue("No downward travel: $top, $sinking, $bottom", sinking in (top + 5)..(bottom - 5))
        advance()
        assertEquals(bottom, strip("05-return"))
        commands()
    }

    @Test fun heldSeekShowsDeltaAndCancelDoesNotChangeTheSong() {
        render()
        open(); advance()
        val bar = rule.onNodeWithContentDescription("歌曲进度")
        val top = bar.fetchSemanticsNode().boundsInRoot.top
        bar.performTouchInput { down(center.copy(x = width * .5f)) }
        advance(200)
        rule.onNodeWithText("+0:27").assertIsDisplayed()
        assertEquals(top, bar.fetchSemanticsNode().boundsInRoot.top, 1f)
        frame("scrub")
        bar.performTouchInput { moveTo(center.copy(x = width * .25f)) }
        advance(200)
        rule.onNodeWithText("−0:18").assertIsDisplayed()
        bar.performTouchInput { cancel() }
        advance(320)
        commands()
        rule.onNodeWithText("1:03").assertIsDisplayed()
        bar.performTouchInput { click(center.copy(x = width * .5f)) }
        advance(220)
        commands("seek:90000")
        rule.onNodeWithText("1:30").assertIsDisplayed()
    }

    @Test fun pausedOpensPlayingReturnsAndEveryTapFiresOnce() {
        render()
        val mini = bounds("播放")
        val next = bounds("下一首")
        rule.onNodeWithContentDescription("上一首").assertDoesNotExist()
        val start = frame("01-mini")
        open()
        val opening = halfway("02-opening")
        advance()
        val full = checkRow("播放")
        val end = frame("03-expanded")
        assertTrue(full.width > mini.width && end.height > start.height)
        assertTrue(mini.contains(start.center) && full.contains(end.center))
        commands()
        tap("上一首")
        tap("下一首")
        tap("播放")
        advance(400)
        assertEquals(full, checkRow("暂停"))
        tap("收起播放页")
        val closing = halfway("04-closing")
        advance()
        val returned = frame("05-returned")
        assertEquals(mini, bounds("暂停"))
        assertEquals(next, bounds("下一首"))
        assertTrue(mini.contains(returned.center))
        between(mini, opening, full)
        between(mini, closing, full)
        commands("previous", "next", "toggle")
        tap("暂停")
        advance(320)
        tap("下一首")
        advance(320)
        assertEquals(mini, bounds("播放"))
        commands("previous", "next", "toggle", "toggle", "next")
    }

    @Test fun measuredWindowDockToPlayerAndBack() {
        render(realWindow = true, seekTint = Color.Green)
        val origin = bounds("播放")
        val screen = rule.onRoot().fetchSemanticsNode().boundsInRoot
        fun capture(tag: String) {
            rule.waitForIdle()
            val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
            File(app.cacheDir, "qq104-window-$tag.png").outputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        capture("01-start")
        open()
        advance(32); advance(320)
        capture("02-moving")
        advance()
        capture("03-full")
        val play = checkRow("播放")
        val bar = rule.onNodeWithContentDescription("歌曲进度").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue("Seek bar and transport overlap: $bar, $play", bar.bottom <= play.top + 1f)
        assertTrue(screen.contains(play.center) && play.bottom <= screen.bottom + 1f)
        rule.onNodeWithText(port.song.title, useUnmergedTree = true).assertIsDisplayed()
        tap("收起播放页")
        advance(32); advance(320)
        capture("04-return")
        advance()
        assertEquals(origin, bounds("播放"))
        commands()
    }

    @Test fun immediateBackWhileOpeningRestoresCompactRailAndBothStepTargets() {
        render(rail = Rail.Compact)
        val origin = checkRow("播放")
        open()
        advance(128)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        advance()
        assertEquals(origin, checkRow("播放"))
        rule.onNodeWithContentDescription("收起播放页").assertDoesNotExist()
        commands()
        tap("上一首")
        tap("下一首")
        advance(320)
        commands("previous", "next")
    }

    private fun pullHeader(distanceDp: Int, retreatDp: Int = 0): Rect {
        val root = rule.onRoot()
        val screen = root.fetchSemanticsNode().boundsInRoot
        val start = Offset(screen.center.x, bounds("收起播放页").center.y) - screen.topLeft
        val distance = with(rule.density) { distanceDp.dp.toPx() }
        val retreat = with(rule.density) { retreatDp.dp.toPx() }
        root.performTouchInput {
            down(start)
            for (step in 1..6) {
                advanceEventTime(24)
                moveTo(start + Offset(0f, distance * step / 6))
            }
            if (retreat > 0f) moveTo(start + Offset(0f, distance - retreat))
        }
        return try {
            // Inspect the shared glyph under a held pointer, not the animation after UP.
            advance(144)
            frame()
        } finally {
            root.performTouchInput { advanceEventTime(144); up() }
            advance()
        }
    }

    @Test fun headerPullCancelsBelowThresholdThenCollapsesAndReopensWithoutPlayback() {
        render(predictive = false)
        val mini = bounds("播放")
        val origin = frame().center
        open()
        advance()
        val full = checkRow("播放")
        val rest = frame().center
        val small = pullHeader(60)
        assertTrue("Short drag never moved the glyph: $small",
            (small.center - origin).getDistance() < (rest - origin).getDistance() - 1f)
        assertEquals(full, checkRow("播放"))
        assertTrue("Cancelled drag left a displaced glyph", (frame().center - rest).getDistance() <= 2f)
        commands()

        val large = pullHeader(234)
        between(mini, large, full)
        assertTrue((large.center - origin).getDistance() < (small.center - origin).getDistance())
        rule.onNodeWithContentDescription("收起播放页").assertDoesNotExist()
        assertEquals(mini, bounds("播放"))
        assertTrue((frame().center - origin).getDistance() <= 2f)
        open()
        advance()
        assertEquals(full, checkRow("播放"))
        // Crossing the visual stop and moving part way back still leaves a net downward pull.
        pullHeader(470, 220)
        rule.onNodeWithContentDescription("收起播放页").assertDoesNotExist()
        assertEquals(mini, bounds("播放"))
        open()
        advance()
        commands()
        tap("下一首")
        advance(320)
        commands("next")
    }

    // Measure the actual moving play glyph before releasing the pointer. A click followed by
    // a normal page transition must not pass for a finger-driven drag.
    private fun pullPlayer(from: Offset, dp: Int, cancelled: Boolean = false, capture: String? = null): Rect {
        val root = rule.onRoot()
        val start = from - root.fetchSemanticsNode().boundsInRoot.topLeft
        val distance = with(rule.density) { dp.dp.toPx() }
        root.performTouchInput {
            down(start)
            for (step in 1..6) {
                advanceEventTime(12)
                moveTo(start + Offset(0f, distance * step / 6))
            }
        }
        return try {
            // A throw no longer bypasses the normal animation. Hold until the painted
            // position has caught up to the requested (still unreleased) pointer.
            advance(850)
            frame(capture)
        } finally {
            root.performTouchInput {
                advanceEventTime(120)
                if (cancelled) cancel() else up()
            }
            advance()
        }
    }

    private fun miniTitle() = rule.onNodeWithText(port.song.title, useUnmergedTree = true)
        .assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center

    private fun sleeveCenter() = rule.onNode(hasContentDescription("专辑封面", substring = true))
        .assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center

    @Test fun fastFlickStillHasAnIntermediateFrameInBothDirections() {
        render(realWindow = true, durationMs = Appearance().playerTransitionMs)
        val start = bounds("播放")
        fun flick(from: Offset, dp: Int, name: String): Rect {
            val root = rule.onRoot()
            val downAt = from - root.fetchSemanticsNode().boundsInRoot.topLeft
            val delta = Offset(0f, with(rule.density) { dp.dp.toPx() })
            root.performTouchInput {
                down(downAt)
                moveTo(downAt + delta * .5f, 16)
                moveTo(downAt + delta, 16)
                up()
            }
            advance(180)
            val middle = frame(name)
            advance(360)
            return middle
        }
        val up = flick(miniTitle(), -360, "flick-up")
        val full = checkRow("播放")
        between(start, up, full)
        val down = flick(sleeveCenter(), 360, "flick-down")
        between(start, down, full)
        assertEquals(start, bounds("播放"))
        commands()
    }

    @Test fun releaseWithoutAnyMoveStillAnimatesAndNeverActivatesTheControls() {
        render(realWindow = true, durationMs = Appearance().playerTransitionMs)
        val mini = bounds("播放")
        fun throwFrom(at: Offset, sign: Float): Rect {
            val distance = with(rule.density) { 168.dp.toPx() } * sign
            // Dispatch directly: touch injection helpers can insert a MOVE before UP.
            rule.runOnUiThread {
                val end = SystemClock.uptimeMillis()
                fun send(action: Int, time: Long, y: Float) {
                    val event = MotionEvent.obtain(end - 16L, time, action, at.x, y, 0)
                    try { rule.activity.dispatchTouchEvent(event) } finally { event.recycle() }
                }
                send(MotionEvent.ACTION_DOWN, end - 16L, at.y)
                send(MotionEvent.ACTION_UP, end, at.y + distance)
            }
            advance(180)
            val middle = frame()
            advance(360)
            return middle
        }
        val up = throwFrom(rule.onNodeWithText(port.song.title, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInWindow.center, -1f)
        val full = checkRow("播放")
        between(mini, up, full)
        val down = throwFrom(rule.onNode(hasContentDescription("专辑封面", substring = true))
            .fetchSemanticsNode().boundsInWindow.center, 1f)
        between(mini, down, full)
        assertEquals(mini, bounds("播放"))
        commands()
    }

    @Test fun pauseGlyphSurvivesTheLastPartOfAnUnreleasedOpeningDrag() {
        render(playing = true, realWindow = true)
        val held = pullPlayer(miniTitle(), -290, capture = "nearfull")
        val settled = frame("nearfull-rest")
        assertTrue("Held pause glyph collapsed", held.width > settled.width * .6f)
        assertTrue("Held pause glyph split", held.width < settled.width * 1.5f)
        pullPlayer(sleeveCenter(), 36, capture = "nearfull-reverse")
        checkRow("暂停")
        commands()
    }

    @Test fun windowPullKeepsVerticalSeekSafeAndWorksAfterIdle() {
        render(realWindow = true)
        val mini = bounds("播放")
        frame("pull-mini")
        pullPlayer(miniTitle(), -148, capture = "pull-up")
        val full = checkRow("播放")
        frame("pull-open")
        val seek = rule.onNodeWithContentDescription("歌曲进度").fetchSemanticsNode().boundsInRoot
        pullPlayer(seek.center, 140)
        assertEquals(full, checkRow("播放"))
        commands()
        rule.onNodeWithText("1:03").assertIsDisplayed()
        advance(PLAYER_IDLE_MS + 600L)
        // The first touch must dismiss even if the header faded on a tablet.
        pullPlayer(sleeveCenter(), 144, capture = "pull-down")
        assertEquals(mini, bounds("播放"))
        frame("pull-restored")
        commands()
    }

    @Test fun miniPullBouncesThenOpensAndMiddlePullReturnsWithoutPlayback() {
        render()
        val mini = bounds("播放")
        val start = frame().center
        val shortUp = pullPlayer(miniTitle(), -48)
        assertTrue("Mini did not follow the finger", (shortUp.center - start).getDistance() > 2f)
        assertTrue((frame().center - start).getDistance() <= 2f)
        assertEquals(mini, bounds("播放"))
        rule.onNodeWithContentDescription("收起播放页").assertDoesNotExist()
        val rising = pullPlayer(miniTitle(), -220)
        val full = checkRow("播放")
        between(mini, rising, full)
        val rest = frame().center
        val shortDown = pullPlayer(sleeveCenter(), 48)
        assertTrue("Cover pull never moved the glyph", (shortDown.center - rest).getDistance() > 2f)
        assertTrue((frame().center - rest).getDistance() <= 2f)
        assertEquals(full, checkRow("播放"))
        val falling = pullPlayer(sleeveCenter(), 220)
        between(mini, falling, full)
        assertEquals(mini, bounds("播放"))
        assertTrue((frame().center - start).getDistance() <= 2f)
        commands()
        tap("下一首")
        advance(300)
        commands("next")
    }

    @Test fun edgePullAndCancelledPullKeepBackAndCloseButtonUsable() {
        render(playing = true)
        val mini = bounds("暂停")
        open()
        advance()
        val full = checkRow("暂停")
        val screen = rule.onRoot().fetchSemanticsNode().boundsInRoot
        val inset = with(rule.density) { 10.dp.toPx() }
        val y = sleeveCenter().y
        val interrupted = pullPlayer(Offset(screen.left + inset, y), 220, cancelled = true)
        between(mini, interrupted, full)
        assertEquals(full, checkRow("暂停"))
        val edge = pullPlayer(Offset(screen.right - inset, y), 220)
        between(mini, edge, full)
        assertEquals(mini, bounds("暂停"))
        pullPlayer(miniTitle(), -220)
        assertEquals(full, checkRow("暂停"))
        tap("收起播放页")
        advance()
        assertEquals(mini, bounds("暂停"))
        pullPlayer(miniTitle(), -220)
        assertEquals(full, checkRow("暂停"))
        rule.runOnUiThread { dispatcher.onBackPressed() }
        advance()
        assertEquals(mini, bounds("暂停"))
        commands()
        tap("暂停")
        advance(300)
        commands("toggle")
    }

    private fun drag(edge: Int) {
        val start = BackEventCompat(200f, 400f, 0f, edge)
        val mid = BackEventCompat(200f, 400f, .5f, edge)
        rule.runOnUiThread { dispatcher.dispatchOnBackStarted(start) }
        advance(32)
        rule.runOnUiThread { dispatcher.dispatchOnBackProgressed(mid) }
        advance(96)
    }

    @Test fun cancelledBackRestoresPlayingThenCommittedBackReturnsOnce() {
        render(playing = true, predictive = true)
        val mini = bounds("暂停")
        open()
        advance()
        val full = checkRow("暂停")
        val oldSeek = rule.onNodeWithContentDescription("歌曲进度").fetchSemanticsNode().boundsInRoot.center
        drag(BackEventCompat.EDGE_LEFT)
        between(mini, frame(), full)
        // Neither the original button nor the visually clipped timeline may react under the overlay.
        rule.onRoot().performTouchInput { click(oldSeek); click(full.center); click(mini.center) }
        advance(48)
        commands()
        rule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        advance()
        assertEquals(full, checkRow("暂停"))
        assertTrue(full.contains(frame().center))
        commands()
        tap("暂停")
        advance(400)
        drag(BackEventCompat.EDGE_RIGHT)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        advance()
        assertEquals(mini, bounds("播放"))
        tap("下一首")
        advance(320)
        commands("toggle", "next")
    }

    @Test fun noMotionLeavesNoHiddenHitTargets() {
        render(motion = false)
        val mini = bounds("播放")
        open()
        advance(80)
        val full = checkRow("播放")
        assertTrue(full.contains(frame().center))
        tap("播放")
        advance(80)
        tap("收起播放页")
        advance(80)
        assertEquals(mini, bounds("暂停"))
        assertTrue(mini.contains(frame().center))
        tap("暂停")
        advance(80)
        commands("toggle", "toggle")
    }
}
