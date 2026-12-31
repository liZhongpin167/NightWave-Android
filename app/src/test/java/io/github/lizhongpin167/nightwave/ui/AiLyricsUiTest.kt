package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.lyrics.ai.AiSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiLyricsUiTest {
    private val saved = AiSettings(enabled = true, endpoint = "https://example.invalid/v1", hasKey = true)

    @Test fun openingTheEditorDoesNotEnableTranslationOrRevealCredentials() {
        val first = AiServiceDraft(AiSettings())
        assertFalse(first.settings.enabled)
        assertFalse(first.reuseKey)
        val draft = AiServiceDraft(saved)
        assertEquals("", draft.secret)
        assertTrue(draft.reuseKey)
        draft.edit(saved.copy(model = "  new-model ", language = " en "))
        assertEquals(saved.copy(model = "new-model", language = "en"), draft.normalized)
        assertEquals("", draft.secret)
    }

    @Test fun retainedTypedKeyNeedsConsentOrReplacementForAnotherEndpoint() {
        val draft = AiServiceDraft(saved)
        draft.secret = "unsaved"
        draft.edit(saved.copy(endpoint = "https://example.invalid/other"))
        assertEquals("unsaved", draft.secret)
        assertTrue(draft.pendingKey)
        assertFalse(draft.reuseKey)
        assertFalse(draft.normalized.hasKey)
        draft.secret = "different"
        assertFalse(draft.pendingKey)
        draft.edit(saved.copy(endpoint = "https://other.invalid/v1"))
        assertEquals("different", draft.secret)
        assertTrue(draft.pendingKey)
        assertFalse(draft.reuseKey)
        draft.edit(saved)
        assertTrue(draft.reuseKey)
        assertEquals("", draft.secret)
    }

    @Test fun newServiceDoesNotInheritKeyOrEndpoint() {
        val draft = saved.draftForNewService()
        assertTrue(draft.endpoint.isEmpty())
        assertFalse(draft.hasKey)
        assertTrue(draft.profileId != saved.profileId)
    }

    @Test fun editingAServiceDoesNotPersistConsent() {
        val draft = AiServiceDraft(saved.copy(enabled = false))
        draft.edit(draft.settings.copy(name = "Example"))
        assertFalse(draft.normalized.enabled)
    }
}
