package io.github.lizhongpin167.nightwave.data

import io.github.lizhongpin167.nightwave.lyrics.LyricResult.Found
import io.github.lizhongpin167.nightwave.lyrics.lyricContent
import io.github.lizhongpin167.nightwave.lyrics.ai.*
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LyricFileEditTest {
    @get:Rule val temp = TemporaryFolder()
    private val base = Found(listOf(LyricLine(333, "Test A"), LyricLine(57000, "Test B"), LyricLine(65432, "Test A")))
    private val answers = listOf(AiAnswer(1, "测试乙"), AiAnswer(2, "测试甲"), AiAnswer(0, "测试甲"))
    private val translated = base.overlay(answers)

    @Test fun pairedLyricsRoundTripIncludingRepeatedTextAndUntimedImports() {
        val tag = AiTagText.encode(base, translated)
        assertTrue(tag.contains("[01:05.432]测试甲"))
        assertEquals(translated, lyricContent(tag))
        assertNull(AiTagText.decode(tag.replace("[01:05.432]测试甲", "[01:05.433]测试甲")))
        assertThrows(IllegalArgumentException::class.java) {
            AiTagText.encode(base, translated.copy(lines = translated.lines.reversed()))
        }
        val plain = Found(emptyList(), "Test A\nTest B\nTest A")
        val read = lyricContent(AiTagText.encode(plain, plain.overlay(answers))) as Found
        assertEquals(listOf("测试甲", "测试乙", "测试甲"), read.lines.map { it.translation })
        assertFalse(eligibleForAi22(AiSettings(enabled = true, hasKey = true), true, read))
    }

    // Container fixture only: metadata blocks and a byte sentinel, no recording.
    @Test fun replacingFlacLyricsPreservesUnknownTagsPictureAndTrailingBytes() {
        val output = ByteArrayOutputStream()
        val raw = DataOutputStream(output)
        raw.writeBytes("fLaC"); raw.writeInt(34); raw.write(ByteArray(34))
        val fields = ByteArrayOutputStream()
        val le = DataOutputStream(fields)
        fun number(n: Int) = le.writeInt(Integer.reverseBytes(n))
        fun entry(t: String) { number(t.length); le.writeBytes(t) }
        entry("test"); number(3); entry("TITLE=Title"); entry("lyrics=old"); entry("OTHER=custom")
        raw.writeInt(0x04000000 + fields.size()); raw.write(fields.toByteArray())
        val sentinel = byteArrayOf(0x86.toByte(), 0, 0, 3, 8, 9, 10, 7, 6, 5)
        raw.write(sentinel)
        val tag = AiTagText.encode(base, translated)
        fun edit(bytes: ByteArray) = ByteArrayOutputStream().also {
            FlacLyricEdit.copy(bytes.inputStream(), it, tag)
        }.toByteArray()
        val edited = edit(output.toByteArray())
        assertArrayEquals(sentinel, edited.takeLast(sentinel.size).toByteArray())
        val comments = EmbeddedLyrics.vorbisFields(edited.copyOfRange(46, edited.size - sentinel.size))
        assertEquals(mapOf("TITLE" to "Title", "LYRICS" to tag, "OTHER" to "custom"), comments)
        assertArrayEquals(edited, edit(edited))
        assertThrows(IOException::class.java) { edit(edited.copyOf(32)) }
    }

    @Test fun interruptedWriteRollsBackAndConcurrentChangesStayUntouched() {
        val before = temp.newFile().apply { writeText("original") }
        val stage = temp.newFile().apply { writeText("changed") }
        val current = temp.newFile().apply { writeText("original") }
        fun commit() = LyricFileEdit.commit(before, stage, { current.inputStream() }) { file ->
            current.writeText(if (file == stage) "short" else file.readText())
        }
        assertThrows(IllegalStateException::class.java) { commit() }
        assertEquals("original", current.readText())
        current.writeText("someone else")
        assertThrows(IllegalStateException::class.java) { commit() }
        assertEquals("someone else", current.readText())
        current.writeText("original")
        assertTrue(LyricFileEdit.commit(before, stage, { current.inputStream() }) { current.writeBytes(it.readBytes()) })
        assertEquals("changed", current.readText())
    }
}
