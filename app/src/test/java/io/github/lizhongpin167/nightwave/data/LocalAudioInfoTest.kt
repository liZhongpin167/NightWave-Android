package io.github.lizhongpin167.nightwave.data

import org.junit.Assert.*
import org.junit.Test

class LocalAudioInfoTest {
    private val local = Source("phone", "phone", "LOCAL")
    private val track = Track("one", local.id, path = "content://media/external/audio/media/1",
        title = "song", duration = 240000, size = 48_894_771, format = "FLAC")

    @Test fun onlyProbeIncompleteLocalContent() {
        assertTrue(track.needsLocalInfo(local))
        assertTrue(track.copy(bitrate = 1_600_000).needsLocalInfo(local))
        assertFalse(track.copy(bitrate = 1_600_000, sampleRate = 44100).needsLocalInfo(local))
        assertFalse(track.needsLocalInfo(null))
        assertFalse(track.needsLocalInfo(local.copy(id = "other")))
        assertFalse(track.needsLocalInfo(local.copy(kind = "WEBDAV")))
        assertFalse(track.copy(path = "https://example.org/file.flac").needsLocalInfo(local))
    }

    @Test fun measuredValuesWinAndMissingFieldsAreFilled() {
        val a = AudioInfo(1_591_000, 0, 158000, 0)
        val merged = a.merge(AudioInfo(2_000_000, 44100, 0, 31_562_137))
        assertEquals("1591 kbps", merged.bitrateLabel())
        assertEquals(44100L, merged.sampleRate)
        assertEquals(158000L, merged.durationMs)
        assertEquals(31_562_137L, merged.bytes)
    }

    @Test fun estimatesAreMarkedAndWeNeverGuessSampleRate() {
        val a = AudioInfo(bytes = track.size, durationMs = track.duration)
        assertEquals("≈ 1629 kbps", a.bitrateLabel())
        assertEquals(0L, a.sampleRate)
        assertNull(a.copy(durationMs = 0).bitrateLabel())
        assertNull(a.copy(bytes = 0).bitrateLabel())
    }
}
