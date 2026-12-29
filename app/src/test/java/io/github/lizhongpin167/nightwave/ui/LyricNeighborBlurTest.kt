package io.github.lizhongpin167.nightwave.ui

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.readAppearance
import org.junit.Assert.*
import org.junit.Test

class LyricNeighborBlurTest {
    @Test fun freshAndUpgradedProfilesDefaultToBlurIndependentlyOfGlow() {
        assertTrue(Appearance().lyricNeighborBlur)
        val stored = mutablePreferencesOf(booleanPreferencesKey("lyricGlow") to false)
        assertTrue(stored.readAppearance().lyricNeighborBlur)
        for (enabled in listOf(false, true)) {
            stored[booleanPreferencesKey("lyricNeighborBlur")] = enabled
            val style = stored.readAppearance()
            assertEquals(enabled, style.lyricNeighborBlur)
            assertFalse(style.lyricGlow)
        }
    }

    @Test fun focusMovesWithoutBlurringTheCurrentCue() {
        for (active in 0..4) {
            for (index in 0..4) {
                assertEquals("index=$index active=$active", index != active,
                    shouldBlurLyric(index, active, browsing = false, enabled = true))
            }
        }
    }

    @Test fun browsingDisabledEffectAndPreRollKeepEveryCueSharp() {
        for (index in 0..4) {
            assertFalse(shouldBlurLyric(index, 2, browsing = true, enabled = true))
            assertFalse(shouldBlurLyric(index, 2, browsing = false, enabled = false))
            assertFalse(shouldBlurLyric(index, -1, browsing = false, enabled = true))
        }
    }
}
