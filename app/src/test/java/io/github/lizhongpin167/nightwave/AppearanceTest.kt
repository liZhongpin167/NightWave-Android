package io.github.lizhongpin167.nightwave

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.readAppearance
import io.github.lizhongpin167.nightwave.data.withStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppearanceTest {
    @Test fun missingPreferencesUseOneDpNavigationBlurAndBlurSurroundingLyrics() {
        val defaults = mutablePreferencesOf().readAppearance()
        assertEquals(Appearance(), defaults)
        assertEquals(1f, defaults.navigationBlur, 0f)
        assertTrue(defaults.lyricNeighborBlur)
    }

    @Test fun oldNavigationValuesSurviveAndLyricBlurCanBeDisabledIndependently() {
        for (blur in listOf(0f, 7.5f, 20f, 32f)) {
            val stored = mutablePreferencesOf(floatPreferencesKey("navigationBlur") to blur)
            assertEquals(blur, stored.readAppearance().navigationBlur, 0f)
            stored[booleanPreferencesKey("lyricNeighborBlur")] = false
            val appearance = stored.readAppearance()
            assertFalse(appearance.lyricNeighborBlur)
            assertTrue(appearance.lyricGlow)
            assertEquals(blur, appearance.navigationBlur, 0f)
        }
    }

    @Test fun oldMiuixFlowBecomesWhite() {
        assertEquals("mono_light", Appearance(uiStyle = "miuix", theme = "flow").withStyle().theme)
    }

    @Test fun switchingToMiuixSelectsAnAvailableTheme() {
        assertEquals("mono_light", Appearance(theme = "flow").withStyle("miuix").theme)
        assertEquals("mono_dark", Appearance(theme = "mono_dark").withStyle("miuix").theme)
    }

    @Test fun glassKeepsAllThreeThemes() {
        for (theme in listOf("flow", "mono_light", "mono_dark")) {
            assertEquals(theme, Appearance(theme = theme).withStyle("glass").theme)
        }
    }
}
