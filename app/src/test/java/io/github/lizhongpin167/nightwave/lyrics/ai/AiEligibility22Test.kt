package io.github.lizhongpin167.nightwave.lyrics.ai

import io.github.lizhongpin167.nightwave.data.LyricLine
import io.github.lizhongpin167.nightwave.lyrics.LyricResult
import io.github.lizhongpin167.nightwave.lyrics.LyricResult.Found
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiEligibility22Test {
    private val ready = AiSettings(enabled = true, hasKey = true)
    private val first = LyricLine(1000, "Sample A")
    private val second = LyricLine(2000, "Sample B")
    private val original = Found(listOf(first, second))

    @Test fun needsBothSwitchesAndKey() {
        for (enabled in listOf(true, false)) for (visible in listOf(true, false)) {
            assertFalse(eligibleForAi22(ready.copy(enabled = enabled, hasKey = false), visible, original))
            if (!enabled || !visible) assertFalse(eligibleForAi22(ready.copy(enabled = enabled), visible, original))
        }
        assertTrue(eligibleForAi22(ready, true, original))
    }

    @Test fun neverOffersWhileLoadingOrWhenLyricsAreUnavailable() {
        assertFalse(eligibleForAi22(ready, true, null))
        assertFalse(eligibleForAi22(ready, true, LyricResult.None))
        assertFalse(eligibleForAi22(ready, true, LyricResult.Unavailable))
    }

    @Test fun anyPlatformTranslationBlocksTheWholeSong() {
        val a = first.copy(translation = "译文甲")
        val b = second.copy(translation = "译文乙")
        assertFalse(eligibleForAi22(ready, true, Found(listOf(a, second))))
        assertFalse(eligibleForAi22(ready, true, Found(listOf(first, b))))
        assertFalse(eligibleForAi22(ready, true, Found(listOf(a, b))))
    }

    @Test fun blankTranslationsAndRomanizationStillAllowTranslation() {
        val line = first.copy(translation = " \t ", romanization = "Example")
        assertTrue(eligibleForAi22(ready, true, Found(listOf(line, second))))
    }

    @Test fun acceptsUntimedTextButNotAnEmptyResult() {
        assertTrue(eligibleForAi22(ready, true, Found(emptyList(), "Sample A")))
        assertFalse(eligibleForAi22(ready, true, Found(emptyList())))
        assertFalse(eligibleForAi22(ready, true, Found(listOf(first.copy(text = " ")))))
    }
}
