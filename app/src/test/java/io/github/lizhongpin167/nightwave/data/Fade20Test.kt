package io.github.lizhongpin167.nightwave.data

import androidx.datastore.preferences.core.*
import org.junit.Assert.*
import org.junit.Test

class Fade20Test {
    @Test fun remembersLastNonZeroFadeAcrossRestart() {
        val prefs = mutablePreferencesOf(intPreferencesKey("fadeSeconds") to 8)
        val old = prefs.readAppearance()
        prefs.applyEffects(old, old.enableFade(false))
        val off = prefs.readAppearance()
        assertEquals(0, off.fadeSeconds)
        prefs.applyEffects(off, off.copy(preload = !off.preload))
        val restarted = prefs.readAppearance()
        prefs.applyEffects(restarted, restarted.enableFade(true))
        assertEquals(8, prefs.readAppearance().fadeSeconds)
    }
    @Test fun disabledBeforeUpgradeStaysDisabled() {
        val off = preferencesOf(intPreferencesKey("fadeSeconds") to 0).readAppearance()
        assertEquals(0, off.fadeSeconds)
        assertEquals(DEFAULT_FADE_SECONDS, off.enableFade(true).fadeSeconds)
    }
}
