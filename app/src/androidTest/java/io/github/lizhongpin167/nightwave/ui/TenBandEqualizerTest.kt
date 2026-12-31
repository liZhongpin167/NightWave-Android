package io.github.lizhongpin167.nightwave.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.test.platform.app.InstrumentationRegistry
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.applyEffects
import io.github.lizhongpin167.nightwave.data.readAppearance
import io.github.lizhongpin167.nightwave.data.withEqGain
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class TenBandEqualizerTest {
    @get:Rule val compose = createComposeRule()

    @Test fun chineseControls() = adjustAndReset(Language.ZH, "均衡器", "重置均衡器")
    @Test fun englishControls() = adjustAndReset(Language.EN, "Equalizer", "Reset equalizer")

    private fun adjustAndReset(language: Language, title: String, reset: String) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(app.resources.configuration).apply {
            setLocale(Locale.forLanguageTag(language.tag))
        }
        val ui = UiLanguage(language, language, app.createConfigurationContext(config).resources) {}
        val initial = Appearance(level = true, preload = false, fadeSeconds = 6)
        val prefs = mutablePreferencesOf().apply { applyEffects(null, initial) }
        val page = mutableStateOf<Appearance?>(prefs.readAppearance())
        compose.setContent {
            CompositionLocalProvider(LocalLanguage provides ui) {
                MaterialTheme {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        page.value?.let { current ->
                            TenBandEqualizer(current) { updated ->
                                prefs.applyEffects(current, updated)
                                page.value = prefs.readAppearance()
                            }
                        }
                    }
                }
            }
        }
        compose.onNodeWithText(title).assertExists()
        compose.onNodeWithText("±9 dB", substring = true).assertDoesNotExist()
        compose.onNodeWithText(reset).assertIsNotEnabled()
        for (label in listOf("31 Hz", "63 Hz", "125 Hz", "250 Hz", "500 Hz",
            "1 kHz", "2 kHz", "4 kHz", "8 kHz", "16 kHz")) {
            compose.onNodeWithContentDescription(label).assertExists()
        }
        compose.onNodeWithContentDescription("16 kHz").performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(5f) }
        compose.runOnIdle {
            assertEquals(initial.withEqGain(16000, 5), prefs.readAppearance())
            page.value = null
        }
        compose.onNodeWithText(title).assertDoesNotExist()
        compose.runOnIdle { page.value = prefs.readAppearance() }
        compose.onNodeWithText("+5 dB").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(reset).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(initial, prefs.readAppearance()) }
        compose.onNodeWithText("+5 dB").assertDoesNotExist()
        compose.onNodeWithText(reset).assertIsNotEnabled()
    }
}
