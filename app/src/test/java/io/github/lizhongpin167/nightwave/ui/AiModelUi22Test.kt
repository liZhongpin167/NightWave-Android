package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.lyrics.ai.AiSettings
import org.junit.Assert.*
import org.junit.Test

class AiModelUi22Test {
    private val base = AiSettings(endpoint = "https://example.invalid/service/v1", model = "", language = "")

    @Test fun pasteTrimsEdgesAndResetsRevealEvenForTheSameText() {
        val draft = AiServiceDraft(base)
        assertTrue(draft.paste("  dummy-token\r\n"))
        assertEquals("dummy-token", draft.secret)
        assertTrue(draft.paste("dummy-token"))
        assertEquals(2, draft.pasteRevision)
        assertFalse(draft.normalized.hasKey)
    }

    @Test fun pasteStripsOnlyOuterClipboardMarkersAndNeverMergesKeys() {
        val draft = AiServiceDraft(base)
        assertTrue(draft.paste("\uFEFF dummy-token\r\n\u200B"))
        assertEquals("dummy-token", draft.secret)
        assertFalse(draft.paste("first\u200Bsecond"))
        assertFalse(draft.paste("first\r\nsecond"))
        assertEquals("dummy-token", draft.secret)
        assertEquals(1, draft.pasteRevision)
    }

    @Test fun unreadableOrInvalidClipboardDoesNotReplaceTheDraft() {
        val draft = AiServiceDraft(base)
        draft.secret = "old"
        listOf(null, "", "  ", "one\ntwo", "two words", "x".repeat(4097), "x\u202Et").forEach {
            assertFalse(draft.paste(it))
            assertEquals("old", draft.secret)
        }
        assertEquals(0, draft.pasteRevision)
    }

    @Test fun modelLookupNeedsOnlyTheEndpointAndItsOwnKey() {
        val draft = AiServiceDraft(base.copy(hasKey = true))
        assertNull(draft.lookupProblem())
        assertEquals(R.string.ai22_bad_model, draft.problem())
        draft.edit(base.copy(endpoint = "https://another.invalid"))
        assertEquals(R.string.ai22_key_pending, draft.lookupProblem())
        draft.paste("dummy-token")
        assertNull(draft.lookupProblem())
        draft.edit(base.copy(endpoint = "http://example.invalid"))
        assertEquals(R.string.ai22_bad_url, draft.lookupProblem())
        assertEquals("dummy-token", draft.secret)
    }

    @Test fun editsAndCancellationRejectEvenAnIdenticalLateResponse() {
        val draft = AiServiceDraft(base)
        draft.secret = "old"
        val first = draft.beginLookup()
        assertTrue(draft.accepts(first))
        draft.edit(base.copy(model = "manual"))
        draft.edit(base)
        assertFalse(draft.accepts(first))
        val second = draft.beginLookup()
        draft.paste("replacement")
        assertFalse(draft.accepts(second))
        val third = draft.beginLookup()
        draft.invalidateLookup()
        assertFalse(draft.accepts(third))
        val fourth = draft.beginLookup()
        val fifth = draft.beginLookup()
        assertFalse(draft.accepts(fourth))
        assertTrue(draft.accepts(fifth))
    }
}
