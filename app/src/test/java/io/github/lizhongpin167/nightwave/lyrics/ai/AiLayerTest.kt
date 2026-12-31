package io.github.lizhongpin167.nightwave.lyrics.ai

import io.github.lizhongpin167.nightwave.data.LyricLine
import io.github.lizhongpin167.nightwave.data.LyricWord
import io.github.lizhongpin167.nightwave.data.Lyrics
import io.github.lizhongpin167.nightwave.lyrics.LyricResult.Found
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

// Invented fixture text only. Even the wire checks build a Request in memory, without a Call.
class AiLayerTest {
    private val config = AiSettings(enabled = true)
    private val lines = listOf(
        LyricLine(1000, "Test A", listOf(LyricWord(0, 4, 1000, 1600)), romanization = "note"),
        LyricLine(2000, "Test B", translation = "已有译文"),
        LyricLine(3000, ""),
        LyricLine(4000, "Test A")
    )
    private val base = Found(lines)
    private val reply = listOf(AiAnswer(3, "测试末行"), AiAnswer(0, "测试首行"))

    @Test fun reorderedDuplicateTextRetainsTimingCreditsAndNativeLayers() {
        assertEquals(listOf(AiRow(0, "Test A"), AiRow(3, "Test A")), base.missingRows())
        val merged = base.overlay(reply)
        assertEquals("测试首行", merged.lines[0].translation)
        assertEquals("测试末行", merged.lines[3].translation)
        assertSame(lines[1], merged.lines[1])
        assertSame(lines[2], merged.lines[2])
        assertEquals(lines[0], merged.lines[0].copy(translation = ""))
        assertEquals(lines[0].words.single(), merged.lines[0].highlightedWord(1200))
        assertFalse(AiLyrics.canTranslate(merged))
        assertEquals("", base.lines[0].translation)
    }

    @Test fun parserAndActiveLineNeverUseTranslatedTextLengths() {
        val demo = Found(Lyrics.parse("[00:01.25]Demo A\n[00:03.50]Demo B"))
            .overlay(listOf(AiAnswer(0, "甲"), AiAnswer(1, "乙")))
        assertEquals(listOf(1250L, 3500L), demo.lines.map { it.time })
        assertEquals(1, Lyrics.active(demo.lines, 3600L))
    }

    @Test fun invalidOutputNeverProducesAPartialLayer() {
        val bad = listOf(reply.take(1), reply + reply, listOf(reply[0], reply[0]),
            listOf(reply[0], AiAnswer(12, "test")), listOf(reply[0], AiAnswer(1, "test"))) +
            listOf("a\nb", " ", "x\u2028x", "a".repeat(1501), "//").map { listOf(reply[0], AiAnswer(0, it)) }
        bad.forEach { candidate ->
            assertEquals(AiError.RESPONSE, assertThrows(AiException::class.java) { base.overlay(candidate) }.reason)
        }
    }

    @Test fun scopedContentKeyIgnoresOnlyTransientGeneration() {
        val id = base.layerId("local:account:take", config)
        assertEquals(id, base.layerId("local:account:take", config.copy(generation = 3)))
        for (changed in listOf(config.copy(language = "en"), config.copy(model = "other"),
            config.copy(endpoint = "https://example.invalid/v1"))) {
            assertNotEquals(id, base.layerId("local:account:take", changed))
        }
        assertNotEquals(id, base.layerId("local:other:take", config))
        assertNotEquals(id, base.layerId("local:account:live", config))
        for (changed in listOf(lines.map { it.copy(time = it.time + 1) },
            lines.map { it.copy(text = it.text + "x") }, lines.map { it.copy(translation = "new") })) {
            assertNotEquals(id, Found(changed).layerId("local:account:take", config))
        }
    }

    @Test fun plainParagraphsInterleaveWithoutInventingTiming() {
        val plain = Found(emptyList(), "Text A\n\nText B")
        val merged = plain.overlay(listOf(AiAnswer(2, "乙"), AiAnswer(0, "甲")))
        assertTrue(merged.lines.isEmpty())
        assertEquals("Text A\n甲\n\nText B\n乙", merged.plain)
        assertEquals("Text A\n\nText B", plain.plain)
    }

