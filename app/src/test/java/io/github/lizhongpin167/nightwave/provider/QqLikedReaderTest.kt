package io.github.lizhongpin167.nightwave.provider.qq

import io.github.lizhongpin167.nightwave.data.Track
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class QqLikedReaderTest {
    private val owner = "qqmusic:offline"
    private fun track(i: Int) = Track("qqmusic:s$i", owner, "s$i", "", "Fixture $i")
    private fun page(start: Int, total: Int = 1896, limit: Int = LIKED_PAGE): LikedPage {
        val end = minOf(start + limit, total)
        return LikedPage((start until end).map(::track), end - start, total.toLong(), end < total)
    }

    @Test fun pageFailureDoesNotBlockTheSecondSongOrClaimAnUnknownSongIsAbsent() = runBlocking {
        val reader = QqLikedReader()
        var rows = emptyList<Track>()
        try {
            reader.read({ if (it == 400) throw IOException("offline") else page(it) }) { rows = it }
            fail()
        } catch (_: IOException) {}
        assertEquals(400, rows.size)
        val liked = QqLikes(owner, "42", rows.mapTo(hashSetOf()) { it.remoteId }, false)
        assertEquals(true, liked.status(track(1), "42"))
        assertNull(liked.status(track(1).copy(sourceId = "other"), "42"))
        assertNull(liked.status(track(1), "another-list"))
        assertNull(liked.status(track(500), "42"))
        assertEquals(false, liked.confirmed(QqLikeChange("s1", false)).status(track(1), "42"))
        val offsets = mutableListOf<Int>()
        reader.read({ offsets.add(it); page(it) }) { rows = it }
        assertEquals(399, offsets.first()) // the last visible row verifies the join
        assertEquals((0 until 1896).map(::track), rows)
        assertEquals(false, liked.copy(ids = rows.mapTo(hashSetOf()) { it.remoteId },
            complete = true).status(track(2000), "42"))
    }

    @Test fun unreadableOrDuplicateRowsDoNotPoisonTheCacheOrHideTheTail() = runBlocking {
        for (duplicate in listOf(true, false)) {
            var shown = emptyList<Track>()
            val reader = QqLikedReader()
            val offsets = mutableListOf<Int>()
            try {
                reader.read({ from ->
                    offsets += from
                    val raw = page(from)
                    if (from != 400) raw else raw.copy(rows =
                        if (duplicate) listOf(track(9)) + raw.rows.drop(1) else raw.rows.drop(1))
                }) { shown = it }
                fail("Incomplete collection treated as complete")
            } catch (_: IOException) {}
            assertTrue(500 in offsets)
            assertEquals(1895, shown.size)
            assertEquals(track(1895), shown.last())
            assertEquals(shown.size, shown.distinctBy { it.remoteId }.size)
            offsets.clear()
            reader.read({ offsets += it; page(it) }) { shown = it }
            assertEquals(399, offsets.first())
            assertEquals(1896, shown.size)
        }
    }

    @Test fun shortPagesAdvanceByRawLengthAndIgnoreStaleEarlyEndFlag() = runBlocking {
        val offsets = mutableListOf<Int>()
        var rows = emptyList<Track>()
        QqLikedReader().read({
            offsets += it
            page(it, 232, 85).copy(more = false)
        }) { rows = it }
        assertEquals(listOf(0, 85, 170), offsets)
        assertEquals(232, rows.size)
    }

    @Test fun reorderedOrExpiredPrefixRestartsInsteadOfSplicingTwoVersions() = runBlocking {
        for (expired in listOf(false, true)) {
            var time = 1L
            val reader = QqLikedReader { time }
            try {
                reader.read({ if (it == 200) throw IOException() else page(it) }) {}
                fail()
            } catch (_: IOException) {}
            if (expired) time += 100_000L
            val offsets = mutableListOf<Int>()
            var rows = emptyList<Track>()
            reader.read({ start ->
                offsets += start
                val slice = page(start)
                slice.copy(rows = slice.rows.map { it.copy(remoteId = "new-" + it.remoteId) })
            }) { rows = it }
            assertEquals(if (expired) 0 else 199, offsets.first())
            assertTrue(0 in offsets)
            assertEquals(1896, rows.size)
            assertTrue(rows.all { it.remoteId.startsWith("new-") })
        }
    }

    @Test fun missingPagesAndUnboundedDuplicatesNeverResolveAsAnEmptyCollection() {
        val empty = LikedPage(emptyList(), 0, null, null)
        for (fault in listOf(page(0), empty, empty.copy(more = true), page(100, 125))) {
            var calls = 0
            assertThrows(IOException::class.java) {
                runBlocking { QqLikedReader().read({ if (++calls == 1) page(0) else fault }) {} }
            }
            assertEquals(2, calls)
        }
        assertThrows(IOException::class.java) { runBlocking { QqLikedReader().read({ empty }) {} } }
        assertThrows(CancellationException::class.java) {
            runBlocking { QqLikedReader().read({ throw CancellationException() }) {} }
        }
        runBlocking { QqLikedReader().read({ page(0, 0) }) { assertTrue(it.isEmpty()) } }
    }
}
