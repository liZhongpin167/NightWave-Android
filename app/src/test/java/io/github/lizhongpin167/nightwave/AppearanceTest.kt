package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.withStyle
import org.junit.Assert.assertEquals
import org.junit.Test

class AppearanceTest {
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
