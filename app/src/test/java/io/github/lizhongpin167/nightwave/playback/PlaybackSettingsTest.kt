package io.github.lizhongpin167.nightwave.playback

import androidx.datastore.preferences.core.*
import androidx.media3.datasource.cache.Cache
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.applyEffects
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlaybackSettingsTest {
    @Test fun editsFromSameSnapshotPreserveOtherSettings() {
        val prefs = mutablePreferencesOf(intPreferencesKey("audioCacheMb") to 1024)
        val old = Appearance()
        prefs.applyEffects(old, old.copy(preload = true))
        prefs.applyEffects(old, old.copy(level = true))
        prefs.applyEffects(old, old.copy(fadeSeconds = 3))
        assertEquals(true, prefs[booleanPreferencesKey("preload")])
        assertEquals(true, prefs[booleanPreferencesKey("level")])
        assertEquals(3, prefs[intPreferencesKey("fadeSeconds")])
        assertEquals(1024, prefs[intPreferencesKey("audioCacheMb")])
        assertEquals(4, prefs.asMap().size)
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
