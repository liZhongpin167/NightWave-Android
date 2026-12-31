package io.github.lizhongpin167.nightwave.lyrics

import io.github.lizhongpin167.nightwave.data.Source
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.data.trackId
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LocalLyricImportsTest {
    @get:Rule val temp = TemporaryFolder()
    private val source = Source("local", "Fixture", "LOCAL")
    private fun track(path: String, src: Source = source) =
        Track(trackId(src.id, path), src.id, path = path, title = "same title", artist = "same artist",
            size = 8192, modified = 333)
    private val a = track("content://media/external/audio/media/7")
    private val b = track("content://media/external/audio/media/8")
    private fun doc(text: String) = validatedDocument(text.byteInputStream())

    @Test fun playbackAfterRelaunchKeepsBothTracksAndTimestampsWithoutThePickerFile() {
        val root = temp.newFolder()
        val store = LocalLyricImports(root)
        val lrc = doc("[00:00.55]test A\n[00:12.40]test B")
        val txt = validatedDocument("UTF16 sample".toByteArray(Charsets.UTF_16).inputStream())
        val keyA = localImportKey(a, source)!!
        val keyB = localImportKey(b, source)!!
        store.save(keyA, lrc)
        store.save(keyB, txt)
        val reopened = LocalLyricImports(root)
        val rescan = a.copy(scan = 42, metadataKey = "changed", title = "renamed", duration = 9000L)
        val loaded = reopened.read(localImportKey(rescan, source)!!)
        assertEquals(lrc.found, loaded)
        assertEquals(listOf(550L, 12400L), loaded!!.lines.map { it.time })
        assertEquals(txt.found, reopened.read(keyB))
        assertEquals(2, root.listFiles()!!.size)
        assertTrue(root.listFiles()!!.all { it.name.matches(Regex("[a-f0-9]{64}[.]lyric")) })
        reopened.remove(keyA)
        assertNull(LocalLyricImports(root).read(keyA))
        assertEquals(txt.found, LocalLyricImports(root).read(keyB))
    }

    @Test fun onlyRealLocalRowsAndAuthorizedFoldersGetDurableKeys() {
        val folder = Source("folderABC", "folder", "LOCAL", root = "content://tree/1")
        val row = track("content://tree/1/document/a", folder)
        assertNotNull(localImportKey(row, folder))
        assertNotEquals(row.id, localImportKey(row, folder))
        assertNull(localImportKey(row, source))
        assertNull(localImportKey(row.copy(id = a.id), folder))
        assertNull(localImportKey(a, null))
        assertNull(localImportKey(a, source.copy(kind = "WEBDAV")))
        assertNull(localImportKey(track("https://example.invalid/music"), source))
        assertNull(localImportKey(a.copy(sourceId = "spotify"), source))
    }

    @Test fun sameUriReplacementOrUnversionedRescanCannotReadPreviousImport() {
        val store = LocalLyricImports(temp.newFolder())
        fun key(row: Track) = localImportKey(row, source)!!
        store.save(key(a), doc("original file"))
        assertNull(store.read(key(a.copy(size = a.size + 1))))
        assertNull(store.read(key(a.copy(modified = a.modified + 1))))
        val unknown = a.copy(size = 0, modified = 0, scan = 10)
        store.save(key(unknown), doc("unversioned file"))
        assertNull(store.read(key(unknown.copy(scan = 11))))
        assertEquals("unversioned file", store.read(key(unknown.copy(metadataKey = "indexed")))?.plain)
    }

    @Test fun uriOnlyImportCanBeRecoveredManuallyButNeverAutoAttached() {
        val store = LocalLyricImports(temp.newFolder())
        val old = doc("old selection")
        store.save(a.id, old)
        val key = localImportKey(a, source)!!
        assertNull(store.read(key))
        val archived = store.legacyDocument(a.id)!!
        assertEquals(old.found, archived.found)
        store.save(key, archived)
        assertEquals(old.found, store.read(key))
        store.save(key, doc("new selection"))
        assertEquals(old.found, store.legacyDocument(a.id)?.found)
    }

    @Test fun failedReplacementIsAtomicAndCorruptCopyIsIgnored() {
        val root = temp.newFolder()
        val store = LocalLyricImports(root)
        val old = doc("saved test")
        store.save(a.id, old)
        val bad = LyricDocument(byteArrayOf(0), old.found)
        assertThrows(LyricImportError::class.java) { store.save(a.id, bad) }
        assertEquals(old.found, store.read(a.id))
        assertEquals(1, root.listFiles()!!.size)
        root.listFiles()!!.single().writeBytes(ByteArray(IMPORT_BYTE_LIMIT + 1) { 65 })
        assertNull(store.read(a.id))
        store.save(a.id, doc("fixed copy"))
        assertEquals("fixed copy", store.read(a.id)!!.plain)
        assertThrows(IllegalArgumentException::class.java) { store.remove("../test") }
    }
}
