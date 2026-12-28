package io.github.lizhongpin167.nightwave.ui

import androidx.compose.ui.graphics.Color
import io.github.lizhongpin167.nightwave.data.Appearance
import org.junit.Assert.*
import org.junit.Test

class DockLightTest {
    private fun tones(vararg bins: Pair<Int, Float>) =
        coverTones(FloatArray(12).apply { bins.forEach { (i, w) -> this[i] = w } }, 2304)!!

    @Test fun transparentAndGrey() {
        assertNull(coverTones(FloatArray(12), 0))
        assertEquals(Color(0xffe1e4e8), tones().accent)
        assertEquals(tones().lead, tones(5 to 7f).lead)
    }

    @Test fun blueAndAmberShareTheDock() {
        val pair = tones(7 to 550f, 6 to 450f, 1 to 200f)
        assertTrue(pair.lead.blue > pair.lead.red)
        assertTrue(pair.echo.red > pair.echo.blue)
        assertEquals(Color.hsv(225f, .54f, .98f), pair.accent)
    }

    @Test fun avoidNoiseAndWraparound() {
        val solo = tones(0 to 500f)
        assertEquals(solo, tones(0 to 500f, 11 to 400f, 5 to 80f))
        assertNotEquals(solo.lead, solo.echo)
    }

    @Test fun optOutAndNeutralStyles() {
        val glass = Appearance()
        for (a in listOf(glass.copy(uiStyle = "miuix"), glass.copy(theme = "mono_light"),
            glass.copy(theme = "mono_dark"), glass.copy(liquidNavigation = false),
            glass.copy(artOpacity = 0f))) assertEquals(0f, a.dockIntensity(), 0f)
    }

    @Test fun opacityAndBrightnessRespectControls() {
        val glass = Appearance(brightness = 1f)
        assertEquals(1f, glass.dockIntensity(), .001f)
        assertEquals(.5f, glass.copy(artOpacity = .5f).dockIntensity(), .001f)
        assertTrue(glass.copy(brightness = 0f).dockIntensity() < glass.dockIntensity())
        assertEquals(glass.dockIntensity(), glass.copy(accentIndex = 3, coverSeekColor = false).dockIntensity(), 0f)
    }
}
