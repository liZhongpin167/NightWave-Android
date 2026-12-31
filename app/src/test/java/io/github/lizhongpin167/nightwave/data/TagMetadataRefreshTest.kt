package io.github.lizhongpin167.nightwave.data

import org.junit.Assert.*
import org.junit.Test

class TagMetadataRefreshTest {
    private val audio = Entry("content://tree/id/document/song", "song.flac", false, 9000L, 1519L)
    private val lrc = Entry("content://tree/id/document/lrc", "song.LrC", false, 50L, 1025L)
    private val tag = "[by:NightWave AI paired text v1]\nA book.\n一本书。"
    private fun listing(audioFile: Entry = audio, sidecar: Entry? = null, text: String = "", scan: Long = 1L) =
        MetadataCache.folderTrack("tree", audioFile, sidecar, text, scan)
    private fun indexed(t: Track) =
        t.copy(title = "cached", metadataKey = MetadataCache.revision(t), lyrics = t.lyrics.ifEmpty { "cached lyrics" })

    @Test fun changedDocumentDropsOldMetadataAndKeepsFolderMillis() {
        val current = indexed(listing())
        assertEquals(1519L, current.modified)
        assertEquals(9000L, current.size)
        assertFalse(MetadataCache.needsRead(MetadataCache.merge(listing(scan = 2), current)))
        listOf(audio.copy(size = 8100L), audio.copy(modified = 1520L)).forEach {
            val newRow = MetadataCache.merge(listing(it, scan = 2), current)
            assertEquals("song", newRow.title)
            assertTrue(newRow.lyrics.isEmpty())
            assertTrue(MetadataCache.needsRead(newRow))
        }
        val noTime = audio.copy(modified = 0L)
        val rescanned = MetadataCache.merge(listing(noTime, scan = 2), indexed(listing(noTime)))
        assertTrue(rescanned.lyrics.isEmpty())
        assertTrue(MetadataCache.needsRead(rescanned))
    }

    @Test fun changedSidecarAtSameTimestampAndRemovedSidecarBothInvalidateLyrics() {
        val current = indexed(listing(audio, lrc, "first"))
        val updated = MetadataCache.merge(listing(audio, lrc, "other", 2), current)
        assertEquals("other", updated.lyrics)
        assertTrue(MetadataCache.needsRead(updated))
        val removed = MetadataCache.merge(listing(scan = 2), current)
        assertEquals("", removed.lyrics)
        assertTrue(MetadataCache.needsRead(removed))
    }

    @Test fun verifiedWriteUpdatesLyricsAndVersionAndPreservesFreshUserState() {
        val expected = indexed(listing(audio, lrc, "original"))
        val latest = expected.copy(favorite = true, position = 900L, recent = 302L)
        val refreshed = MetadataCache.afterTagWrite(expected, latest, tag, 9500L, 2012L)!!
        assertEquals(tag, refreshed.lyrics)
        assertTrue(refreshed.favorite)
        assertEquals(900L, refreshed.position)
        assertEquals(302L, refreshed.recent)
        assertEquals(9500L, refreshed.size)
        assertEquals(2012L, refreshed.modified)
        assertFalse(MetadataCache.needsRead(refreshed))
        val listed = listing(audio.copy(size = 9500L, modified = 2012L), lrc, "original", 3)
        assertEquals(tag, MetadataCache.merge(listed, refreshed).lyrics)
    }

    @Test fun failedCasNeverResurrectsRowsOrOverwritesAnInterveningChange() {
        val expected = listing()
        listOf(null, expected.copy(path = "different"), expected.copy(downloadPath = "new"),
            expected.copy(lyrics = "changed"), expected.copy(lyricRevision = "changed"),
            expected.copy(size = 9001L), expected.copy(modified = 1590L)).forEach {
            assertNull(MetadataCache.afterTagWrite(expected, it, tag, 9500L, 2012L))
        }
        val pending = MetadataCache.afterTagWrite(expected, expected, tag, 9500L, 2012L)!!
        assertTrue(MetadataCache.needsRead(pending))
        val downloaded = expected.copy(downloadPath = "content://copy")
        val updated = MetadataCache.afterTagWrite(downloaded, downloaded, tag, 9500L, 2012L)!!
        assertEquals(downloaded.copy(lyrics = tag), updated)
    }
}
