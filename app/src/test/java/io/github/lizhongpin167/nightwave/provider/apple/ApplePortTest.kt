package io.github.lizhongpin167.nightwave.provider.apple

import io.github.lizhongpin167.nightwave.data.Track
import org.junit.Assert.*
import org.junit.Test

class ApplePortTest {
    private class Audio : AppleAudio {
        val starts = mutableListOf<String>()
        override var playing = false
        override var position = 0L
        var released = false
        override fun start(catalogId: String) { starts.add(catalogId) }
        override fun resume() { playing = true }
        override fun pause() { playing = false }
        override fun seek(ms: Long) { position = ms }
        override fun release() { released = true }
    }
    private val rows = listOf("123", "", "456").mapIndexed { index, id ->
        Track("apple:$index", "apple", id, "", "track $index", duration = 3000L)
    }
    private val engine = Audio()
    private val port = ApplePort().apply { attach(engine) }

    @Test fun connectingDoesNotStartMusicAndUnavailableTrackIsIgnored() {
        port.update()
        port.toggle()
        port.select(rows, rows[1])
        assertTrue(engine.starts.isEmpty())
        assertNull(port.state.value.metadata)
    }
    @Test fun waitsForSdkThenReflectsPauseResumeAndBoundsSeek() {
        port.select(rows, rows.first())
        port.update()
        assertFalse(port.state.value.playing)
        assertTrue(port.state.value.buffering)
        engine.playing = true
        port.update()
        assertTrue(port.state.value.playing)
        assertFalse(port.state.value.buffering)
        port.toggle()
        assertFalse(engine.playing)
        port.toggle()
        assertTrue(engine.playing)
        port.seek(4000L)
        port.update()
        assertEquals(3000L, port.position.value)
    }
    @Test fun stepsOverUploadsAndClearsOnDisconnect() {
        port.select(rows, rows.first())
        port.next()
        port.next()
        port.previous()
        assertEquals(listOf("123", "456", "123"), engine.starts)
        port.clear()
        port.toggle()
        port.next()
        assertTrue(engine.released)
        assertTrue(port.state.value.id.isEmpty())
        assertEquals(3, engine.starts.size)
    }
    @Test fun failureIsNotDisplayedAsPlayback() {
        port.select(rows, rows.last())
        port.failed()
        port.update()
        assertFalse(port.state.value.playing)
        assertTrue(port.state.value.error.isNotEmpty())
        assertFalse(port.state.value.capabilities.canToggle)
    }
}
