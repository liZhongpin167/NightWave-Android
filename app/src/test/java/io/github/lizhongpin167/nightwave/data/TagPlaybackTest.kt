package io.github.lizhongpin167.nightwave.data

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class TagPlaybackTest {
    private val writes = mutableListOf<String>()
    private val player = TagPlayback<String> { writes.add(it) }

    private fun start() {
        player.select("a", natural = false, playing = true)
        player.offer("a", "original")
        player.offer("a", "latest")
        player.offer("other", "stale")
        assertTrue(writes.isEmpty())
    }

    @Test fun renderPauseSeekAndManualSkipDoNotWrite() {
        start()
        player.started("a")
        player.select("b", natural = false, playing = true)
        player.ended("a")
        player.ended("b")
        assertTrue(writes.isEmpty())
    }

    @Test fun replayAndPreloadedButUnplayedTracksAreNotAnEnd() {
        player.select("a", false, false)
        player.offer("a","queued")
        player.ended("a")
        start()
        player.seekToEnd("a")
        player.ended("a")
        start()
        player.clear()
        player.ended("a")
        assertTrue(writes.isEmpty())
    }

    @Test fun automaticAdvanceOrFinalEofWritesOnce() {
        start()
        player.select("b", natural = true, playing = true)
        assertEquals(listOf("latest"), writes)
        assertFalse(player.owns("a"))
        player.offer("b", "second")
        player.ended("b")
        player.ended("b")
        assertEquals(listOf("latest", "second"), writes)
        assertFalse(player.owns("b"))
        player.started("b")
        assertTrue(player.owns("b"))
    }

    @Test fun repeatedSongIsNotModifiedBetweenPasses() {
        start()
        player.select("a", true, true)
        assertTrue(writes.isEmpty())
        player.select("b", true, true)
        assertEquals(listOf("latest"), writes)
    }

    @Test fun lateTranslationCanBeAcceptedOnceOnlyAfterActualEof() {
        player.select("a",false,true)
        player.ended("a")
        player.offer("a","late")
        player.offer("a","duplicate")
        player.select("b",false,true)
        player.offer("a","stale")
        player.seekToEnd("b")
        player.ended("b")
        player.offer("b","seek")
        assertEquals(listOf("late"),writes)
    }

    @Test fun fadeMustCompleteAndReleaseTheOldDecoder() {
        start()
        player.select("b", true, true, crossfade = true)
        assertTrue(writes.isEmpty())
        player.releaseFade(false)
        assertTrue(writes.isEmpty())
        start()
        player.select("b", true, true, crossfade = true)
        assertTrue(writes.isEmpty())
        player.releaseFade(true)
        player.releaseFade(true)
        assertEquals(listOf("latest"), writes)
    }

    @Test fun simultaneousReadersBlockWriterAndWriterDoesNotBlockOtherTracks() {
        val gate = TagFileGate()
        val first = gate.read("file")
        val preload = gate.read("file")
        assertNull(gate.tryWrite("file"))
        first.close()
        assertNull(gate.tryWrite("file"))
        preload.close()
        val lease = checkNotNull(gate.tryWrite("file"))
        val pool = Executors.newSingleThreadExecutor()
        val attempt = CountDownLatch(1)
        try {
            gate.read("unrelated").close()
            val reader = pool.submit<AutoCloseable> { attempt.countDown(); gate.read("file") }
            assertTrue(attempt.await(2, TimeUnit.SECONDS))
            assertFalse(reader.isDone)
            assertNull(gate.tryWrite("file"))
            lease.close()
            reader.get(2, TimeUnit.SECONDS).close()
            assertFalse(gate.reading("file"))
        } finally { lease.close(); pool.shutdownNow() }
    }
}
