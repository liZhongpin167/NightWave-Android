package io.github.lizhongpin167.nightwave.lyrics.ai

import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.lyrics.LyricResult.Found
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AiLyricsTest {
    @get:Rule val temp = TemporaryFolder()
    private val home: File get() = File(temp.root, "store")
    private val track = Track("recording", "local", path = "/private/file", title = "Private title")
    private val base = Found(emptyList(), "First\n\nLast")
    private val enabled = AiSettings(enabled = true)
    private val original = "fixture-key"
    private val fakeProtection = object : KeyProtection {
        // Unit-test only: check site binding without using the AndroidKeyStore in a JVM.
        override fun seal(site: String, key: String): String = fingerprint(site, key)
        override fun open(site: String, sealedKey: String): String {
            check(sealedKey == seal(site, original))
            return original
        }
    }
    private var owner = "user-one"
    private var calls = 0
    private var complete: suspend (List<AiRow>) -> List<AiAnswer> = { rows ->
        rows.reversed().map { AiAnswer(it.id, "item:" + it.id) }
    }

    private fun service() = AiLyrics(AiStore(home, fakeProtection), AiChat { _, key, _, _, rows ->
        assertEquals(original, key)
        calls++
        complete(rows)
    }) { fingerprint(owner, it.id) }

    private suspend fun expect(reason: AiError, task: suspend () -> Unit) {
        try {
            task()
            throw AssertionError("Expected $reason")
        } catch (e: AiException) {
            assertEquals(reason, e.reason)
        }
    }

    @Test fun disabledByDefaultNoLyricsOrNetworkOnImplicitReads() = runBlocking {
        val ai = service()
        assertFalse(ai.settings.value.enabled)
        assertNull(ai.cached(track, base))
        expect(AiError.DISABLED) { ai.translate(track, base, true, ai.settings.value) }
        expect(AiError.KEY) { ai.save(enabled) }
        ai.save(enabled, original)
        val current = ai.settings.value
        expect(AiError.DISABLED) { ai.translate(track, base, false, current) }
        expect(AiError.EMPTY) { ai.translate(track, Found(emptyList()), true, current) }
        assertEquals(0, calls)
        assertNull(ai.cached(track, base))
        assertEquals(0, calls)
    }

    @Test fun testIsFixedTextAndNeverPersistsDraftOrLeaksOldCredential() = runBlocking {
        val ai = service()
        complete = { rows ->
            assertEquals(listOf(AiRow(0, "The sun is out.")), rows)
            listOf(AiAnswer(0, "晴天"))
        }
        ai.test(enabled, original)
        assertFalse(home.exists())
        assertFalse(ai.settings.value.hasKey)
        ai.save(enabled, original)
        ai.test(enabled)
        val other = enabled.copy(endpoint = "https://example.invalid/v1")
        expect(AiError.KEY) { ai.test(other) }
        expect(AiError.KEY) { ai.test(enabled.copy(endpoint = enabled.endpoint + "/proxy")) }
        expect(AiError.KEY) { ai.save(other) }
        expect(AiError.KEY) { ai.test(enabled, "test\nfake") }
        assertEquals(2, calls)
        assertFalse(File(home, "profile.json").readText().contains(original))
        assertTrue(service().settings.value.hasKey)
        ai.save(other.copy(enabled = false))
        assertFalse(service().settings.value.hasKey)
        expect(AiError.KEY) { ai.test(enabled) }
        assertEquals(2, calls)
    }

    @Test fun cachePersistsOnlyAnswerLayerAndNeverCrossesAccountOrSource() = runBlocking {
        val ai = service()
        ai.save(enabled, original)
        val config = ai.settings.value
        val layer = ai.translate(track, base, true, config)
        assertEquals("First\nitem:0\n\nLast\nitem:2", layer.plain)
        assertEquals(layer, ai.translate(track, base, true, config))
        assertEquals(layer, service().cached(track, base))
        assertEquals(1, calls)
        owner = "user-two"
        assertNull(ai.cached(track, base))
        owner = "user-one"
        assertNull(ai.cached(track.copy(id = "live"), base))
        assertNull(ai.cached(track, base.copy(plain = "changed")))
        val raw = home.listFiles()!!.single { it.name != "profile.json" }.readText()
        for (forbidden in listOf("First", "Last", "user-one", "recording", "private", original))
            assertFalse(raw.contains(forbidden))
        ai.save(config.copy(enabled = false))
        assertNull(ai.cached(track, base))
        ai.save(enabled)
        assertEquals(layer, ai.cached(track, base))
        expect(AiError.STALE) { ai.translate(track, base, true, config) }
        ai.remove(track, base)
        assertNull(ai.cached(track, base))
        assertEquals(1, calls)
    }

    @Test fun editsClearAndCredentialRemovalInvalidateOldConfirmation() = runBlocking {
        val ai = service()
        ai.save(enabled, original)
        val initial = ai.settings.value
        ai.translate(track, base, true, initial)
        ai.save(initial.copy(model = "different-model"))
        assertNull(ai.cached(track, base))
        ai.translate(track, base, true, ai.settings.value)
        assertEquals(2, calls)
        ai.clear()
        assertTrue(ai.settings.value.hasKey)
        assertNull(ai.cached(track, base))
        ai.save(enabled)
        assertNull(ai.cached(track, base))
        expect(AiError.STALE) { ai.translate(track, base, true, initial) }
        ai.forgetKey()
        assertFalse(ai.settings.value.enabled)
        assertFalse(service().settings.value.hasKey)
        expect(AiError.KEY) { ai.test(enabled) }
        assertEquals(2, calls)
    }

    @Test fun wrongAccountOnReturnOrInvalidLaterBatchCannotCommit() = runBlocking {
        val ai = service()
        ai.save(enabled, original)
        complete = { rows ->
            owner = "changed"
            rows.map { AiAnswer(it.id, "test") }
        }
        expect(AiError.STALE) { ai.translate(track, base, true, ai.settings.value) }
        owner = "user-one"
        assertNull(ai.cached(track, base))
        val long = Found(emptyList(), List(70) { "Line $it" }.joinToString("\n"))
        calls = 0
        complete = { rows ->
            if (calls == 1) rows.map { AiAnswer(it.id, "test") } else emptyList()
        }
        expect(AiError.RESPONSE) { ai.translate(track, long, true, ai.settings.value) }
        assertEquals(2, calls)
        assertNull(ai.cached(track, long))
    }

    @Test fun overlapDoesNotBillTwiceAndRevocationCancelsPendingCall() = runBlocking {
        withTimeout(5000L) {
            val ai = service()
            ai.save(enabled, original)
            val current = ai.settings.value
            val entered = CompletableDeferred<Unit>()
            complete = { entered.complete(Unit); awaitCancellation() }
            val request = async { ai.translate(track, base, true, current) }
            entered.await()
            expect(AiError.BUSY) { ai.translate(track, base, true, current) }
            assertEquals(1, calls)
            ai.save(current.copy(enabled = false))
            request.join()
            assertTrue(request.isCancelled)
            ai.save(enabled)
            assertNull(ai.cached(track, base))
            expect(AiError.STALE) { ai.translate(track, base, true, current) }
        }
    }

    @Test fun leavingScreenAndClearingDuringRequestNeverResurrectsCache() = runBlocking {
        withTimeout(5000L) {
            val ai = service()
            ai.save(enabled, original)
            repeat(2) { attempt ->
                val entered = CompletableDeferred<Unit>()
                complete = { entered.complete(Unit); awaitCancellation() }
                val request = async { ai.translate(track, base, true, ai.settings.value) }
                entered.await()
                if (attempt == 0) request.cancelAndJoin() else { ai.clear(); request.join() }
                assertTrue(request.isCancelled)
                assertNull(ai.cached(track, base))
            }
            assertEquals(2, calls)
        }
    }
}