    @Test fun ignoresPlaceholdersPathsCredentialsAndCredits() {
        val ignored = listOf("", "//", "暂无歌词", "Instrumental", "制作人：test", "[by:example]",
            "https://example.invalid/file", "Cookie: test", "Authorization: Bearer fake",
            "D:\\music\\file", "/storage/emulated/0/track", "test@example.invalid")
        assertFalse(AiLyrics.canTranslate(Found(emptyList())))
        assertFalse(AiLyrics.canTranslate(Found(emptyList(), ignored.joinToString("\n"))))
        assertEquals(listOf(AiRow(0, "Text")), Found(emptyList(), "Text\n" + ignored.joinToString("\n")).missingRows())
        assertFalse(AiLyrics.canTranslate(Found(emptyList(), "A".repeat(1501))))
        assertFalse(AiLyrics.canTranslate(Found(List(2001) { LyricLine(1, "Test") })))
        assertFalse(AiLyrics.canTranslate(Found(List(100) { LyricLine(1, "A".repeat(1000)) })))
    }

    @Test fun partitionsWithoutRenumbering() {
        val rows = List(100) { AiRow(5 + 2 * it, "x".repeat(if (it % 9 == 0) 1400 else 80)) }
        val batches = rows.batches()
        assertTrue(batches.all { it.size <= 32 && it.sumOf { row -> row.text.length } <= 2400 })
        assertEquals(rows, batches.flatten())
    }

    @Test fun acceptsOnlyExplicitHttpsProfiles() {
        assertEquals("https://api.deepseek.com/chat/completions", config.chatUrl().toString())
        val url = "https://example.invalid:8443/v1/chat/completions"
        assertEquals(url, config.copy(endpoint = "https://example.invalid:8443/v1/").chatUrl().toString())
        assertEquals(url, config.copy(endpoint = "$url/").chatUrl().toString())
        for (endpoint in listOf("http://localhost", "file:///path", "https://u:a@example.invalid",
            "https://example.invalid/a?key=123", "https://example.invalid/#2",
            "https://example.invalid/%2e", "https://example.invalid/../v1", "https://example.invalid\\evil"))
            assertFalse(AiLyrics.valid(config.copy(endpoint = endpoint)))
        assertFalse(AiLyrics.valid(config.copy(model = "a\nb")))
        assertFalse(AiLyrics.valid(config.copy(language = "zh\n-Hans")))
    }

    @Test fun requestContainsOnlyModelInstructionsAndMissingText() {
        val request = chatRequest(config.chatUrl(), "fixture-credential", config.model, config.language, base.missingRows())
        assertNull(request.header("Cookie"))
        assertEquals("Bearer fixture-credential", request.header("Authorization"))
        val body = requireNotNull(request.body)
        assertTrue(body.isOneShot())
        val wire = Buffer().also { body.writeTo(it) }.readUtf8()
        listOf("Test B", "已有译文", "note", "fixture-credential", "1000", "4000").forEach { assertFalse(wire.contains(it)) }
        val json = JSONObject(wire)
        assertFalse(json.has("tools"))
        val messages = json.getJSONArray("messages")
        assertEquals(2, messages.length())
        val user = JSONObject(messages.getJSONObject(1).getString("content"))
        assertEquals(setOf("targetLanguage", "rows"), user.keys().asSequence().toSet())
        assertEquals("zh-Hans", user.getString("targetLanguage"))
        val rows = user.getJSONArray("rows")
        assertEquals(2, rows.length())
        assertEquals(setOf("id", "text"), rows.getJSONObject(0).keys().asSequence().toSet())
        assertEquals(3, rows.getJSONObject(1).getInt("id"))
    }

    private fun envelope(raw: String, reason: String = "stop", tool: Boolean = false): String {
        val message = JSONObject().put("content", raw)
        if (tool) message.put("tool_calls", JSONArray().put(JSONObject()))
        val choice = JSONObject().put("finish_reason", reason).put("message", message)
        return JSONObject().put("choices", JSONArray().put(choice)).toString()
    }

    @Test fun rejectsMalformedTruncatedCoercedOrToolResponses() {
        val valid = encodeAnswers(reply)
        assertEquals(reply, decodeChat(envelope(valid)))
        val errors = listOf(envelope(valid, "length"), envelope(valid, tool = true),
            envelope(""), envelope(valid + " extra"), envelope(valid.dropLast(1)),
            envelope("""{"rows":[{"id":3,"id":0,"translation":"x"}]}"""),
            envelope("""{"rows":[{"id":"03","translation":"x"}]}"""),
            envelope("""{"rows":[{"id":3,"translation":55}]}"""),
            envelope("""{"rows":[{"id":3,"translation":"x","words":[]}]}"""))
        errors.forEach { assertThrows(AiException::class.java) { decodeChat(it) } }
        assertEquals(AiError.AUTH, chatFailure(401))
        assertEquals(AiError.QUOTA, chatFailure(402))
        assertEquals(AiError.RATE, chatFailure(429))
        assertEquals(AiError.NETWORK, chatFailure(503))
    }
}
