package io.github.lizhongpin167.nightwave.ui

import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import org.junit.Assert.assertEquals
import org.junit.Test

class LibrarySourceMenuTest {
    @Test fun tabletMenuStartsAtTheFilterNotTheSongCount() {
        val anchor = WaveMenuAnchor(20, Alignment.Start)
        val screen = IntSize(2284, 1428)
        val menu = IntSize(344, 214)
        val button = IntRect(616, 456, 772, 566)
        val rowSpace = button.copy(right = 1864)
        for (bounds in listOf(button, rowSpace)) {
            assertEquals(IntOffset(616, 566), anchor.calculatePosition(bounds, screen, LayoutDirection.Ltr, menu))
        }
        val mirrored = IntRect(1512, 456, 1668, 566)
        assertEquals(IntOffset(1324, 566), anchor.calculatePosition(mirrored, screen, LayoutDirection.Rtl, menu))
    }

    @Test fun phoneMenuRespectsEdgesAndOpensAboveWhenNeeded() {
        val anchor = WaveMenuAnchor(10, Alignment.Start)
        val screen = IntSize(360, 640)
        val menu = IntSize(230, 180)
        val left = IntRect(4, 560, 86, 608)
        val right = IntRect(274, 560, 356, 608)
        assertEquals(IntOffset(10, 380), anchor.calculatePosition(left, screen, LayoutDirection.Ltr, menu))
        assertEquals(IntOffset(120, 380), anchor.calculatePosition(right, screen, LayoutDirection.Rtl, menu))
    }

    @Test fun existingMenusRemainAlignedToTheEnd() {
        val anchor = WaveMenuAnchor(10)
        val bounds = IntRect(240, 100, 288, 148)
        val screen = IntSize(600, 800)
        val menu = IntSize(200, 140)
        assertEquals(IntOffset(88, 148), anchor.calculatePosition(bounds, screen, LayoutDirection.Ltr, menu))
        assertEquals(IntOffset(240, 148), anchor.calculatePosition(bounds, screen, LayoutDirection.Rtl, menu))
    }

    @Test fun emptyStateDoesNotRepeatStatusOrMixSearchWithScanPrompts() {
        assertEquals(EmptySourceNotice("尚未扫描"), emptySourceNotice("全部", "", "尚未扫描"))
        assertEquals(EmptySourceNotice("当前来源没有匹配的歌曲"), emptySourceNotice("全部", "test", "尚未扫描"))
        assertEquals(EmptySourceNotice("当前来源暂无此类内容"), emptySourceNotice("收藏", "", "尚未扫描"))
        val empty = "该来源暂时没有歌曲"
        for (status in listOf(null, " ", empty)) {
            assertEquals(EmptySourceNotice(empty), emptySourceNotice("全部", "", status))
        }
        assertEquals(EmptySourceNotice(empty, "扫描未完成"), emptySourceNotice("全部", "", "扫描未完成"))
    }
}
