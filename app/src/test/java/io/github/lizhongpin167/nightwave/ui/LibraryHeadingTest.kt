package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryHeadingTest {
    @Test fun titleTracksTheVisibleCategoryNotTheEntryRoute() {
        val labels = mapOf("全部" to "全部歌曲", "歌单" to "我的歌单", "专辑" to "专辑",
            "歌手" to "歌手", "收藏" to "我的收藏", "最近" to "最近播放")
        for (entry in listOf("全部歌曲", "我的歌单", "歌手", "list:42")) {
            for ((category, expected) in labels) {
                assertEquals(expected, libraryHeading(entry, category))
            }
        }
    }

    @Test fun specialEntriesAndCloudSearchKeepTheirHeadings() {
        for (entry in listOf("搜索", "本机音乐", "最近添加")) {
            assertEquals(entry, libraryHeading(entry, "全部"))
            assertEquals("专辑", libraryHeading(entry, "专辑"))
            assertEquals(entry, libraryHeading(entry, null))
        }
        assertEquals("我的歌单", libraryHeading("list:42", null))
    }
}
