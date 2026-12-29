package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.data.Source
import io.github.lizhongpin167.nightwave.data.Track
import org.junit.Assert.*
import org.junit.Test

class TrackCacheLabelTest {
    private val source = Source("1", "1", "SMB")
    private val track = Track("2", source.id, path = "2", title = "2")
    private val playing = Playing(track.id)

    @Test fun onlyCurrentNativeQueueGetsACacheLabelEvenWhenPaused() {
        assertTrue(trackCacheRoute(track, playing, source, 512))
        assertFalse(trackCacheRoute(track, playing.copy(id = "3"), source, 512))
        assertFalse(trackCacheRoute(track, playing.copy(queueOwner = QueueOwner.PROVIDER), source, 512))
        assertFalse(trackCacheRoute(track, playing.copy(previewDevice = "4"), source, 512))
        assertFalse(trackCacheRoute(track, playing.copy(standbyLabel = "5"), source, 512))
    }

    @Test fun bypassRoutesDoNotExposeOldOriginalFileBytes() {
        assertFalse(trackCacheRoute(track, playing, null, 512))
        assertFalse(trackCacheRoute(track, playing, source.copy(id = "3"), 512))
        assertFalse(trackCacheRoute(track, playing, source.copy(kind = "LOCAL"), 512))
        assertFalse(trackCacheRoute(track, playing, source, 0))
        assertFalse(trackCacheRoute(track.copy(downloadPath = "content://3"), playing, source, 512))
        for (id in listOf("qqmusic:1", "js:1")) {
            assertFalse(trackCacheRoute(track.copy(sourceId = id), playing, source.copy(id = id), 512))
        }
    }

    @Test fun onlyProviderManagedSongsSkipLocalLibraryActions() {
        for (owner in listOf("qqmusic:account")) {
            assertTrue(track.copy(id = "$owner:42", sourceId = owner).providerManaged)
        }
        for (owner in listOf("local", "js:qqmusic", "qqmusic-backup", source.id)) {
            assertFalse(track.copy(sourceId = owner).providerManaged)
        }
    }

    @Test fun onlyCommittedBytesCountAndTranscodingSkipsTheRead() {
        val sonic = source.copy(kind = "SUBSONIC")
        assertNull(trackCacheMegabytes(sonic, { 128 }) { error("Transcoded stream") })
        assertNull(trackCacheMegabytes(source, { error("Not Sonic") }) { 0L })
        assertNull(trackCacheMegabytes(sonic, { 0 }) { -1L })
        assertEquals(1.5, trackCacheMegabytes(sonic, { 0 }) { 1_572_864L }!!, 0.0)
        assertTrue(trackCacheMegabytes(source, { error("Not Sonic") }) { 1L }!! in 0.0..0.05)
    }
}
