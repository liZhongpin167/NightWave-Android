package io.github.lizhongpin167.nightwave.lyrics.ai

import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.lyrics.LyricResult.Found
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AiProfiles22Test {
    @get:Rule val temp = TemporaryFolder()
    private val config: File get() = File(temp.root, "profile.json")
    private val primary = AiSettings(enabled = true, endpoint = "https://gateway.invalid/v1", model = "fixture")
    private val second = primary.copy(profileId = "lab_2-A", name = "备用")
    private val keyA = "fixture-key-a"
    private val keyB = "fixture-key-b"
    private val track = Track("recording", "local", path = "sample", title = "Example")
    private val base = Found(emptyList(), "Sample line")
    private val calls = mutableListOf<Pair<HttpUrl, String>>()

    // Only these two invented credentials can be recovered, and only under their original AAD.
    private val protection = object : KeyProtection {
        override fun seal(site: String, key: String) = fingerprint(site, key)
        override fun open(site: String, sealedKey: String) =
            listOf(keyA, keyB).single { seal(site, it) == sealedKey }
    }

    private fun service(beforeReply: suspend () -> Unit = {}) = AiLyrics(AiStore(temp.root, protection),
        object : AiChat {
            override suspend fun complete(url: HttpUrl, key: String, model: String, language: String,
                                          rows: List<AiRow>): List<AiAnswer> {
                calls.add(url to key)
                beforeReply()
                return rows.map { AiAnswer(it.id, "译文 ${calls.size}") }
            }
            override suspend fun models(url: HttpUrl, key: String): List<String> {
                calls.add(url to key)
                return listOf("fixture")
            }
        }) { it.id }

    private suspend fun expect(reason: AiError, task: suspend () -> Unit) {
        try {
            task()
            throw AssertionError("Expected $reason")
        } catch (e: AiException) {
            assertEquals(reason, e.reason)
        }
    }

    @Test fun failedServiceDoesNotRetryUponImmediateReentry() = runBlocking {
        val ai = service { fail(AiError.QUOTA) }
        ai.save(primary, keyA)
        expect(AiError.QUOTA) { ai.automatic(track, base, true, ai.settings.value, ai.revision.value) }
        assertNull(ai.automatic(track, base, true, ai.settings.value, ai.revision.value))
        assertEquals(1, calls.size)
        ai.save(second, keyB)
        expect(AiError.QUOTA) { ai.automatic(track, base, true, ai.settings.value, ai.revision.value) }
        assertEquals(2, calls.size)
    }

    @Test fun failedSongDoesNotBlockTheNextSongEvenWithIdenticalOriginalText() = runBlocking {
        val ai = service { if (calls.size == 1) fail(AiError.RESPONSE) }
        ai.save(primary, keyA)
        val profile = ai.settings.value
        val epoch = ai.revision.value
        expect(AiError.RESPONSE) { ai.automatic(track, base, true, profile, epoch) }
        val second = track.copy(id = "recording-B")
        assertEquals("Sample line\n译文 2", ai.automatic(second, base, true, profile, epoch)?.plain)
        assertNull(ai.automatic(track, base, true, profile, epoch))
        assertEquals(2, calls.size)
    }

    @Test fun oldManualToggleCannotTriggerAutomaticBilling() = runBlocking {
        service().save(primary, keyA)
        val old = JSONObject(config.readText()).apply { remove("autoConsent") }
        config.writeText(old.toString())
        val ai = service()
        assertFalse(ai.settings.value.enabled)
        assertTrue(ai.settings.value.hasKey)
        assertNull(ai.automatic(track, base, true, ai.settings.value, ai.revision.value))
        assertTrue(calls.isEmpty())
    }

    @Test fun automaticRespectsDisplayAndConsentAndUsesTheCacheAfterRestart() = runBlocking {
        val ai = service()
        ai.save(primary, keyA)
        val profile = ai.settings.value
        val epoch = ai.revision.value
        assertNull(ai.automatic(track, base, false, profile, epoch))
        assertNull(ai.automatic(track, base, true, profile, epoch + 1))
        assertTrue(calls.isEmpty())
        val translated = ai.automatic(track, base, true, profile, epoch)
        assertNotNull(translated)
        assertEquals(1, calls.size)
        val next = service()
        assertEquals(translated, next.automatic(track, base, true, next.settings.value, next.revision.value))
        next.save(next.settings.value.copy(enabled = false))
        assertNull(next.automatic(track, base, true, next.settings.value, next.revision.value))
        assertEquals(1, calls.size)
    }

    @Test fun legacyProfileAndPaidLayerSurviveFirstEditAndRestart() = runBlocking {
        val oldUrl = "https://gateway.invalid/v1/chat/completions"
        val legacy = JSONObject().put("enabled", true).put("endpoint", primary.endpoint)
            .put("model", primary.model).put("language", primary.language)
            .put("sealed", protection.seal(oldUrl, keyA)).toString()
        config.writeText(legacy)
        // Build the original v1 filename independently of the new layerId implementation.
        val id = fingerprint("translation-v1", track.id, oldUrl, primary.model, primary.language,
            "plain", "0", base.plain, "")
        File(temp.root, "$id.json").writeText("""{"rows":[{"id":0,"translation":"旧译文"}]}""")
        val ai = service()
        assertEquals(primary.copy(enabled = false, hasKey = true), ai.settings.value)
        assertEquals(listOf(ai.settings.value), ai.savedProfiles.value)
        assertNull(ai.automatic(track, base, true, ai.settings.value, ai.revision.value))
        assertTrue(calls.isEmpty())
        assertEquals(legacy, config.readText())
        ai.save(ai.settings.value.copy(enabled = true))
        assertEquals("Sample line\n旧译文", ai.cached(track, base)?.plain)

        ai.save(second, keyB)
        val migrated = JSONObject(config.readText())
        assertEquals(2, migrated.getInt("version"))
        assertEquals(second.profileId, migrated.getString("active"))
        assertEquals(2, migrated.getJSONArray("profiles").length())
        val reopened = service()
        assertEquals(second.copy(hasKey = true), reopened.settings.value)
        assertNull(reopened.cached(track, base))
        reopened.activate("primary")
        assertEquals("Sample line\n旧译文", reopened.cached(track, base)?.plain)
        reopened.test(reopened.settings.value)
        assertEquals(listOf(primary.chatUrl() to keyA), calls)
    }

    @Test fun sameEndpointNeverSharesCredentialsBetweenIds() = runBlocking {
        val ai = service()
        assertTrue(ai.savedProfiles.value.isEmpty())
        ai.save(primary, keyA)
        val copied = ai.settings.value.copy(profileId = second.profileId, reuseFrom = primary.endpoint)
        expect(AiError.KEY) { ai.test(copied) }
        expect(AiError.KEY) { ai.models(copied) }
        expect(AiError.KEY) { ai.save(copied) }
        assertTrue(calls.isEmpty())
        ai.save(second, keyB)
        val raw = config.readText()
        assertFalse(raw.contains(keyA) || raw.contains(keyB))
        assertTrue(raw.contains(protection.seal("profile:${second.profileId}\n${second.chatUrl()}", keyB)))
        val reopened = service()
        reopened.test(primary)
        reopened.models(second)
        reopened.activate("primary")
        reopened.test(second)
        reopened.models(primary)
        assertEquals(listOf(keyA, keyB, keyB, keyA), calls.map { it.second })
        assertEquals("primary", service().settings.value.profileId)
    }

    @Test fun changingHostPathOrPortRequiresExactOneTimeReuseAndResealsTheKey() = runBlocking {
        service().save(second, keyB)
        for (endpoint in listOf("https://other.invalid/v1", "https://other.invalid/v2",
                                "https://other.invalid:8443/v2")) {
            val ai = service()
            val prior = ai.settings.value
            val draft = prior.copy(endpoint = endpoint)
            val before = config.readText()
            calls.clear()
            for (unapproved in listOf(draft, draft.copy(reuseFrom = prior.endpoint.substringBeforeLast('/')))) {
                expect(AiError.KEY) { ai.test(unapproved) }
                expect(AiError.KEY) { ai.models(unapproved) }
                expect(AiError.KEY) { ai.save(unapproved) }
            }
            assertTrue(calls.isEmpty())
            val approved = draft.copy(reuseFrom = prior.endpoint)
            ai.test(approved)
            ai.models(approved)
            assertEquals(before, config.readText())
            ai.save(approved)
            assertNull(ai.settings.value.reuseFrom)
            assertNull(ai.savedProfiles.value.single().reuseFrom)
            assertFalse(config.readText().contains("reuseFrom"))
            val reopened = service()
            assertEquals(endpoint, reopened.settings.value.endpoint)
            reopened.test(reopened.settings.value)
            expect(AiError.KEY) { reopened.test(approved.copy(endpoint = endpoint + "/new")) }
            assertEquals(List(3) { draft.chatUrl() to keyB }, calls)
        }
    }

    @Test fun rotatingKeyOrSwitchingInvalidatesEarlierEndpointApproval() = runBlocking {
        val ai = service()
        ai.save(second, keyB)
        ai.save(primary, keyA)
        fun approvedDraft() = ai.settings.value.copy(endpoint = "https://other.invalid/v1",
            reuseFrom = primary.endpoint)
        suspend fun reject(obsolete: AiSettings) {
            val before = config.readText()
            expect(AiError.STALE) { ai.models(obsolete) }
            expect(AiError.STALE) { ai.test(obsolete) }
            expect(AiError.STALE) { ai.save(obsolete) }
            assertTrue(calls.isEmpty())
            assertEquals(before, config.readText())
        }
        val beforeRotation = approvedDraft()
        ai.save(primary, keyB)
        reject(beforeRotation)
        val beforeSwitch = approvedDraft()
        ai.activate(second.profileId)
        ai.activate("primary")
        reject(beforeSwitch)
        val fresh = approvedDraft()
        ai.test(fresh)
        assertEquals(listOf(fresh.chatUrl() to keyB), calls)
    }

    @Test fun activationKeepsTheGlobalSwitchOffUntilExplicitlyEnabled() = runBlocking {
        val ai = service()
        ai.save(primary, keyA)
        ai.save(second.copy(enabled = false), keyB)
        ai.activate("primary")
        assertFalse(ai.settings.value.enabled)
        ai.save(primary)
        ai.activate(second.profileId)
        assertTrue(ai.settings.value.enabled)
        ai.forgetKey()
        assertFalse(ai.settings.value.enabled)
        val reopened = service()
        assertFalse(reopened.settings.value.hasKey)
        expect(AiError.KEY) { reopened.test(second) }
        reopened.test(primary)
        assertEquals(listOf(primary.chatUrl() to keyA), calls)
        reopened.save(primary)
        reopened.activate(second.profileId)
        assertFalse(reopened.settings.value.enabled)
        assertFalse(service().settings.value.enabled)
    }

    @Test fun deletingInactiveActiveAndFinalProfilePreservesOnlyTheRemainingEntries() = runBlocking {
        val ai = service()
        ai.save(primary, keyA)
        ai.save(second, keyB)
        ai.save(primary.copy(profileId = "third"), keyA)
        ai.deleteProfile(second.profileId)
        assertEquals("third", ai.settings.value.profileId)
        assertTrue(ai.settings.value.enabled)
        ai.save(second, keyB)
        ai.deleteProfile(second.profileId)
        val reopened = service()
        assertEquals(listOf("primary", "third"), reopened.savedProfiles.value.map { it.profileId })
        assertEquals("primary", reopened.settings.value.profileId)
        assertTrue(reopened.settings.value.hasKey)
        assertFalse(reopened.settings.value.enabled)
        expect(AiError.CONFIG) { reopened.activate(second.profileId) }
        expect(AiError.CONFIG) { reopened.deleteProfile(second.profileId) }
        expect(AiError.KEY) { reopened.test(second) }
        reopened.deleteProfile("third")
        reopened.deleteProfile("primary")
        assertTrue(reopened.savedProfiles.value.isEmpty())
        assertEquals(AiSettings(), service().settings.value)
    }

    @Test fun consentAndClearingAreScopedEvenWhenOnlyTheIdDiffers() = runBlocking {
        val ai = service()
        ai.save(primary, keyA)
        val consent = ai.settings.value
        val oldId = ai.confirmationId(track, base, consent)
        val original = ai.translate(track, base, true, consent)
        ai.save(primary.copy(profileId = second.profileId), keyA)
        val current = ai.settings.value
        assertNotEquals(oldId, ai.confirmationId(track, base, current))
        expect(AiError.STALE) { ai.translate(track, base, true, consent) }
        expect(AiError.STALE) { ai.translate(track, base, true, current, expectedId = oldId) }
        expect(AiError.STALE) { ai.remove(track, base, oldId) }
        assertNull(ai.cached(track, base))
        val other = ai.translate(track, base, true, current)
        assertNotEquals(original, other)
        val reopened = service()
        assertEquals(other, reopened.cached(track, base))
        reopened.activate("primary")
        assertEquals(original, reopened.cached(track, base))
        reopened.clear()
        assertNull(reopened.cached(track, base))
        reopened.activate(second.profileId)
        assertEquals(other, reopened.cached(track, base))
        reopened.clear()
        assertNull(service().cached(track, base))
        assertEquals(2, calls.size)
    }

    @Test fun switchingCancelsPendingTranslationAndSwitchingBackDoesNotReviveConsent() = runBlocking {
        withTimeout(5000L) {
            val started = CompletableDeferred<Unit>()
            val ai = service { started.complete(Unit); awaitCancellation() }
            ai.save(second, keyB)
            ai.save(primary, keyA)
            val consent = ai.settings.value
            val request = async { ai.translate(track, base, true, consent) }
            started.await()
            ai.activate(second.profileId)
            request.join()
            assertTrue(request.isCancelled)
            assertNull(ai.cached(track, base))
            ai.activate("primary")
            expect(AiError.STALE) { ai.translate(track, base, true, consent) }
            assertNull(ai.cached(track, base))
            assertEquals(1, calls.size)
        }
    }

    @Test fun invalidIdsAndCapacityFailuresDoNotReplaceSavedProfiles() = runBlocking {
        val ai = service()
        for (id in listOf("", "a/b", "a b", "a".repeat(65))) {
            expect(AiError.CONFIG) { ai.save(primary.copy(profileId = id), keyA) }
        }
        for (name in listOf("x".repeat(41), "a\nb")) {
            expect(AiError.CONFIG) { ai.save(primary.copy(name = name), keyA) }
        }
        assertFalse(config.exists())
        val first = primary.copy(profileId = "A".repeat(64))
        ai.save(first, keyA)
        repeat(99) { ai.save(primary.copy(profileId = "p$it", enabled = false)) }
        ai.save(first.copy(name = "  编辑  "))
        val before = config.readText()
        expect(AiError.LIMIT) { ai.save(second, keyB) }
        assertEquals(before, config.readText())
        val reopened = service()
        assertEquals(100, reopened.savedProfiles.value.size)
        assertEquals(first.copy(name = "编辑", hasKey = true), reopened.settings.value)
    }
}
