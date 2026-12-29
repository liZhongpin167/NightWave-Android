package io.github.lizhongpin167.nightwave.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.Lyrics
import io.github.lizhongpin167.nightwave.data.Track
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.Locale

/** Synthetic timestamps and a local color card. No media service, provider, image request or audio. */
class LyricFocus131Test {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val dispatcher get() = rule.activity.onBackPressedDispatcher
    private val artLabel = "专辑封面，点击显示歌词"
    private val offset = 250
    private var closed = 0
    private val seeks = mutableListOf<Long>()
    private fun cue(i: Int) = "校准点 · Frame " + i.toString().padStart(2, '0')
    private val track = Track("lyric-fixture", "fixture", path = "", title = "对焦测试",
        artist = "NightWave", duration = 48000L, cover = "fixture-lyric-card",
        lyrics = (0..47).joinToString("\n") { "[00:${it.toString().padStart(2, '0')}]${cue(it)}" })
    private val port = object : PlayerPort {
        override val position = MutableStateFlow(6100L)
        override val state = MutableStateFlow(Playing(track.id, duration = track.duration, metadata = track))
        override val actions = PlayerActions(lyrics = true)
        override fun seek(value: Long) {
            seeks += value
            position.value = value
        }
        override fun toggle() { error("The lyric gesture reached play") }
        override fun next() { error("The lyric gesture reached next") }
        override fun previous() { error("The lyric gesture reached previous") }
    }

