package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.*
import io.github.lizhongpin167.nightwave.ui.playbackFailureLabel
import org.junit.Assert.*
import org.junit.Test

class KgPlaybackTest {
    private val row = KgItem("item", "Example", "A", hash = "a".repeat(32), album = "B",
        artist = "A", artwork = "http://imge.kugou.com/{size}/test.jpg")
    private val song = requireNotNull(row.details("test"))
    @Test fun repeatedTracksKeepSelectedOccurrenceAndSkipOtherAccounts() {
        val queue = requireNotNull(kgQueue("test", listOf(row.details("other"), song, null, song), 3))
        assertEquals(1, queue.start)
        assertEquals(2, queue.rows.size)
        assertNotEquals(queue.rows[0].id, queue.rows[1].id)
        assertEquals("https://imge.kugou.com/500/test.jpg", queue.rows.last().cover)
        assertTrue(queue.rows.all { it.path.isEmpty() && it.sourceId.startsWith("kugou:") })
        assertFalse(queue.rows.first().id.contains("test"))
    }
    @Test fun unavailableSongCannotSelectItsNeighbour() {
        val denied = song.copy(access = TrackAccessInfo(playable = false))
        assertNull(kgQueue("test", listOf(denied, song), 0))
        assertNull(kgQueue("other", listOf(song), 0))
        assertNull(kgQueue("test", listOf(null, song), 0))
        assertNull(kgQueue("test", listOf(song), 1))
    }
    @Test fun nestedAlbumArtIsChecked() {
        val json = """{"status":1,"data":{"info":[{"filename":"A - B","album_audio_id":8,"image":"https://example.org/x","trans_param":{"union_cover":"//imgessl.kugou.com/{size}/a.jpg"}}]}}"""
        assertEquals("https://imgessl.kugou.com/500/a.jpg",
            parseKgPage(KgQuery(KgKind.CHART, collection = 8888),1,json).rows.single().artwork)
        assertEquals("", kgCover("https://user@imge.kugou.com/pic"))
        assertEquals("", kgCover("https://imge.kugou.com.example.org/pic"))
    }
    @Test fun onlyConfirmedResourcesForSameAccount() {
        fun result(url: String) = SourcePlaybackResource(PlaybackAddress(url, cacheIdentity = "fake"),
            "STANDARD", "mp3", accountId = "test")
        val accepted = result("https://example.kugou.com/test")
        assertTrue(kgStreamAllowed(accepted, "test"))
        assertFalse(kgStreamAllowed(accepted, "other"))
        assertFalse(kgStreamAllowed(accepted.copy(verificationPending = true), "test"))
        assertFalse(kgStreamAllowed(result("http://example.kugou.com/test"), "test"))
        assertFalse(kgStreamAllowed(result("https://kugou.com.example.org/test"), "test"))
    }
    @Test fun playbackFailureStaysInPlayer() {
        assertTrue(playbackFailureLabel(true, false, "kugou:abc").contains("酷狗音乐"))
        assertEquals("", playbackFailureLabel(false, false, "kugou:abc"))
    }
}
