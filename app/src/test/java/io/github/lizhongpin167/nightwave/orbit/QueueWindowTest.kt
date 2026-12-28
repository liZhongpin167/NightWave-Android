package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class QueueWindowTest {
    private fun row(i: Int) = Row("song $i", "", "spotify:track:" + i.toString().padStart(22, '0'), duration = 90000)
    private fun song(i: Int, pos: Int = 100) = Now("engine", row(i), true, pos)

    @Test fun duplicateSelectionUsesTheActualOccurrence() {
        val rows = listOf(row(0), row(1).copy(uri = null), row(1), row(0), row(0), row(2))
        val queue = OrbitQueue(rows, 3)
        assertEquals(2, queue.index)
        assertEquals(listOf(0, 1, 0, 0, 2).map(::row), queue.rows)
        assertEquals(3, queue.stepIndex(song(0), true))
        assertEquals(1, queue.stepIndex(song(0), false))
        val payload = queueBody(song(0), song(0), queue.rows, false, queue.index)
        val sent = JsonParser.parseString(payload).asJsonObject.getAsJsonArray("uris").map { it.asString }
        assertEquals(listOf(row(0).uri, row(0).uri, row(2).uri), sent)
        assertEquals(3, queue.observe(song(0, 88000), song(0)).index)
        assertEquals(2, queue.observe(song(0, 5000), song(0)).index)
        assertEquals(2, queue.observe(song(0, 88000), song(0).copy(repeat = "track")).index)
        assertTrue(OrbitQueue(rows, 1).window().isEmpty())
        assertTrue(OrbitQueue(rows, -1).window().isEmpty())
        assertTrue(OrbitQueue(emptyList()).window().isEmpty())
    }

    @Test fun foreignAndUnrelatedTracksNeverAcquireOwnership() {
        val device = song(0).copy(phone = "desktop")
        val q = OrbitQueue(List(100, ::row)).observe(null, song(0))
        assertFalse(q.cursor(device).valid)
        assertNull(q.stepIndex(device, true))
        assertFalse(q.observe(song(0), device).cursor(device).valid)
        assertFalse(q.observe(song(0), song(1)).cursor(song(1)).valid)
        assertFalse(q.observe(song(0, 88000), song(77)).cursor(song(77)).valid)
    }

    // Simulate the renderer consuming the exact requested windows, not the entire backing list.
    private fun walk(size: Int, start: Int, loop: Boolean) {
        fun at(i: Int, pos: Int) = song(i, pos).copy(repeat = if (loop) "context" else "off")
        var q = OrbitQueue(List(size, ::row), start).observe(null, at(start, 100))
        var submitted = q.window(loop)
        var offset = 0
        repeat(if (loop) size * 2 else size - start) { n ->
            val index = (n + start) % size
            val now = at(index, 100)
            if (n > 0) q = q.observe(at(Math.floorMod(index - 1, size), 89000), now)
            assertEquals(index, q.cursor(now).index)
            assertEquals(now.row.uri, submitted[offset])
            if (q.needsRefill(now)) {
                assertFalse(q.needsRefill(now.copy(playing = false)))
                assertFalse(q.needsRefill(now.copy(shuffle = true)))
                assertFalse(q.needsRefill(now.copy(repeat = "track")))
                assertFalse(q.needsRefill(now.copy(phone = "desktop")))
                assertFalse(q.needsRefill(now.copy(pos = 89900)))
                q = q.at(index)
                val payload = JsonParser.parseString(queueBody(now, now, q.rows, false, index)).asJsonObject
                assertEquals(now.pos, payload["position_ms"].asInt)
                submitted = payload.getAsJsonArray("uris").map { it.asString }
                assertEquals(q.window(loop), submitted)
                assertEquals(now.row.uri, submitted.first())
                assertTrue(submitted.size <= 50)
                assertFalse(q.needsRefill(now))
                offset = 0
            }
            offset++
            if (loop && offset == submitted.size) offset = 0
        }
        if (!loop) assertEquals(submitted.size, offset)
    }

    @Test fun linearWindowChainReachesEveryEntry() {
        for (size in listOf(1, 49, 50, 51, 249, 746)) walk(size, 0, false)
        walk(746, 692, false)
    }

    @Test fun contextWindowChainRotatesWithoutDroppingTheHead() {
        for (size in listOf(13, 50, 51, 249, 746)) walk(size, size - 2, true)
    }

    @Test fun shufflePreservesChosenHeadAndAllCopies() {
        val tracks = List(249, ::row) + row(15)
        val shuffled = OrbitQueue(tracks, 212).shuffled()
        assertEquals(row(212), shuffled.rows.first())
        assertEquals(tracks.groupingBy { it }.eachCount(), shuffled.rows.groupingBy { it }.eachCount())
        assertEquals(50, shuffled.window().size)
    }
}
