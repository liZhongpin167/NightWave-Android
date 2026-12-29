package io.github.lizhongpin167.nightwave

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.readAppearance
import io.github.lizhongpin167.nightwave.ui.NightMotion
import org.junit.Assert.*
import org.junit.Test

class PlayerTime110Test {
    @Test fun oldTimingAndPopInKeysAreIgnored() {
        val stored = mutablePreferencesOf()
        assertEquals(Appearance(), stored.readAppearance())
        assertEquals(450, Appearance().playerTransitionMs)
        stored[booleanPreferencesKey("playerPopIn")] = true
        stored[booleanPreferencesKey("tideTiming")] = true
        stored[booleanPreferencesKey("playerTiming110")] = true
        for (old in listOf(200, 400, 420, 480, 520, 640, 720, 800)) {
            stored[intPreferencesKey("playerTransitionMs")] = old
            val appearance = stored.readAppearance()
            assertEquals(450, appearance.playerTransitionMs)
            assertFalse(appearance.playerPopIn)
        }
    }

    @Test fun playerHasRoomToMoveAfterFirstQuarter() {
        val curve = NightMotion.Player
        assertTrue(curve.transform(.25f) in .2f.. .44f)
        assertTrue(curve.transform(.25f) < NightMotion.Smooth.transform(.25f))
        assertTrue(curve.transform(.5f) in .56f.. .86f)
        assertTrue((0..99).all { curve.transform(it/100f) <= curve.transform((it+1)/100f) })
        val duration = Appearance().playerTransitionMs
        assertEquals(450, NightMotion(true).duration(duration))
        assertEquals(150, NightMotion(true, true).duration(duration))
        assertEquals(0, NightMotion(false).duration(duration))
    }
}
