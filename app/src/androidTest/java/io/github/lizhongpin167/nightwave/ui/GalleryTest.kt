package io.github.lizhongpin167.nightwave.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.*
import io.github.lizhongpin167.nightwave.data.Playlist
import io.github.lizhongpin167.nightwave.data.Track
import java.util.Locale
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Exercise the real layout with synthetic local rows, no account or network. */
class GalleryTest {
    @get:Rule val rule = createComposeRule()

    private fun phone(width: Int = 320, content: @Composable () -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(context.resources.configuration).apply { setLocale(Locale.SIMPLIFIED_CHINESE) }
        val language = UiLanguage(Language.ZH, Language.ZH, context.createConfigurationContext(config).resources) {}
        rule.setContent {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val density = minOf(constraints.maxWidth / width.toFloat(), constraints.maxHeight / 420f)
                CompositionLocalProvider(
                    LocalDensity provides Density(density, 1.25f), LocalLanguage provides language,
                    LocalPageWidth provides width, LocalNightMotion provides NightMotion(false)
                ) {
                    MaterialTheme {
                        Column(Modifier.width(width.dp).testTag("pane")) { content() }
                    }
                }
            }
        }
    }

    @Test fun providerLeftSwipeQueuesJustOnceAndRejectsOtherDirections() {
        var queued = 0
        phone {
            QueueSwipe(true, null, { queued++ }, leftNextId = "fixture") {
                Box(Modifier.fillMaxWidth().height(124.dp).testTag("song-row"))
            }
        }
        val row = rule.onNodeWithTag("song-row")
        row.performTouchInput { swipeRight() }
        row.performTouchInput { swipeUp() }
        row.performTouchInput { click() }
        row.performTouchInput { swipe(center, center.copy(x = center.x * .9f)) }
        row.performTouchInput { down(centerRight); moveTo(centerLeft); cancel() }
        rule.runOnIdle { assertEquals(0, queued) }
        row.performTouchInput { swipeLeft() }
        rule.runOnIdle { assertEquals(1, queued) }
    }

    @Test fun likedCoverIsLargeSquareAndTheNextCollectionCanBeReached() {
        val opened = mutableListOf<Int>()
        val names = listOf("我喜欢", "慢慢收藏的旅行音乐", "一段很长很长的歌单标题用来测试窄屏布局")
        phone {
            GalleryShelf(names.size, { "list-$it" }) { index ->
                GalleryCover(names[index], "${index + 1} 首", index == 0,
                    artwork = { Box(it.testTag("art-$index")) }) { opened.add(index) }
            }
        }
        val pane = rule.onNodeWithTag("pane").fetchSemanticsNode().boundsInRoot
        fun cover(i: Int) = rule.onNodeWithTag("art-$i", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val first = cover(0)
        assertEquals(first.width, first.height, 1f)
        assertTrue(first.width >= pane.width * .75f)
        assertTrue(cover(1).left > first.right && cover(1).left < pane.right)
        rule.onNode(hasText(names.first()) and hasText("1 首")).performTouchInput { click() }
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(2)
        val last = cover(2)
        assertEquals(first.width, last.width, 1f)
        val title = rule.onNodeWithText(names.last(), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val count = rule.onNodeWithText("3 首", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(title.top >= last.top && title.bottom <= count.top && count.bottom <= last.bottom)
        rule.onNodeWithText(names.last()).performTouchInput { click() }
        rule.runOnIdle { assertEquals(listOf(0, 2), opened) }
    }

    @Test fun remountStartsAtTappedCardWithoutFirstCardFlash() {
        val visible = androidx.compose.runtime.mutableStateOf(true)
        val frames = mutableListOf<Int>()
        phone(360) {
            val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
            CompositionLocalProvider(LocalGalleryScroll provides scroll) {
                if (visible.value) {
                    GalleryShelf(6, { "list-$it" }) { i ->
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).testTag("shelf-$i"))
                    }
                    androidx.compose.runtime.DisposableEffect(Unit) {
                        frames.add(scroll.firstVisibleItemIndex)
                        onDispose { }
                    }
                }
            }
        }
        val left = rule.onNodeWithTag("pane").fetchSemanticsNode().boundsInRoot.left
        for (index in 1..3) {
            rule.onNode(hasScrollToIndexAction()).performScrollToIndex(index)
            rule.runOnIdle { visible.value = false }
            rule.waitForIdle()
            rule.runOnIdle { visible.value = true }
            val bounds = rule.onNodeWithTag("shelf-$index").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            assertEquals(left, bounds.left, 1f)
            assertEquals(index, frames.last())
        }
    }

    @Test fun onDeviceFavoritesAndPlaylistsOpenDistinctRoutes() {
        val routes = mutableListOf<String>()
        val song = Track("one", "local", path = "", title = "Demo", favorite = true)
        val list = Playlist("mix", "local", "本机精选", """["missing","one"]""")
        phone(360) {
            LocalGallery(listOf(song), listOf(list), 1) { routes.add(it) }
        }
        rule.onNodeWithText("我喜欢").assertIsDisplayed().performClick()
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        rule.onNodeWithText(list.name).assertIsDisplayed().performClick()
        rule.runOnIdle { assertEquals(listOf("我的收藏", "list:mix"), routes) }
    }

    @Test fun songShelfKeepsThreeRowsTogetherAndScrollsToPartialLastColumn() {
        val groups = (1..10).chunked(3)
        phone {
            HomeSongShelf(groups.size, { groups[it].first().toString() }) { column ->
                Column {
                    groups[column].forEach { song ->
                        Box(Modifier.fillMaxWidth().height(54.dp).testTag("song-$song"))
                    }
                }
            }
        }
        fun row(index: Int) = rule.onNodeWithTag("song-$index").assertIsDisplayed()
            .fetchSemanticsNode().boundsInRoot
        val pane = rule.onNodeWithTag("pane").fetchSemanticsNode().boundsInRoot
        val first = row(1)
        assertEquals(pane.left, first.left, 1f)
        assertEquals(first.bottom, row(2).top, 1f)
        assertEquals(row(2).bottom, row(3).top, 1f)
        assertTrue(row(4).left > first.right && row(4).left < pane.right)
        assertEquals(first.top, row(4).top, 1f)
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        assertEquals(pane.left, row(4).left, 1f)
        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(groups.lastIndex)
        assertEquals(first.width, row(10).width, 1f)
        assertEquals(first.top, row(10).top, 1f)
        rule.onNodeWithTag("song-1").assertIsNotDisplayed()
    }

    @Test fun singleSongColumnUsesBothPageEdges() {
        phone {
            HomeSongShelf(1) { Box(Modifier.fillMaxWidth().height(54.dp).testTag("only")) }
        }
        val pane = rule.onNodeWithTag("pane").fetchSemanticsNode().boundsInRoot
        val only = rule.onNodeWithTag("only").fetchSemanticsNode().boundsInRoot
        assertEquals(pane.left, only.left, 1f)
        assertEquals(pane.right, only.right, 1f)
    }

    @Test fun narrowShortcutsHaveIndependentTouchTargets() {
        val titles = listOf("夜晚喜欢听的音乐 · 很长很长的标题", "Daily Discoveries")
        val opened = mutableListOf<String>()
        phone {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                titles.forEach { title ->
                    GalleryShortcut(title, Modifier.weight(1f), artwork = {}) { opened.add(title) }
                }
            }
        }
        val (left, right) = titles.map { title ->
            val tile = rule.onNodeWithText(title).assertIsDisplayed().assertHasClickAction()
            tile.performTouchInput { click() }
            tile.fetchSemanticsNode().boundsInRoot
        }
        assertEquals(left.width, right.width, 1f)
        assertTrue(left.right < right.left)
        rule.runOnIdle { assertEquals(titles, opened) }
    }

    @Test fun largeAvatarAndLongNameLeaveRoomForActions() {
        val name = "NightWave Listener · 创作歌单"
        phone(360) {
            Row(Modifier.fillMaxWidth()) {
                HomeIdentity(name, null, true, Modifier.weight(1f), owner = "local")
                Spacer(Modifier.size(96.dp, 48.dp).testTag("actions"))
            }
        }
        val pane = rule.onNodeWithTag("pane").fetchSemanticsNode().boundsInRoot
        val avatar = rule.onNodeWithContentDescription("头像").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val actions = rule.onNodeWithTag("actions").fetchSemanticsNode().boundsInRoot
        assertEquals(pane.width * 64f / 360f, avatar.width, 1f)
        assertEquals(avatar.width, avatar.height, 1f)
        val nickname = rule.onNodeWithText(name, substring = true).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val prompt = rule.onNodeWithText("今天想听点什么？").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(avatar.right <= nickname.left && nickname.right <= actions.left)
        assertTrue(nickname.bottom <= prompt.top && prompt.right <= actions.left)
    }
}
