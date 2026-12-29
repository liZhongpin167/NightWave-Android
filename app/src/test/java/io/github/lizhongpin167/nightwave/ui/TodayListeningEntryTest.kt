package io.github.lizhongpin167.nightwave.ui

import androidx.compose.ui.unit.dp
import io.github.lizhongpin167.nightwave.data.ListeningCoverRow
import io.github.lizhongpin167.nightwave.data.trackId
import io.github.lizhongpin167.nightwave.playback.ListeningDay
import io.github.lizhongpin167.nightwave.playback.ListeningSong
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

class TodayListeningEntryTest {
    @Test fun aShortListenIsDifferentFromAnEmptyDay() {
        assertEquals("0:00", listeningClock(0, "<1 s"))
        assertEquals("<1 s", listeningClock(1, "<1 s"))
        assertEquals("<1 秒", listeningClock(999, "<1 秒"))
        assertEquals("0:01", listeningClock(1_000, "<1 s"))
    }

    @Test fun longerSessionsKeepHoursAndDoNotWrapOnALongDay() {
        assertEquals("9:05", listeningClock(545_999, ""))
        assertEquals("59:59", listeningClock(3_599_999, ""))
        assertEquals("1:00:00", listeningClock(3_600_000, ""))
        assertEquals("24:07:08", listeningClock(86_828_000, ""))
    }

    @Test fun coversRequireExactMediaAndSourceKeysAndAnActiveOwner() {
        val current = ListeningCoverRow("42", "qqmusic:current", "correct")
        val previous = current.copy(sourceId = "qqmusic:previous", cover = "old")
        val sameTitle = current.copy(id = "43", cover = "other")
        val blank = current.copy(id = "44", cover = " ")
        val local = current.copy(sourceId = "local", cover = "device")
        fun key(row: ListeningCoverRow) = trackId(row.sourceId, row.id)
        val keys = setOf(key(current), key(previous), key(local), key(blank))
        val result = matchingListeningCovers(keys, listOf(previous, local, sameTitle, current, blank)) {
            it != previous.sourceId
        }
        assertEquals(mapOf(key(current) to "correct", key(local) to "device"), result)
    }

    @Test fun summaryAndSharesUseTheFullDurationsBeforeFormatting() {
        val song = ListeningSong("first", "local", "Song", "Artist", 750, 2_000)
        val day = ListeningDay(LocalDate.of(2026, 1, 5), listOf(song,
            song.copy(key = "second", sourceId = "spotify", listenedMs = 250)))
        assertEquals("0:01", listeningClock(day.totalMs, "<1 s"))
        assertEquals(.75f, progressFraction(song.listenedMs, day.totalMs), .001f)
    }

    @Test fun shortLinesStackByAvailableWidthNotDeviceType() {
        assertTrue(stackListeningRows(240.dp, 1f))
        assertFalse(stackListeningRows(320.dp, 1f))
        assertTrue(stackListeningRows(320.dp, 1.4f))
        assertFalse(stackListeningRows(560.dp, 2f))
    }
}
