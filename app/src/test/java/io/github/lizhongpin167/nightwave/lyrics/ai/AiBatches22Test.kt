package io.github.lizhongpin167.nightwave.lyrics.ai

import io.github.lizhongpin167.nightwave.data.LyricLine
import io.github.lizhongpin167.nightwave.data.LyricWord
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.lyrics.LyricResult.Found
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

// Fake transport and invented fixture text. No HTTP, model, account or Android keystore.
class AiBatches22Test {
    @get:Rule val temp = TemporaryFolder()
    private val track = Track("clip", "fixture", path = "sample", title = "Example")
    private var owner = "A"
    private val calls = mutableListOf<List<AiRow>>()
    private var reply: (List<AiRow>) -> List<AiAnswer> = { rows ->
        rows.reversed().map { AiAnswer(it.id, "  示例 ${it.id}  ") }
    }
    private val plain = Found(emptyList(), List(65) { "Sample $it" }.joinToString("\n"))
    private val protection = object : KeyProtection {
        override fun seal(site: String, key: String) = "sealed"
        override fun open(site: String, sealedKey: String) = "test-only"
    }

    private fun service() = AiLyrics(AiStore(temp.root, protection), AiChat { _, _, _, _, rows ->
        calls.add(rows)
        reply(rows)
    }) { fingerprint(owner, it.id) }

    private suspend fun enabled() = service().also {
        it.save(AiSettings(enabled = true, endpoint = "https://example.invalid"), "test-only")
    }

    private suspend fun expect(reason: AiError, action: suspend () -> Unit) {
        try {
            action()
            throw AssertionError("Expected $reason")
        } catch (e: AiException) {
            assertEquals(reason, e.reason)
        }
    }

    @Test fun requestOrderAndProgressUseDistinctRowsAndRestoreOriginalIds() = runBlocking {
        val ai = enabled()
        val lines = List(99) { i ->
            LyricLine(1000L * i, "Sample ${i % 33}", listOf(LyricWord(0, 6, 1000L * i, null)),
                translation = when (i) { 0 -> "已有"; 34 -> "//"; else -> "" }, romanization = "fixture")
        }
        val original = Found(lines)
        val progress = mutableListOf<Pair<Int, Int>>()
        val config = ai.settings.value
        val id = ai.confirmationId(track, original, config)
        val result = ai.translate(track, original, true, config, expectedId = id) { done, total ->
            progress.add(done to total)
        }
        assertEquals(listOf(0 to 2, 1 to 2, 2 to 2), progress)
        assertEquals(listOf(32, 1), calls.map { it.size })
        assertEquals((1..33).toList(), calls.flatten().map { it.id })
        assertEquals(original.missingRows().requestRows(), calls.flatten())
        assertSame(lines.first(), result.lines.first())
        for (i in 1..98) {
            val first = (i - 1) % 33 + 1
            assertEquals(lines[i].copy(translation = "示例 $first"), result.lines[i])
        }
        assertEquals(result, service().cached(track, original))
        assertEquals(result, ai.translate(track, original, true, config) { _, _ ->
            throw AssertionError("A cache hit must not start a paid batch")
        })
        assertEquals(2, calls.size)
    }

    @Test fun plainDuplicatesDoNotCoalescePunctuationOrCase() = runBlocking {
        val ai = enabled()
        val original = Found(emptyList(), "Pair\n\npair\nPair!\nPair")
        val result = ai.translate(track, original, true, ai.settings.value)
        assertEquals(listOf("Pair", "pair", "Pair!"), calls.single().map { it.text })
        assertEquals("Pair\n示例 0\n\npair\n示例 2\nPair!\n示例 3\nPair\n示例 0", result.plain)
        assertTrue(result.lines.isEmpty())
    }

