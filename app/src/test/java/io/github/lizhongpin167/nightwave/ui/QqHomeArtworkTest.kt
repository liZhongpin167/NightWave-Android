package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.provider.qq.QqBrowseCache
import io.github.lizhongpin167.nightwave.provider.qq.QqKind
import io.github.lizhongpin167.nightwave.provider.qq.QqResult
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

/** Synthetic metadata only: no image loader, QQ session or HTTP transport. */
class QqHomeArtworkTest {
    private val day = LocalDate.of(2026, 12, 25)
    private val owner = "qqmusic:one"
    private val cache = QqBrowseCache()
    private fun song(id: String, account: String = owner, art: String = "https://example.invalid/$id.jpg") =
        Track(id, account, path = "", title = id, cover = art)
    private fun page(vararg songs: Track) = QqBrowseCache.Page(1, QqResult(tracks = songs.toList()))

    @Test fun usesOnlyTheMatchingAccountAndSection() = runBlocking {
        cache[QqKind.DAILY, ""] = page(song("daily"), song("other", "qqmusic:two"),
            song("missing", art = ""), song("local", art = "file:///bad"))
        cache[QqKind.NEW_SONGS, ""] = page(song("unrelated"))
        val art = QqHomeArtwork(owner, cache) { fail("Unexpected read"); QqResult() }
        art.prepare(day, readMissing = false)
        assertEquals(song("daily").cover, art.daily.cover)
        assertNull(art.radio.cover)
        cache[QqKind.RADIO, ""] = page(song("station"))
        art.prepare(day)
        assertEquals(song("station").cover, art.radio.cover)
        val other = QqHomeArtwork("qqmusic:two", cache) { fail("Unexpected read"); QqResult() }
        other.prepare(day)
        assertEquals(song("other").cover, other.daily.cover)
        assertNull(other.radio.cover)
    }

    @Test fun repeatedVisitsShareOnePreviewButNeverSeedRadioPlayback() = runBlocking {
        val reads = mutableListOf<QqKind>()
        val art = QqHomeArtwork(owner, cache) { kind ->
            reads += kind
            yield()
            QqResult(tracks = listOf(song(kind.name + "1"), song(kind.name + "2")))
        }
        val first = launch { art.prepare(day) }
        art.prepare(day)
        first.join()
        val daily = art.daily.cover
        val radio = art.radio.cover
        assertTrue(daily != null && daily in listOf(song("DAILY1").cover, song("DAILY2").cover))
        assertTrue(radio != null && radio in listOf(song("RADIO1").cover, song("RADIO2").cover))
        repeat(5) {
            art.prepare(day)
            assertEquals(daily, art.daily.cover)
            assertEquals(radio, art.radio.cover)
        }
        assertEquals(1, reads.count { it == QqKind.DAILY })
        assertEquals(1, reads.count { it == QqKind.RADIO })
        assertEquals(2, cache[QqKind.DAILY, ""]?.rows?.tracks?.size)
        assertNull(cache[QqKind.RADIO, ""])
    }

    @Test fun failuresStayLocalUntilExplicitRetry() = runBlocking {
        var dailyReads = 0
        val art = QqHomeArtwork(owner, cache) { kind ->
            if (kind == QqKind.DAILY && ++dailyReads == 1) throw IOException("offline")
            QqResult(tracks = listOf(song(kind.name)))
        }
        art.prepare(day)
        assertNull(art.daily.cover)
        assertEquals(song("RADIO").cover, art.radio.cover)
        art.radio.onError(song("RADIO").cover)
        art.prepare(day)
        assertNull(art.radio.cover)
        assertEquals(1, dailyReads)
        art.retryMissing()
        art.prepare(day)
        assertEquals(song("DAILY").cover, art.daily.cover)
        assertEquals(song("RADIO").cover, art.radio.cover)
    }

    @Test fun aDetailPageArrivingDuringThePreviewWins() = runBlocking {
        val actual = page(song("live"))
        val art = QqHomeArtwork(owner, cache) { kind ->
            cache[kind, ""] = actual
            QqResult(tracks = listOf(song("outdated")))
        }
        art.prepare(day)
        assertSame(actual, cache[QqKind.DAILY, ""])
        assertSame(actual, cache[QqKind.RADIO, ""])
        assertEquals(song("live").cover, art.daily.cover)
        assertEquals(song("live").cover, art.radio.cover)
    }
}
