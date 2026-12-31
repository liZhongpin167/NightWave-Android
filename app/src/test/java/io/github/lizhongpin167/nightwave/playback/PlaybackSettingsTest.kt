package io.github.lizhongpin167.nightwave.playback

import androidx.datastore.preferences.core.*
import androidx.media3.datasource.cache.Cache
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.applyEffects
import io.github.lizhongpin167.nightwave.data.eqGain
import io.github.lizhongpin167.nightwave.data.equalizerHz
import io.github.lizhongpin167.nightwave.data.readAppearance
import io.github.lizhongpin167.nightwave.data.resetEq
import io.github.lizhongpin167.nightwave.data.withEqGain
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackSettingsTest {
    @Test fun freshInstallUsesNewDefaultsWithoutWritingOverExistingPreferences() {
        val prefs = mutablePreferencesOf()
        val defaults = prefs.readAppearance()
        assertEquals(Appearance(), defaults)
        assertTrue(defaults.preload)
        assertEquals(3, defaults.fadeSeconds)
        assertEquals(2f, defaults.blur, 0f)
        assertEquals(2f, defaults.homeBlur, 0f)
        assertEquals(1f, defaults.brightness, 0f)
        assertEquals(1f, defaults.artOpacity, 0f)
        assertTrue(prefs.asMap().isEmpty())

        prefs[booleanPreferencesKey("preload")] = false
        prefs[intPreferencesKey("fadeSeconds")] = 0
        prefs[floatPreferencesKey("backdropBlur")] = 16f
        prefs[floatPreferencesKey("homeBlur")] = 24f
        prefs[floatPreferencesKey("brightness")] = .6f
        prefs[floatPreferencesKey("artOpacity")] = .55f
        assertEquals(defaults.copy(preload = false, fadeSeconds = 0, blur = 16f, homeBlur = 24f,
            brightness = .6f, artOpacity = .55f), prefs.readAppearance())
    }

    @Test fun editsFromSameSnapshotPreserveOtherSettings() {
        val prefs = mutablePreferencesOf(intPreferencesKey("audioCacheMb") to 1024)
        val old = Appearance(preload = false, fadeSeconds = 0)
        prefs.applyEffects(old, old.copy(preload = true))
        prefs.applyEffects(old, old.copy(level = true))
        prefs.applyEffects(old, old.copy(fadeSeconds = 3))
        assertEquals(true, prefs[booleanPreferencesKey("preload")])
        assertEquals(true, prefs[booleanPreferencesKey("level")])
        assertEquals(3, prefs[intPreferencesKey("fadeSeconds")])
        assertEquals(1024, prefs[intPreferencesKey("audioCacheMb")])
        assertEquals(3, prefs[intPreferencesKey("lastFadeSeconds")])
        assertEquals(5, prefs.asMap().size)
    }

    @Test fun legacyBandsAreInheritedAndCanBeOverriddenOrResetIndependently() {
        val prefs = mutablePreferencesOf(intPreferencesKey("bass") to 5, intPreferencesKey("middle") to -4,
            intPreferencesKey("treble") to 7, booleanPreferencesKey("level") to true,
            intPreferencesKey("fadeSeconds") to 6, booleanPreferencesKey("preload") to false)
        val old = prefs.readAppearance()
        assertEquals(listOf(5, 5, 5, -4, -4, -4, -4, 7, 7, 7), equalizerHz.map(old::eqGain))
        // Three independent sliders commit before a new DataStore snapshot reaches the UI.
        prefs.applyEffects(old, old.withEqGain(63, 0))
        prefs.applyEffects(old, old.withEqGain(500, 20))
        prefs.applyEffects(old, old.withEqGain(16000, -20))
        val edited = prefs.readAppearance()
        assertEquals(listOf(5, 0, 5, -4, 9, -4, -4, 7, 7, -9), equalizerHz.map(edited::eqGain))
        prefs.applyEffects(edited, edited.withEqGain(63, 5))
        assertNull(prefs[intPreferencesKey("eq.63")])
        val latest = prefs.readAppearance()
        prefs.applyEffects(latest, latest.resetEq())
        assertEquals(Appearance(level = true, preload = false, fadeSeconds = 6), prefs.readAppearance())
        assertTrue(prefs.asMap().keys.none { it.name.startsWith("eq.") })
    }

    @Test fun fullEffectSnapshotRestoresAllBandsAndRemovesStaleOverrides() {
        val prefs = mutablePreferencesOf(intPreferencesKey("eq.31") to 8)
        val snapshot = Appearance(preload = false, fadeSeconds = 0, level = true).withEqGain(4000, -3)
        prefs.applyEffects(null, snapshot)
        assertEquals(snapshot, prefs.readAppearance())
    }

    @Test fun resetEqLeavesCrossfadeIntact() {
        val prefs = mutablePreferencesOf()
        val old = Appearance()
        val eq = old.copy(bass = 5, middle = -4, treble = 7)
        prefs.applyEffects(old, eq)
        prefs.applyEffects(old, old.copy(fadeSeconds = 9))
        prefs.applyEffects(eq, old)
        for (band in listOf("bass", "middle", "treble")) assertEquals(0, prefs[intPreferencesKey(band)])
        assertEquals(8, prefs[intPreferencesKey("fadeSeconds")])
    }

    private fun cache(keys: MutableSet<String>, remove: (String) -> Unit): Cache =
        Proxy.newProxyInstance(Cache::class.java.classLoader, arrayOf(Cache::class.java)) { _, method, args ->
            when (method.name) {
                "getKeys" -> keys
                "getCacheSpace" -> keys.size * 1024L
                "removeResource" -> remove(args!![0] as String)
                else -> error("Unexpected call: ${method.name}")
            }
        } as Cache

    @Test fun clearRemovesResourcesAndIsIdempotent() {
        val keys = mutableSetOf("one", "two")
        val audio = cache(keys) { assertTrue(keys.remove(it)) }
        assertEquals(0L, audio.clearPlaybackResources())
        assertTrue(keys.isEmpty())
        assertEquals(0L, audio.clearPlaybackResources())
    }

    @Test fun concurrentNewResourceRemainsVisible() {
        val keys = mutableSetOf("one", "two")
        val audio = cache(keys) { keys.remove(it); keys.add("new") }
        assertEquals(1024L, audio.clearPlaybackResources())
        assertEquals(setOf("new"), keys)
    }

    @Test(expected = IllegalStateException::class)
    fun clearDoesNotMaskFailures() {
        cache(mutableSetOf("one")) { error("cache unavailable") }.clearPlaybackResources()
    }
}
