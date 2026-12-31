package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Playlist
import org.junit.Assert.*
import org.junit.Test

class EnglishUiTest {
    @Test fun chartCadenceIsNotFreeTextTranslation() {
        assertEquals(R.string.chart_daily, chartFrequency("每日更新"))
        assertEquals(R.string.chart_weekly, chartFrequency(" 每周更新 "))
        for (other in listOf("2030-12-30", "", "每日更新精选", "Updated daily", "每周更新 12:00"))
            assertNull(chartFrequency(other))
    }

    @Test fun coverHintUsesSentenceCase() {
        assertEquals("Album cover. Tap to show lyrics.", artworkHint("Show lyrics"))
        assertEquals("Album cover. Tap to open QQ Music.", artworkHint("Open QQ Music"))
        assertEquals("Album cover. Tap to reset tilt.", artworkHint("Reset tilt"))
    }

    @Test fun playlistCountUsesSourceNotTrackCount() {
        val a = Playlist("1", "A", "zoo", "[]")
        val b = Playlist("2", "B", "Blue", "[1,2,3]")
        val c = Playlist("3", "A", "apple", "[4]")
        val rows = listOf(a,b,c)
        assertEquals(emptyList<Playlist>(), directoryPlaylists(rows, "none", false))
        assertEquals(listOf(b), directoryPlaylists(rows, "B", false))
        assertEquals(listOf(c,a), directoryPlaylists(rows, "A", false))
        assertEquals(listOf(a,c), directoryPlaylists(rows, "A", true))
        assertEquals(listOf(c,b,a), directoryPlaylists(rows, "", false))
        assertEquals(listOf(a,b,c), rows)
    }
}