    @Test fun previewCannotBeReusedForChangedLyricsAccountOrRevision() = runBlocking {
        val ai = enabled()
        val config = ai.settings.value
        val id = ai.confirmationId(track, plain, config)
        val revision = ai.revision.value
        expect(AiError.STALE) {
            ai.translate(track, plain.copy(plain = "New sample"), true, config, expectedId = id)
        }
        owner = "B"
        expect(AiError.STALE) { ai.translate(track, plain, true, config, expectedId = id) }
        expect(AiError.STALE) { ai.remove(track, plain, id) }
        owner = "A"
        ai.clear()
        expect(AiError.STALE) { ai.translate(track, plain, true, config, revision, id) }
        assertTrue(calls.isEmpty())
    }

    @Test fun switchAtBatchBoundaryCannotSendNextBatchOrSave() = runBlocking {
        val ai = enabled()
        expect(AiError.STALE) {
            ai.translate(track, plain, true, ai.settings.value) { done, count ->
                assertEquals(3, count)
                if (done == 1) owner = "B"
            }
        }
        assertEquals(1, calls.size)
        assertNull(ai.cached(track, plain))
        owner = "A"
        assertNull(ai.cached(track, plain))
    }

    @Test fun cancelledProgressDoesNotLeavePartialDataOrHoldBusyLock() = runBlocking {
        val ai = enabled()
        try {
            ai.translate(track, plain, true, ai.settings.value) { done, _ ->
                if (done == 1) throw CancellationException("user stopped")
            }
            throw AssertionError("Expected cancellation")
        } catch (_: CancellationException) { }
        assertEquals(1, calls.size)
        assertNull(ai.cached(track, plain))
        val complete = ai.translate(track, plain, true, ai.settings.value)
        assertEquals(4, calls.size)
        assertEquals(complete, ai.cached(track, plain))
    }

    @Test fun invalidSecondBatchDoesNotAdvanceOrCache() = runBlocking {
        val ai = enabled()
        val progress = mutableListOf<Int>()
        reply = { rows -> rows.map { AiAnswer(it.id, if (it.id == 50) "[01:23]Test" else "Example") } }
        expect(AiError.RESPONSE) {
            ai.translate(track, plain, true, ai.settings.value) { done, _ -> progress.add(done) }
        }
        assertEquals(listOf(0, 1), progress)
        assertEquals(2, calls.size)
        assertNull(ai.cached(track, plain))
    }

    @Test fun cancellationBeforePublishLeavesExistingLayerIntact() {
        val store = AiStore(temp.root, protection)
        val id = fingerprint("sample")
        val saved = listOf(AiAnswer(0, "Initial"))
        store.write(id, saved)
        assertThrows(CancellationException::class.java) {
            store.write(id, listOf(AiAnswer(0, "New"))) { throw CancellationException("cancelled") }
        }
        assertEquals(saved, store.read(id))
        assertTrue(temp.root.listFiles()!!.none { it.name.endsWith(".tmp") })
    }

    @Test fun validatesVisibleTranslationAndRejectsRefusals() {
        val rows = listOf(AiRow(3, "Sample"))
        assertEquals("示例 🌌", rows.validate(listOf(AiAnswer(3, "示例 🌌")))[3])
        for (value in listOf("[00:01.20]mark", "暂无歌词", "a\u202Eb", "\uD83D", "a\u2029b",
                "https://example.invalid", "<b>Example</b>", "Cookie: fixture")) {
            assertEquals(AiError.RESPONSE, assertThrows(AiException::class.java) {
                rows.validate(listOf(AiAnswer(3, value)))
            }.reason)
        }
        val content = JSONObject.quote(encodeAnswers(listOf(AiAnswer(3, "示例"))))
        fun envelope(fields: String) =
            """{"choices":[{"finish_reason":"stop","message":{$fields,"content":$content}}]}"""
        assertEquals(3, decodeChat(envelope("\"role\":\"assistant\",\"refusal\":null")).single().id)
        for (fields in listOf("\"role\":\"user\"", "\"refusal\":\"not allowed\"")) {
            assertThrows(AiException::class.java) { decodeChat(envelope(fields)) }
        }
    }
}
