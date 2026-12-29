package io.github.lizhongpin167.nightwave.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Appearance
import org.junit.*
import org.junit.Assert.*
import java.io.File
import java.util.Locale

/** The real sheet content with in-memory callbacks: never touch the user's saved home order. */
class HomeEditor131Test {
    @get:Rule val rule = createComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val saved = mutableListOf<List<Slot>>()
    private var pinRequests = 0
    private val panel get() = rule.onNodeWithTag("home-editor")

    @Before fun isolated() {
        Assume.assumeTrue(Build.HARDWARE in setOf("ranchu", "goldfish") &&
            InstrumentationRegistry.getArguments().getString("qqFixture") == "isolated")
    }

    private fun frame(width: Int, height: Int, scale: Float, lang: Language, content: @Composable () -> Unit) {
        val cfg = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang.tag)) }
        val ui = UiLanguage(lang, lang, app.createConfigurationContext(cfg).resources) {}
        rule.setContent {
            NightWaveTheme(Appearance(), "") { _, _, _ ->
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    val px = minOf(2.5f, constraints.maxWidth.toFloat() / width, constraints.maxHeight.toFloat() / height)
                    CompositionLocalProvider(LocalLanguage provides ui, LocalDensity provides Density(px, scale)) {
                        Box(Modifier.size(width.dp, height.dp).testTag("home-editor")
                            .glassPanel(RoundedCornerShape(24.dp), MaterialTheme.colorScheme.surface)) {
                            content()
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
    }

    private fun render(width: Int, scale: Float = 1f, lang: Language = Language.ZH,
                       online: Boolean = true, height: Int = 740) {
        val slots = defaultHome(online).sortedByDescending { it.block == Block.RECORDS }.map {
            if (it.block == Block.RECORDS) it.copy(count = 9) else it
        }
        val pins: (() -> Unit)? = if (online) ({ pinRequests++; Unit }) else null
        frame(width, height, scale, lang) {
            HomeEditorPanel(online, slots, pins) { saved.add(it) }
        }
    }

    private fun shot(name: String) {
        val image = panel.captureToImage().asAndroidBitmap()
        try {
            File(app.cacheDir, "qq104-home-editor-$name.png").outputStream().use {
                assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { image.recycle() }
    }

    private fun button(name: String) = rule.onNodeWithContentDescription(name)
    private fun rect(name: String) = button(name).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
    private fun text(value: String) = rule.onNodeWithText(value, useUnmergedTree = true)
        .assertIsDisplayed().fetchSemanticsNode().boundsInRoot

    private fun checkRow(width: Int, title: String, minus: String, plus: String, stacked: Boolean): Rect {
        val area = panel.fetchSemanticsNode().boundsInRoot
        val dp = area.width / width
        val label = text(title)
        val left = rect(minus)
        val count = text("9")
        val right = rect(plus)
        val toggle = rect(title)
        for (target in listOf(left, right, toggle)) {
            assertTrue("Small touch target $target", minOf(target.width, target.height) >= 48f * dp - 1f)
            assertTrue(target.left >= area.left && target.right <= area.right)
        }
        assertTrue(left.right <= count.left + 1f && count.right <= right.left + 1f)
        assertEquals(left.center.y, count.center.y, 1.5f)
        assertEquals(right.center.y, count.center.y, 1.5f)
        if (stacked) {
            assertTrue(label.right < toggle.left)
            assertTrue(left.top >= label.bottom && right.top >= toggle.bottom)
        } else {
            assertTrue(label.right < left.left)
            assertTrue(toggle.left - right.right >= 11f * dp)
        }
        return right
    }

    @Test fun stableDigitsSwitchAndDoneOnGlass() {
        render(390)
        val plus = "增加收藏里的专辑"
        val toggle = "收藏里的专辑"
        val before = checkRow(390, toggle, "减少收藏里的专辑", plus, false)
        button(plus).performTouchInput { click() }
        text("10")
        assertEquals(before, rect(plus))
        shot("zh")
        button(toggle).performTouchInput { click() }
        button(toggle).assertIsOff()
        button(plus).assertIsNotEnabled()
        button("减少收藏里的专辑").assertIsNotEnabled()
        rule.onNodeWithText("完成").performClick()
        rule.runOnIdle { assertEquals(Slot(Block.RECORDS, 10, false), saved.single().first()) }
    }

    @Test fun largeEnglishLabelsStackAndQuickPlaylistsSavesTheResetOrder() {
        render(320, scale = 1.6f, lang = Language.EN)
        checkRow(320, "Albums in Favorites", "Decrease Albums in Favorites", "Increase Albums in Favorites", true)
        val reset = rule.onNodeWithText("Reset Layout").assertIsDisplayed()
        val quick = rule.onNodeWithText("Choose Quick Playlists", substring = true).assertIsDisplayed()
        val a = reset.fetchSemanticsNode().boundsInRoot
        val b = quick.fetchSemanticsNode().boundsInRoot
        assertTrue(a.right <= b.left || a.bottom <= b.top)
        shot("en-large")
        reset.performClick()
        rule.waitForIdle()
        quick.performClick()
        rule.runOnIdle {
            assertEquals(defaultHome(true), saved.single())
            assertEquals(1, pinRequests)
        }
    }

    @Test fun wideShortSheetCentersControlsAndScrollsToReset() {
        render(640, scale = 1.45f, lang = Language.EN, height = 320)
        checkRow(640, "Albums in Favorites", "Decrease Albums in Favorites", "Increase Albums in Favorites", false)
        val area = panel.fetchSemanticsNode().boundsInRoot
        val toggle = rect("Albums in Favorites")
        assertTrue(area.right - toggle.right >= area.width * 32f / 640f)
        shot("tablet")
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Reset Layout"))
        rule.onNodeWithText("Reset Layout").assertIsDisplayed().performClick()
        rule.onNodeWithText("Done").assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(defaultHome(true), saved.single()) }
    }

    @Test fun landscapeHighlightsShowAllThreeActionsAfterRail() {
        val hits = mutableListOf<String>()
        frame(1008, 220, 1.4f, Language.EN) {
            HomeHighlights(listOf(null, null, null), listOf(7, 11), 3, { hits.add(it) }) { hits.add("roam") }
        }
        val cards = listOf("NightWave Drift", "Favorites", "Recently Played").map {
            rule.onNodeWithText(it).assertIsDisplayed().assertHasClickAction()
        }
        val area = panel.fetchSemanticsNode().boundsInRoot
        val boxes = cards.map { it.fetchSemanticsNode().boundsInRoot }
        assertTrue(boxes[0].right < boxes[1].left && boxes[1].right < boxes[2].left)
        boxes.forEach { assertEquals((area.width * 328f / 1008f), it.width, 3f) }
        shot("highlights")
        cards.forEach { it.performClick() }
        rule.runOnIdle { assertEquals(listOf("roam", "我的收藏", "最近播放"), hits) }
    }

    @Test fun compactSheetSeparatesToggleAndStepper() {
        render(320, online = false)
        val toggle = rect("快捷入口")
        assertTrue(rect("增加快捷入口").top >= toggle.bottom)
        shot("compact")
    }

    @Test fun localLimitAndLongPressReorderStayIndependentOfStepper() {
        render(320, online = false)
        button("增加快捷入口").assertIsNotEnabled()
        repeat(2) { button("减少快捷入口").performTouchInput { click() } }
        button("减少快捷入口").assertIsNotEnabled()
        // Exercise the gesture independently of the PixelCopy screenshot path.
        val grip = rule.onNodeWithContentDescription("长按调整快捷入口", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        val start = grip.center - panel.fetchSemanticsNode().boundsInRoot.topLeft
        val distance = rect("我的歌单").center.y - rect("快捷入口").center.y
        val surface = panel
        rule.mainClock.autoAdvance = false
        try {
            surface.performTouchInput { down(start) }
            try {
                rule.mainClock.advanceTimeBy(700)
                surface.performTouchInput { advanceEventTime(700); moveTo(start + Offset(0f, distance * .82f)) }
                // DragGrip checks neighbours once per frame; do not wait for idle while held.
                rule.mainClock.advanceTimeBy(460)
                surface.performTouchInput { up() }
            } catch (failure: Throwable) {
                runCatching { surface.performTouchInput { cancel() } }
                throw failure
            }
        } finally { rule.mainClock.autoAdvance = true }
        rule.waitForIdle()
        rule.onNodeWithText("完成").performClick()
        rule.runOnIdle {
            assertEquals(Block.LISTS, saved.single()[0].block)
            assertEquals(Slot(Block.HERO, 1), saved.single()[1])
            assertEquals(defaultHome(false).drop(2), saved.single().drop(2))
        }
    }
}
