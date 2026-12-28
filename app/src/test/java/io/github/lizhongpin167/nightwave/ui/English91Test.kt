package io.github.lizhongpin167.nightwave.ui

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class English91Test {
    private val all = JsonParser.parseString(File("src/main/res/raw/interface_en.json").readText())
        .asJsonObject.entrySet().associate { it.key to it.value.asString }
    private val copy = InterfaceEnglish(all)

    @Test fun offlineCatalogHasEnglishValuesAndMatchingArguments() {
        val param=Regex("%[1-3]")
        all.forEach { (key,value) ->
            assertFalse(key,value.any { it in '一'..'鿿' })
            assertEquals(key,param.findAll(key).map{it.value}.toSet(),param.findAll(value).map{it.value}.toSet())
        }
    }
    @Test fun nasAndLibraryProgress() {
        assertEquals("Access your private library",copy.render("访问您的私人音乐库"))
        assertEquals("575 found · 575 read · 0 failed",copy.render("已发现 575 首 · 已读取 575 首 · 失败 0 首"))
        assertEquals("Indexing · 512 found",copy.render("正在索引 · 已发现 512 首"))
        assertEquals("Remove 家里的 NAS?",copy.render("移除 家里的 NAS？"))
    }
    @Test fun savedScanReportFromMetadataWorker() {
        assertEquals("Scan complete\n9 found · 9 read · 0 failed",
            copy.render("读取完成\n已发现 9 首 · 已读取 9 首 · 失败 0 首"))
        assertEquals("Reading track details\n575 found · 17 read · 1 failed · 3 missing tags or artwork",
            copy.render("正在读取曲目信息\n已发现 575 首 · 已读取 17 首 · 失败 1 首 · 3 首缺标签或封面"))
    }
    @Test fun spotifyPanels() {
        assertEquals("Connect Spotify",copy.render("连接 Spotify"))
        assertEquals("Connected · 17 liked songs · 8 playlists",copy.render("已连接 · 收藏 17 首 · 歌单 8 个"))
        assertEquals("我的自定义来源",copy.render("我的自定义来源"))
    }
    @Test fun compoundStatusesUseTheSameWordsAsStandaloneLabels() {
        assertEquals("Current source · Sign in for your playlists and favorites",
            copy.render("当前音源 · 连接账号，收听歌单与收藏"))
        assertEquals("Queue · 7", copy.render("播放队列 · 7"))
        assertEquals("9 tracks · Scan complete", copy.render("9 首 · 读取完成"))
    }

    @Test fun nestedLabelsDoNotDependOnEnglishWordOrder() {
        val changed = InterfaceEnglish(mapOf("%1 首 · %2" to "%2: %1 songs", "读取完成" to "Done"))
        assertEquals("Done: 9 songs", changed.render("9 首 · 读取完成"))
    }

    @Test fun sliderAndStarUseTheSameAxis() {
        for(width in listOf(320f,363f,476f,780f)) {
            val track=minOf(340f,width)-52f
            for(pos in listOf(0f,.39f,.83f,1f))
                assertEquals((width-track)/2f+track*pos,scrubLightX(width,340f,26f,pos),.001f)
        }
    }
}
