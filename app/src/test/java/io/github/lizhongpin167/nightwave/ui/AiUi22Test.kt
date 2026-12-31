package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.lyrics.ai.*
import io.github.lizhongpin167.nightwave.lyrics.ai.AiSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiUi22Test {
    private val profile = AiSettings(endpoint = "https://example.invalid/v1", model = "studio/words", hasKey = true)

    @Test fun validationIdentifiesTheFirstFieldThatNeedsAttention() {
        val draft = AiServiceDraft(profile)
        draft.edit(profile.copy(endpoint = "http://example.invalid", model = "", language = ""))
        assertEquals(R.string.ai22_bad_url, draft.problem())
        draft.edit(profile.copy(model = "model id", language = ""))
        assertEquals(R.string.ai22_bad_model, draft.problem())
        draft.edit(profile.copy(language = "English"))
        assertEquals(R.string.ai22_bad_language, draft.problem())
        draft.edit(profile.copy(endpoint = "https://alternate.invalid/v1"))
        assertEquals(R.string.ai22_key_pending, draft.problem())
        assertEquals("", draft.secret)
    }

    @Test fun quickLanguagesAndCustomTagsDoNotEnableOrRevealCredentials() {
        val draft = AiServiceDraft(profile)
        listOf("zh-Hans", "en", "ja", "zh-Hant", " fr ").forEach { code ->
            draft.edit(profile.copy(language = code))
            assertNull(draft.problem())
            assertFalse(draft.settings.enabled)
            assertEquals("", draft.secret)
            assertEquals(code.trim(), draft.normalized.language)
        }
    }

    private class AiReview(input: List<AiRow>) {
        val rows = input.requestRows()
        val batches = rows.batches().size
        val hasRepeats = input.size != rows.size
    }

    @Test fun automaticPayloadCountsBatchesAfterDeduplication() {
        val first = List(32) { AiRow(it * 2, "Example text number $it") }
        val merged = first + AiRow(80, first.first().text)
        val review = AiReview(merged)
        assertEquals(first, review.rows)
        assertTrue(review.hasRepeats)
        assertEquals(1, review.batches)
        assertEquals(2, AiReview(merged + AiRow(90, "New input")).batches)
    }

    @Test fun automaticPayloadRespectsBatchCharacterLimitsAndExactText() {
        val rows = listOf(AiRow(1, "X".repeat(1250)), AiRow(10, "x".repeat(1250)))
        val review = AiReview(rows)
        assertEquals(rows, review.rows)
        assertFalse(review.hasRepeats)
        assertEquals(2, review.batches)
    }
}