    @Before fun isolated() {
        Assume.assumeTrue(Build.VERSION.SDK_INT == 36 && Build.HARDWARE in setOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    private fun card() = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply {
        val brush = Paint(Paint.ANTI_ALIAS_FLAG)
        val canvas = Canvas(this)
        brush.shader = LinearGradient(0f, 0f, 182f, 256f, 0xffdf4768.toInt(), 0xff65265a.toInt(), Shader.TileMode.CLAMP)
        canvas.drawPaint(brush)
        brush.shader = null
        brush.color = 0xffffb18d.toInt()
        canvas.drawCircle(162f, 88f, 46f, brush)
        brush.color = 0xff452041.toInt()
        canvas.drawCircle(56f, 276f, 142f, brush)
    }

    private fun render(motion: Boolean = true, rowsOnly: Boolean = false, fromMini: Boolean = false,
                       rowText: String = track.lyrics) {
        val style = Appearance(theme = "mono_dark", motion = motion, predictiveBack = motion,
            lyricOffset = offset, lyricProgress = true)
        val art = mutableStateOf<Bitmap?>(card())
        val config = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(Language.ZH.tag)) }
        val chinese = UiLanguage(Language.ZH, Language.ZH, app.createConfigurationContext(config).resources) {}
        val lines = Lyrics.parse(rowText)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            NightWaveTheme(style, "") { _, _, _ ->
                CompositionLocalProvider(LocalLanguage provides chinese, LocalTablet provides false,
                    LocalArtworkPreview provides (track.cover to art), LocalPredictiveBack provides motion,
                    LocalNightMotion provides remember { NightMotion(motion) }) {
                    if (rowsOnly) {
                        val position by port.position.collectAsState()
                        Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(336.dp, 396.dp).testTag("focus-window")) {
                                TideLyrics(lines, position, track.duration, style, Color.Cyan, true) { port.seek(it) }
                            }
                        }
                    } else {
                        var expanded by remember { mutableStateOf(!fromMini) }
                        val state by port.state.collectAsState()
                        val close = { closed++; expanded = false }
                        PlayerStage(track.cover, expanded, style, false, true, close, art) { full, links ->
                            if (full) ExpandedPlayer(track.copy(lyrics = rowText), state, style, port, Color.Cyan, links,
                                expanded, null, null, close)
                            else Box(Modifier.fillMaxSize().background(Color(0xff132132)).safeDrawingPadding()
                                .testTag("folded"), contentAlignment = Alignment.BottomCenter) {
                                if (fromMini) MiniPlayer(track, state, port, style,
                                    remember { mutableFloatStateOf(1f) }, links, { expanded = true })
                            }
                        }
                    }
                }
            }
        }
        advance(128)
    }

    private fun advance(ms: Long = 1100) {
        rule.mainClock.advanceTimeBy(ms)
        rule.waitForIdle()
    }

    private fun tap(label: String) {
        rule.onNodeWithContentDescription(label).assertIsDisplayed().assertHasClickAction().performTouchInput { click() }
    }

    private fun row(i: Int) = rule.onNodeWithText(cue(i), useUnmergedTree = true)

    private fun awaitLine(i: Int) {
        // PlayerLyrics parses on Dispatchers.Default, outside the test clock.
        rule.waitUntil(5000) {
            rule.mainClock.advanceTimeByFrame()
            rule.onAllNodesWithText(cue(i), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        row(i).assertIsDisplayed()
    }

    private fun rowY(i: Int) = row(i).assertIsDisplayed().fetchSemanticsNode().boundsInRoot.center.y

    // Only the synthetic cover has a large red-minus-green signal. Ignore the toolbar and timeline.
    private fun frame(name: String, region: Rect? = null): Long {
        rule.waitForIdle()
        val node = if (region == null) rule.onNodeWithTag("focus-window") else rule.onRoot()
        val image = node.captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
        File(app.cacheDir, "qq104-lyrics-$name.png").outputStream().use {
            check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        if (region == null) return 0L
        val pixels = IntArray(image.width)
        var red = 0L
        for (y in region.top.toInt().coerceAtLeast(0) until region.bottom.toInt().coerceAtMost(image.height) step 3) {
            image.getPixels(pixels, 0, image.width, 0, y, image.width, 1)
            for (x in region.left.toInt().coerceAtLeast(0) until region.right.toInt().coerceAtMost(image.width) step 3) {
                val color = pixels[x]
                red += (((color shr 16) and 255) - ((color shr 8) and 255)).coerceAtLeast(0)
            }
        }
        return red
    }

    private fun dragBack(edge: Int) {
        rule.runOnUiThread { dispatcher.dispatchOnBackStarted(BackEventCompat(160f, 320f, 0f, edge)) }
        advance(32)
        rule.runOnUiThread { dispatcher.dispatchOnBackProgressed(BackEventCompat(160f, 320f, .5f, edge)) }
        advance(96)
    }

    @Test fun focusFollowsTheClockAndPredictiveBackCancelsBeforeCommittingOneLevel() {
        render()
        val bounds = rule.onNodeWithContentDescription(artLabel).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val start = frame("01-cover", bounds)
        tap(artLabel)
        advance(32)
        advance(64)
        val opening = frame("02-opening", bounds)
        advance()
        awaitLine(6)
        advance(640)
        val y = rowY(6)
        val focused = frame("03-focused", bounds)
        assertTrue("Cover signal $start -> $opening -> $focused", start > opening && opening > focused)
        assertTrue(focused < start / 10)
        rule.runOnIdle { port.position.value = 7100L }
        advance(112)
        frame("04-follow", bounds)
        advance()
        assertEquals(y, rowY(7), 4f)
        dragBack(BackEventCompat.EDGE_LEFT)
        val dragging = frame("05-back", bounds)
        assertTrue("Back preview skipped the blend: $dragging", dragging > focused && dragging < start)
        rule.runOnUiThread { dispatcher.dispatchOnBackCancelled() }
        advance()
        assertEquals(y, rowY(7), 4f)
        rule.onNodeWithContentDescription("显示封面").assertIsDisplayed()
        assertTrue(frame("06-cancelled", bounds) < start / 10)
        dragBack(BackEventCompat.EDGE_RIGHT)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        advance()
        rule.onNodeWithContentDescription(artLabel).assertIsDisplayed()
        row(7).assertDoesNotExist()
        assertTrue(frame("07-returned", bounds) > start * 9 / 10)
        rule.runOnIdle { assertEquals(0, closed); assertTrue(seeks.isEmpty()) }
        rule.runOnUiThread { dispatcher.onBackPressed() }
        advance()
        rule.onNodeWithTag("folded").assertIsDisplayed()
        rule.runOnIdle { assertEquals(1, closed) }
    }

    @Test fun reversingTheToggleMidFlightLeavesOneInteractiveFace() {
        render()
        tap("显示歌词")
        advance(80)
        tap("显示封面")
        advance()
        rule.onNodeWithContentDescription(artLabel).assertIsDisplayed()
        row(6).assertDoesNotExist()
        tap("显示歌词")
        advance()
        awaitLine(6)
        rule.onNodeWithContentDescription(artLabel).assertDoesNotExist()
        rule.runOnIdle { assertEquals(0, closed); assertTrue(seeks.isEmpty()) }
    }

    @Test fun noMotionAndTappingRowsApplyTheOffsetOnceWithoutDismissingLyrics() {
        render(motion = false)
        tap("显示歌词")
        advance(80)
        rule.onNodeWithContentDescription(artLabel).assertDoesNotExist()
        awaitLine(6)
        row(6).performTouchInput { click() }
        advance(80)
        rule.onNodeWithContentDescription("显示封面").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(listOf(6000L - offset), seeks)
            port.position.value = 0L
        }
        advance(96)
        row(0).assertIsDisplayed().performTouchInput { click() }
        advance(80)
        tap("显示封面")
        advance(80)
        rule.onNodeWithContentDescription(artLabel).assertIsDisplayed()
        row(0).assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf(6000L - offset, 0L), seeks); assertEquals(0, closed) }
    }

    @Test fun miniToLyricsAndBackKeepsOnePlayerAndOneBackStack() {
        // Optional local frame inspection. These captures only run with the isolated synthetic fixture.
        val export = InstrumentationRegistry.getArguments().getString("motionPreview") == "1"
        fun sample(section: String, count: Int) {
            if (!export) return advance()
            repeat(count) { i ->
                advance(32L)
                val image = rule.onRoot().captureToImage().asAndroidBitmap()
                File(app.cacheDir, "qq104-path-$section-$i.png").outputStream().use {
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
        }
        render(fromMini = true)
        val title = rule.onNodeWithText(track.title, useUnmergedTree = true)
        val start = title.fetchSemanticsNode().boundsInRoot
        sample("start", 1)
        title.performTouchInput { click() }
        sample("open", 26)
        tap(artLabel)
        sample("lyrics", 14)
        awaitLine(6)
        val middle = rowY(6)
        rule.runOnIdle { port.position.value = 7100L }
        sample("line", 23)
        assertEquals(middle, rowY(7), 4f)
        rule.runOnUiThread { dispatcher.onBackPressed() }
        sample("cover", 14)
        rule.onNodeWithContentDescription(artLabel).assertIsDisplayed()
        rule.runOnIdle { assertEquals(0, closed) }
        rule.runOnUiThread { dispatcher.onBackPressed() }
        sample("close", 26)
        advance()
        rule.onNodeWithTag("folded").assertIsDisplayed()
        assertEquals(start, title.fetchSemanticsNode().boundsInRoot)
        rule.runOnIdle { assertEquals(1, closed); assertTrue(seeks.isEmpty()) }
    }

    @Test fun instrumentalNoticeInTheRealPlayerHasNoReturnButton() {
        val notice = "该音乐为纯音乐请欣赏"
        render(rowText = "[00:00.00]$notice")
        val cover = rule.onNodeWithContentDescription(artLabel).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        tap(artLabel)
        advance()
        rule.waitUntil(5000) {
            rule.mainClock.advanceTimeBy(48)
            rule.onAllNodesWithText(notice, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
        }
        val label = rule.onNodeWithText(notice, useUnmergedTree = true).assertIsDisplayed()
        rule.runOnIdle { port.position.value = 19000L }
        advance(500)
        rule.onNodeWithText("回到当前歌词").assertDoesNotExist()
        label.assertIsDisplayed()
        frame("instrumental", cover)
        // Tapping the static panel returns to the cover, not to time zero.
        label.performTouchInput { click() }
        advance()
        rule.onNodeWithContentDescription(artLabel).assertIsDisplayed()
        rule.runOnIdle { assertTrue(seeks.isEmpty()) }
    }

    @Test fun oneVisibleCueIsCenteredAndCannotStartBrowsingOrSeek() {
        render(rowsOnly = true, rowText = "[00:00]\n[00:05]${cue(5)}\n[00:15]")
        advance()
        val window = rule.onNodeWithTag("focus-window")
        val middle = window.fetchSemanticsNode().boundsInRoot.center
        val label = row(5).assertIsDisplayed()
        val actual = label.fetchSemanticsNode().boundsInRoot.center
        assertEquals(middle.x, actual.x, 2f)
        assertEquals(middle.y, actual.y, 2f)
        rule.onAllNodes(hasScrollAction()).assertCountEquals(0)
        label.performTouchInput { click() }
        window.performTouchInput { swipeUp(durationMillis = 480) }
        rule.runOnIdle { port.position.value = 31100L }
        advance(420)
        rule.onNodeWithText("回到当前歌词").assertDoesNotExist()
        assertEquals(middle.y, row(5).fetchSemanticsNode().boundsInRoot.center.y, 2f)
        rule.runOnIdle { assertTrue(seeks.isEmpty()) }
    }

    @Test fun manualBrowseIgnoresPlaybackUntilTheUserResumesFocus() {
        render(rowsOnly = true)
        advance()
        val center = rowY(6)
        rule.onNode(hasScrollAction()).performTouchInput { swipeUp(durationMillis = 650) }
        advance(480)
        val resume = rule.onNodeWithText("回到当前歌词")
        resume.assertIsDisplayed()
        rule.runOnIdle { port.position.value = 31100L }
        advance(300)
        row(31).assertDoesNotExist()
        frame("08-browse")
        resume.performClick()
        advance(1800)
        resume.assertDoesNotExist()
        assertEquals(center, rowY(31), 4f)
        frame("09-resumed")
        rule.runOnIdle { assertTrue(seeks.isEmpty()) }
    }
}
