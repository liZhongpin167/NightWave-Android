package io.github.lizhongpin167.nightwave.playback

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import io.github.lizhongpin167.nightwave.data.LibraryVersion
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.ui.playbackFailureLabel
import org.junit.Assert.*
import org.junit.Test

class PlaybackFailureTest {
    private fun next(
        rows: List<String>, at: Int, failed: Set<String>, repeat: Int = Player.REPEAT_MODE_OFF,
        shuffle: List<Int>? = null
    ): Int? = nextAfterFailure(at, rows.size, repeat, shuffle != null, failed, { index, mode, shuffled ->
        val order = if (shuffled) requireNotNull(shuffle) else rows.indices.toList()
        when (mode) {
            Player.REPEAT_MODE_ONE -> index
            Player.REPEAT_MODE_ALL -> order[(order.indexOf(index) + 1) % order.size]
            else -> order.getOrNull(order.indexOf(index) + 1) ?: -1
        }
    }, rows::get)

    @Test fun consecutiveFailuresSkipDuplicatesButKeepTheQueueIntact() {
        val rows = listOf("a", "b", "a", "c")
        assertEquals(1, next(rows, 0, setOf("a")))
        assertEquals(3, next(rows, 1, setOf("a", "b")))
        assertEquals(listOf("a", "b", "a", "c"), rows)
    }

    @Test fun noAutomaticWrapAtEndOrOnSingleRepeat() {
        val rows = listOf("a", "b")
        assertNull(next(rows, 1, setOf("b")))
        assertEquals(1, next(rows, 0, setOf("a"), Player.REPEAT_MODE_ONE))
        assertNull(next(rows, 1, setOf("b"), Player.REPEAT_MODE_ONE))
        assertNull(next(emptyList(), -1, emptySet()))
        assertNull(next(listOf("a"), 0, setOf("a"), Player.REPEAT_MODE_ALL))
    }

    @Test fun shuffleUsesActualOrderAndRepeatAllStopsAfterOneFailedPass() {
        val rows = listOf("a", "b", "c", "d")
        val shuffle = listOf(1, 3, 0, 2)
        val tried = mutableSetOf<String>()
        var at = 3
        for (expected in listOf(0, 2, 1)) {
            tried.add(rows[at])
            at = requireNotNull(next(rows, at, tried, Player.REPEAT_MODE_ALL, shuffle))
            assertEquals(expected, at)
        }
        tried.add(rows[at])
        assertNull(next(rows, at, tried, Player.REPEAT_MODE_ALL, shuffle))
        assertNull(next(rows, 2, setOf("c"), Player.REPEAT_MODE_OFF, shuffle))
    }

    @Test fun boundedEvenIfTimelineReturnsACycleWithoutTheCurrentItem() {
        var count = 0
        assertNull(nextAfterFailure(0, 3, Player.REPEAT_MODE_ALL, false, setOf("x"),
            { i, _, _ -> count++; if (i == 1) 2 else 1 }) { "x" })
        assertEquals(2, count)
    }

    @Test fun skipSourceAndCodecFailuresNotDeviceOrInternalErrors() {
        assertTrue(trackFailure(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, false))
        assertTrue(trackFailure(PlaybackException.ERROR_CODE_UNSPECIFIED, true))
        assertTrue(trackFailure(PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, false))
        assertTrue(trackFailure(PlaybackException.ERROR_CODE_DECODING_FAILED, false))
        assertFalse(trackFailure(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED, false))
        assertFalse(trackFailure(PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK, false))
    }

    @Test fun pluginKeepsOfflinePreferenceArtistAndDurationChecksAndNeverReusesABadMatch() {
        val song = Track("id", "js:source", path = "", title = "Été", artist = "Singer", duration = 120_000)
        val nas = LibraryVersion("nas", "ÉTÉ", "singer", 0, false)
        val local = nas.copy(id = "local", duration = 122_999, offline = true)
        val versions = listOf(nas, local.copy(id = "wrong", artist = "Other"),
            local.copy(id = "long", duration = 123_000), local)
        assertEquals("local", song.libraryAlternative(versions, emptySet()))
        assertEquals("nas", song.libraryAlternative(versions, setOf("local")))
        assertNull(song.libraryAlternative(versions, setOf("local", "nas")))
        assertNull(song.copy(artist = "").libraryAlternative(versions, emptySet()))
        assertNull(song.copy(sourceId = "qqmusic:account").libraryAlternative(versions, emptySet()))
    }

    @Test fun intermediateFailuresAreSilentAndOnlyTheFinalTrackHasAnInlineError() {
        assertEquals("", playbackFailureLabel(true, true, "qqmusic:account"))
        assertEquals("", playbackFailureLabel(false, false, "local"))
        assertTrue(playbackFailureLabel(true, false, "qqmusic:account").contains("QQ 音乐"))
        assertTrue(playbackFailureLabel(true, false, "local").contains("音频无法读取"))
    }
}
