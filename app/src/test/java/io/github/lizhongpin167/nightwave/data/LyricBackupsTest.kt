package io.github.lizhongpin167.nightwave.data

import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LyricBackupsTest {
    @get:Rule val temp = TemporaryFolder()
    private val id = "pending-" + "a".repeat(64) + ".bak"

    private fun start(bytes: String, name: String): File {
        val raw = temp.newFile().apply { writeText(bytes) }
        val before = File(temp.root, id)
        LyricBackups.begin(raw, before, name, LyricFileEdit.digest(raw.inputStream()))
        return before
    }

    @Test fun vetoAfterLastReadNeverStartsReplacementOrRollback() {
        val original = temp.newFile().apply { writeText("original") }
        val stage = temp.newFile().apply { writeText("edited") }
        var enabled = true
        var count = 0
        assertThrows(CancellationException::class.java) {
            LyricFileEdit.commit(original, stage, {
                enabled = false
                original.inputStream()
            }, beforeReplace = { if (!enabled) throw CancellationException() }) { count++ }
        }
        assertFalse(enabled)
        assertEquals(0, count)
    }

    @Test fun cancellationDuringWriteDoesNotVetoRollback() {
        val original = temp.newFile().apply { writeText("original") }
        val stage = temp.newFile().apply { writeText("edited") }
        val destination = temp.newFile().apply { writeText("original") }
        var checks = 0
        assertThrows(CancellationException::class.java) {
            LyricFileEdit.commit(original, stage, { destination.inputStream() }, beforeReplace = { checks++ }) { copy ->
                destination.writeText(copy.readText())
                if (copy == stage) throw CancellationException()
            }
        }
        assertEquals(1, checks)
        assertArrayEquals(original.readBytes(), destination.readBytes())
    }

    @Test fun failedRollbackCanBeExportedEvenAfterAnUnrelatedSuccessfulWrite() = runBlocking {
        val broken = temp.newFile().apply { writeText("first file") }
        val stage = temp.newFile().apply { writeText("stage") }
        LyricBackups.lock.withLock {
            val pending = start("first file","dir/sub/first.flac")
            assertThrows(LyricFileEdit.RestoreRequired::class.java) {
                LyricFileEdit.commit(pending, stage, { broken.inputStream() }) { copy ->
                    broken.writeText(copy.readText().take(2))
                    throw IOException("fixture")
                }
            }
            assertThrows(IllegalArgumentException::class.java) { start("no overwrite", "unsafe.mp3") }
            val other = File(temp.root, id.replace("aa", "bb"))
            val raw = temp.newFile().apply { writeText("second file") }
            LyricBackups.begin(raw, other, "second.mp3", LyricFileEdit.digest(raw.inputStream()))
            LyricBackups.finish(other)
        }
        val entries = LyricBackups.list(temp.root)
        assertEquals(listOf("first.flac", "second.mp3"), entries.map { it.name })
        assertTrue(entries.first().interrupted)
        assertFalse(entries.last().interrupted)
        val first = entries.first()
        val pin = LyricBackups.pin(temp.root, first)
        val exported = temp.newFile()
        LyricBackups.export(temp.root, first.id, pin, { exported.writeBytes(it.readBytes()) }, { exported.inputStream() })
        assertEquals("first file", exported.readText())
        assertEquals("fi", broken.readText())
        assertEquals(entries, LyricBackups.list(temp.root))
    }

    @Test fun oldBackupsRemainAvailableAndFailedReadbackRetainsPending() {
        File(temp.root,id).writeText("fLaCtest")
        File(temp.root,"previous.bak").writeText("ID3test")
        File(temp.root,"pending-fake.bak").writeText("other")
        File(temp.root,"source-123.tmp").writeText("other")
        val entries = runBlocking { LyricBackups.list(temp.root) }
        assertEquals(listOf("flac","mp3"), entries.map { it.name.substringAfterLast('.') })
        val pin = runBlocking { LyricBackups.pin(temp.root,entries.first()) }
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                LyricBackups.export(temp.root, id, pin, { it.readBytes() }, { "bad".byteInputStream() })
            }
        }
        assertEquals("fLaCtest", File(temp.root,id).readText())
    }

    @Test fun changedOrRotatedBackupNeverWritesPreviouslySelectedDestination() {
        val original = start("fixture-a", "demo.flac")
        LyricBackups.finish(original)
        val selection = runBlocking { LyricBackups.list(temp.root).single() }
        val pin = runBlocking { LyricBackups.pin(temp.root, selection) }
        var writes = 0
        fun attempt() {
            assertThrows(IllegalStateException::class.java) {
                runBlocking {
                    LyricBackups.export(temp.root, selection.id, pin, { writes++ }, { error("no readback") })
                }
            }
        }
        File(temp.root,selection.id).writeText("tampered!")
        attempt()
        LyricBackups.finish(start("fixture-b", "demo.flac"))
        attempt()
        assertEquals(0,writes)
        val discard = start("fixture-c","other.mp3")
        LyricBackups.discard(discard)
        assertEquals("demo.flac",runBlocking { LyricBackups.list(temp.root).single().name })
    }
}
