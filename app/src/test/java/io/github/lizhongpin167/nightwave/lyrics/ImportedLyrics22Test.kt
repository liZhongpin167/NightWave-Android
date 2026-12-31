package io.github.lizhongpin167.nightwave.lyrics

import io.github.lizhongpin167.nightwave.lyrics.ai.missingRows
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

class ImportedLyrics22Test {
    private fun read(text: String) = readLyricDocument(text.byteInputStream())
    private fun rejects(problem: ImportProblem, content: ByteArray) {
        try {
            readLyricDocument(ByteArrayInputStream(content))
            fail("Unexpectedly accepted document")
        } catch (e: LyricImportError) {
            assertEquals(problem, e.problem)
        }
    }

    @Test fun allowOnlySupportedNamesOrTrustedTextTypesForMissingNames() {
        assertTrue(acceptsLyricDocument("a.LRC", "application/octet-stream"))
        assertTrue(acceptsLyricDocument("a.TxT", null))
        assertTrue(acceptsLyricDocument(null, "text/plain"))
        assertFalse(acceptsLyricDocument("a.lrc.zip", "text/plain"))
        assertFalse(acceptsLyricDocument("video.mp4", null))
        assertFalse(acceptsLyricDocument(null, "application/octet-stream"))
    }

    @Test fun lrcSurvivesVendorMimeLabelsAndMissingDisplayNames() {
        for (extension in listOf("lrc", "LRC", "LrC", "txt")) {
            for (mime in listOf(null, "audio/x-lrc", "application/unknown", "application/octet-stream")) {
                assertTrue(acceptsLyricDocument("测试文件.$extension", mime))
                assertTrue(acceptsLyricDocument(null, mime, "primary:folder/name.$extension"))
            }
        }
        assertTrue(acceptsLyricDocument(null, "TEXT/X-LRC; charset=GBK"))
        assertTrue(acceptsLyricDocument("title", "application/lrc"))
        assertFalse(acceptsLyricDocument("song.lrc.exe", "text/lrc", "song.lrc"))
        assertFalse(acceptsLyricDocument(null, "audio/mpeg", "track.mp3"))
    }

    @Test fun legacyAndUnicodeTimedDocumentsRetainCuesAndSurviveReread() {
        val text = "[ar:测试]\r\n[00:00.012]第一行\r\n[00:03]下一行"
        val cases = listOf(
            ("\uFEFF" + text).toByteArray(),
            text.toByteArray(Charsets.UTF_16),
            text.toByteArray(Charsets.UTF_16LE),
            text.toByteArray(Charsets.UTF_16BE),
            ("\uFEFF" + text).toByteArray(Charsets.UTF_16LE),
            text.toByteArray(charset("GBK")),
            text.toByteArray(charset("GB18030"))
        )
        for (bytes in cases) {
            val document = validatedDocument(bytes.inputStream())
            assertEquals(listOf(12L, 3000L), document.found.lines.map { it.time })
            assertEquals(listOf("第一行", "下一行"), document.found.lines.map { it.text })
            assertEquals(document.found, readLyricDocument(document.bytes.inputStream()))
        }
    }

    @Test fun invalidTextIsNotRecoveredAsLegacyUntimedData() {
        rejects(ImportProblem.FORMAT, "未标注时间".toByteArray(charset("GBK")))
        rejects(ImportProblem.FORMAT, "\uFEFF".toByteArray() + "[00:00]示例".toByteArray(charset("GBK")))
        rejects(ImportProblem.FORMAT, "[00:01]测试\u0000".toByteArray(charset("GBK")))
        rejects(ImportProblem.FORMAT, byteArrayOf(0x50, 0x4b, 3, 4, 0, 0))
        rejects(ImportProblem.SIZE, ("[00:01]" + "中".repeat(1500)).toByteArray(charset("GBK")))
    }

    @Test fun enhancedLrcUsesThePlayerParserAndRetainsWordOffsets() {
        val original = "[offset:100]\r\n[00:01.2]<00:01.20>phase <00:01.85>one\n[00:04][00:05]phase two"
        val source = read("\uFEFF$original")
        assertEquals(listOf(1100L, 3900L, 4900L), source.lines.map { it.time })
        assertEquals("phase one", source.lines.first().text)
        assertEquals(2, source.lines.first().words.size)
        assertEquals(lyricContent(original), source)
    }

    @Test fun plainTextKeepsLineOrderForOptionalTranslation() {
        val source = read("row alpha\r\n\r\nrow beta\r\n")
        assertEquals("row alpha\n\nrow beta", source.plain)
        assertTrue(source.lines.isEmpty())
        assertEquals(listOf(0, 2), source.missingRows().map { it.id })
    }

    @Test fun supportsExplicitUtf16ButRejectsInvalidUtf8AndEmbeddedLayerMarkers() {
        val text = "例句甲\n例句乙"
        assertEquals(text, readLyricDocument(ByteArrayInputStream(text.toByteArray(Charsets.UTF_16))).plain)
        rejects(ImportProblem.FORMAT, byteArrayOf(0x41, 0xC0.toByte()))
        rejects(ImportProblem.FORMAT, "test\u0000nw-lyric-layer\u0000hidden".toByteArray())
        rejects(ImportProblem.FORMAT, "test\u202Ehidden".toByteArray())
    }

    @Test fun emptyOrMetadataOnlyFilesAreNotImported() {
        rejects(ImportProblem.EMPTY, ByteArray(0))
        rejects(ImportProblem.EMPTY, "[ar:Unit Artist]\n[ti:Track]".toByteArray())
        rejects(ImportProblem.EMPTY, "[00:00]纯音乐，请欣赏".toByteArray())
    }

    @Test fun enforceLimitsOnBothInputAndRepeatedTimestamps() {
        rejects(ImportProblem.SIZE, "x".repeat(1501).toByteArray())
        rejects(ImportProblem.SIZE, ("a\n".repeat(2001)).toByteArray())
        rejects(ImportProblem.SIZE, ("[00:01]".repeat(60) + "x\n").repeat(34).toByteArray())
        rejects(ImportProblem.SIZE, ("[00:01]".repeat(100) + "x".repeat(600) + "\n").repeat(2).toByteArray())
        assertEquals(2000, read("x\n".repeat(2000)).plain.lines().size)
    }

    @Test fun aPipeWithNoDeclaredLengthStopsAfterOneExtraByte() {
        val source = object : InputStream() {
            var bytesRead = 0
            override fun read(): Int { bytesRead++; return 65 }
        }
        try {
            readLyricDocument(source)
            fail("Missing size guard")
        } catch (e: LyricImportError) {
            assertEquals(ImportProblem.SIZE, e.problem)
            assertEquals(IMPORT_BYTE_LIMIT + 1, source.bytesRead)
        }
    }

    @Test fun oneRecordingOnlyAndStaleRemoveCannotAffectAnotherAccount() {
        val session = LyricImportSession()
        val first = read("temporary test A")
        val next = read("temporary test B")
        assertFalse(session.hasEntry)
        session.set("account-A-track-1", first)
        assertSame(first, session.read("account-A-track-1"))
        assertNull(session.read("account-B-track-1"))
        assertNull(session.read("account-A-track-2"))
        session.set("account-B-track-1", next)
        assertNull(session.read("account-A-track-1"))
        session.remove("account-A-track-1")
        assertSame(next, session.read("account-B-track-1"))
        session.remove("account-B-track-1")
        assertFalse(session.hasEntry)
        assertNull(session.read("account-B-track-1"))
    }
}
