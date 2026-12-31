package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.lyrics.ai.AiSettings
import org.junit.Assert.*
import org.junit.Test

class AiProfilesUi22Test {
    private val saved = AiSettings(enabled = true, endpoint = "https://example.invalid/v1",
        model = "model-a", language = "en", hasKey = true, name = "My service")
    private val other = "https://example.invalid/v2"

    @Test fun addKeepsPreferencesButNeverCopiesTheSourceKeyOrIdentity() {
        val fresh = saved.draftForNewService()
        assertNotEquals(saved.profileId, fresh.profileId)
        assertNotEquals(saved.draftForNewService().profileId, fresh.profileId)
        assertEquals(AiSettings(profileId = fresh.profileId, enabled = true, language = "en",
            endpoint = "", model = ""), fresh)
        val draft = AiServiceDraft(fresh)
        draft.edit(fresh.copy(endpoint = saved.endpoint, model = "model-b"))
        assertEquals(R.string.ai20_key_needed, draft.lookupProblem())
        draft.edit(saved)
        assertEquals(fresh.profileId, draft.normalized.profileId)
        assertEquals("model-b", draft.normalized.model)
        assertEquals(R.string.ai20_key_needed, draft.problem())
    }

    @Test fun blankLabelUsesHostAndInvalidNamesAreRejected() {
        assertEquals("example.invalid", saved.copy(name = " ").serviceLabel())
        val draft = AiServiceDraft(saved)
        draft.edit(saved.copy(name = "  " + "a".repeat(40) + "  "))
        assertNull(draft.problem())
        assertEquals("a".repeat(40), draft.normalized.serviceLabel())
        for (name in listOf("a".repeat(41), "a\nb", "a\u202Eb")) {
            draft.edit(saved.copy(name = name))
            assertEquals(R.string.ai22_bad_name, draft.problem())
            assertEquals(R.string.ai22_bad_name, draft.lookupProblem())
        }
    }

    @Test fun savedKeyMayOnlyFollowAnExplicitlyConfirmedExactAddress() {
        val draft = AiServiceDraft(saved)
        draft.edit(saved.copy(endpoint = other))
        draft.approve(saved.endpoint)
        assertEquals(R.string.ai22_key_pending, draft.lookupProblem())
        assertEquals(R.string.ai22_key_pending, draft.problem())
        assertNull(draft.normalized.reuseFrom)
        draft.approve(other)
        assertEquals("", draft.secret)
        assertEquals(saved.endpoint, draft.normalized.reuseFrom)
        assertNull(draft.problem())
        assertNull(draft.lookupProblem())
        draft.edit(saved.copy(endpoint = other + "/"))
        assertTrue(draft.pendingKey)
        assertNull(draft.normalized.reuseFrom)
        draft.edit(saved)
        assertEquals(saved, draft.normalized)
    }

    @Test fun typedKeyOnlyFollowsItsApprovedNewDestination() {
        val fresh = saved.copy(hasKey = false)
        val draft = AiServiceDraft(fresh)
        draft.secret = "sample"
        draft.edit(fresh.copy(endpoint = other))
        assertEquals("sample", draft.secret)
        assertEquals(R.string.ai22_key_pending, draft.problem())
        assertEquals(R.string.ai22_key_pending, draft.lookupProblem())
        draft.approve(other)
        assertNull(draft.normalized.reuseFrom)
        assertFalse(draft.reuseKey)
        assertNull(draft.problem())
        assertEquals("sample", draft.secret)
        draft.edit(fresh.copy(endpoint = other + "/third"))
        assertTrue(draft.pendingKey)
        assertTrue(draft.paste("replacement"))
        assertNull(draft.problem())
        assertNull(draft.normalized.reuseFrom)
    }

    @Test fun returnToOriginalRestoresSavedKeyWithoutMovingTheReplacement() {
        val draft = AiServiceDraft(saved)
        draft.edit(saved.copy(endpoint = other))
        assertTrue(draft.paste("new-key"))
        draft.edit(saved)
        assertTrue(draft.reuseKey)
        assertEquals("", draft.secret)
        draft.edit(saved.copy(endpoint = other))
        assertEquals("new-key", draft.secret)
        assertNull(draft.problem())
        assertFalse(draft.reuseKey)
    }

    @Test fun invalidAddressCannotBeApproved() {
        val draft = AiServiceDraft(saved)
        val invalid = "http://example.invalid/v1"
        draft.edit(saved.copy(endpoint = invalid))
        draft.approve(invalid)
        assertTrue(draft.pendingKey)
        assertNull(draft.normalized.reuseFrom)
        assertEquals(R.string.ai22_bad_url, draft.problem())
        assertEquals(R.string.ai22_bad_url, draft.lookupProblem())
    }
}
