package io.github.lizhongpin167.nightwave.lyrics.ai

import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AiModels22Test {
    @get:Rule val temp = TemporaryFolder()
    private val original = "fixture-key"
    private val draft = AiSettings(endpoint = "https://gateway.invalid/new-api/v1")
    private val store by lazy { AiStore(File(temp.root, "store"), object : KeyProtection {
        override fun seal(site: String, key: String) = fingerprint(site, key)
        override fun open(site: String, sealedKey: String): String {
            check(sealedKey == seal(site, original))
            return original
        }
    }) }
    private fun service(reply: suspend (HttpUrl, String) -> List<String>): AiLyrics =
        AiLyrics(store, object : AiChat {
            override suspend fun complete(url: HttpUrl, key: String, model: String, language: String,
                                          rows: List<AiRow>): List<AiAnswer> = error("Unexpected chat")
            override suspend fun models(url: HttpUrl, key: String) = reply(url, key)
        }) { error("Unexpected music source") }

    private suspend fun expect(reason: AiError, task: suspend () -> Unit) {
        try {
            task()
            throw AssertionError("Expected $reason")
        } catch (e: AiException) {
            assertEquals(reason, e.reason)
            assertEquals(reason.name, e.message)
            assertNull(e.cause)
        }
    }

    @Test fun discoveryUsesTheExactBasePathAndNoChatBody() {
        for (suffix in listOf("", "/", "/chat/completions", "/chat/completions/")) {
            val request = modelsRequest(draft.copy(endpoint = draft.endpoint + suffix).chatUrl(), original)
            assertEquals("https://gateway.invalid/new-api/v1/models", request.url.toString())
            assertEquals("GET", request.method)
            assertNull(request.body)
            assertEquals("Bearer $original", request.header("Authorization"))
            assertEquals("no-store", request.header("Cache-Control"))
        }
        assertEquals("/models", modelsRequest(AiSettings().chatUrl(), original).url.encodedPath)
    }

    @Test fun onlySelectableIdsSurviveInServiceOrder() {
        val raw = """{"object":"list","data":[{"id":"vendor/a:2","owned_by":"vendor"},
            {"id":"other-1.3"},{"id":"vendor/a:2"},{"id":"<tag>"},{"id":"x\nz"}]}"""
        assertEquals(listOf("vendor/a:2", "other-1.3"), decodeModels(raw))
        assertTrue(decodeModels("""{"data":[]}""").isEmpty())
    }

    @Test fun rejectsBadEnvelopesWithoutExposingServerText() = runBlocking {
        for (bad in listOf("""{"error":"sensitive"}""", """{"data":null}""",
            """{"data":[{"id":"a","id":"b"}]}""", """{"data":[{"id":2}]}""",
            """{"data":[],"data":[]}""", """{"data":[{}]}""", """{"data":[]} {}""")) {
            expect(AiError.RESPONSE) { decodeModels(bad) }
        }
    }

    @Test fun limitsEvenDuplicatesBeforeDeduplication() = runBlocking {
        val many = List(2049) { """{"id":"one"}""" }.joinToString(",")
        expect(AiError.RESPONSE) { decodeModels("""{"data":[$many]}""") }
    }

    @Test fun draftOnlyNeedsUrlAndCredentialAndIsNeverPersisted() = runBlocking {
        val ai = service { url, key ->
            assertEquals(draft.chatUrl(), url)
            assertEquals(original, key)
            listOf("a")
        }
        val input = draft.copy(model = "", language = "")
        assertEquals(listOf("a"), ai.models(input, original))
        assertFalse(File(temp.root, "store").exists())
        assertFalse(ai.settings.value.hasKey)
    }

    @Test fun neverCarriesCredentialToAnotherHostOrPath() = runBlocking {
        val ai = service { _, key -> listOf(if (key == original) "original" else "replacement") }
        ai.save(draft, original)
        assertEquals(listOf("original"), ai.models(draft.copy(model = "")))
        val other = draft.copy(endpoint = "https://other.invalid/v1")
        expect(AiError.KEY) { ai.models(other) }
        expect(AiError.KEY) { ai.models(draft.copy(endpoint = draft.endpoint + "/other")) }
        expect(AiError.KEY) { ai.models(draft, "bad\nheader") }
        expect(AiError.CONFIG) { ai.models(draft.copy(endpoint = "http://gateway.invalid/v1"), original) }
        assertEquals(listOf("replacement"), ai.models(other, "new-fixture"))
        assertEquals(draft.endpoint, ai.settings.value.endpoint)
    }

    @Test fun dismissCancelsAndAllowsImmediateRetry() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val ai = service { _, _ ->
            if (started.complete(Unit)) awaitCancellation()
            listOf("next")
        }
        val first = async { ai.models(draft, original) }
        withTimeout(5000) { started.await() }
        expect(AiError.BUSY) { ai.models(draft, original) }
        first.cancelAndJoin()
        assertEquals(listOf("next"), ai.models(draft, original))
    }

    @Test fun keyRemovalCancelsInFlightDiscovery() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val ai = service { _, _ -> started.complete(Unit); awaitCancellation() }
        ai.save(draft, original)
        val first = async { ai.models(draft) }
        withTimeout(5000) { started.await() }
        ai.forgetKey()
        withTimeout(5000) { first.join() }
        assertTrue(first.isCancelled)
        expect(AiError.KEY) { ai.models(draft) }
    }
}
