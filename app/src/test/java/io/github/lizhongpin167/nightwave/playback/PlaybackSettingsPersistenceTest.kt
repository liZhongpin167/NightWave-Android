package io.github.lizhongpin167.nightwave.playback

import androidx.datastore.core.DataStore
import androidx.datastore.core.okio.OkioStorage
import androidx.datastore.preferences.core.*
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.applyAppearanceChanges
import io.github.lizhongpin167.nightwave.data.applyEffects
import io.github.lizhongpin167.nightwave.data.eqGain
import io.github.lizhongpin167.nightwave.data.equalizerHz
import io.github.lizhongpin167.nightwave.data.readAppearance
import io.github.lizhongpin167.nightwave.data.withEqGain
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import okio.FileSystem
import okio.Path.Companion.toPath
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.pow

class PlaybackSettingsPersistenceTest {
    @get:Rule val folder = TemporaryFolder()

    // Release the file and its in-memory cache before each new reader.
    private suspend fun withStore(block: suspend (DataStore<Preferences>) -> Unit) {
        val owner = SupervisorJob()
        try {
            // Android's mock SDK level selects File.renameTo, which cannot reliably
            // replace an existing file on Windows. Keep the Preferences wire format.
            val storage = OkioStorage(FileSystem.SYSTEM, PreferencesSerializer) {
                folder.root.resolve("appearance.preferences_pb").absolutePath.toPath()
            }
            block(PreferenceDataStoreFactory.create(storage, scope = CoroutineScope(Dispatchers.IO + owner)))
        } finally {
            owner.cancelAndJoin()
        }
    }

    @Test fun kg14ExplicitOffAndTenBandsSurviveAnUnrelatedSaveAndReopen() = runBlocking {
        // Write the old on-disk key names directly, not through the current writer.
        val bands = mapOf(31 to -9, 63 to 8, 125 to -7, 250 to 6, 500 to -5,
            1000 to 4, 2000 to -3, 4000 to 2, 8000 to -1, 16000 to 9)
        withStore { store ->
            store.edit { prefs ->
                prefs[booleanPreferencesKey("preload")] = false
                prefs[intPreferencesKey("fadeSeconds")] = 0
                prefs[booleanPreferencesKey("level")] = true
                bands.forEach { (hz, db) -> prefs[intPreferencesKey("eq.$hz")] = db }
            }
        }
        withStore { store ->
            // An unrelated edit from the default UI snapshot must not restore playback defaults.
            store.edit { it.applyAppearanceChanges(Appearance(), Appearance(motion = false)) }
        }
        withStore { store ->
            val restored = store.data.first().readAppearance()
            assertFalse(restored.motion)
            assertFalse(restored.preload)
            assertEquals(0, restored.fadeSeconds)
            assertEquals(bands, restored.eqOverrides)
            val tone = Tone(restored)
            assertTrue(tone.level)
            assertEquals(bands.keys.toList(), equalizerHz)
            bands.values.forEachIndexed { i, db ->
                assertEquals(10.0.pow(db / 20.0), tone.gains[i].toDouble(), 1e-6)
            }
        }
    }

    @Test fun preKg13ProfileKeepsInheritedBandsAndNewOverridesAfterReopen() = runBlocking {
        withStore { store ->
            store.edit { prefs ->
                prefs[intPreferencesKey("bass")] = 5
                prefs[intPreferencesKey("middle")] = -4
                prefs[intPreferencesKey("treble")] = 7
                prefs[booleanPreferencesKey("preload")] = false
                prefs[intPreferencesKey("fadeSeconds")] = 6
            }
        }
        withStore { store ->
            val old = store.data.first().readAppearance()
            assertEquals(6, old.fadeSeconds)
            assertFalse(old.preload)
            assertEquals(listOf(5, 5, 5, -4, -4, -4, -4, 7, 7, 7), equalizerHz.map(old::eqGain))
            // Independent changes can arrive before the UI receives the first edit.
            store.edit { it.applyEffects(old, old.withEqGain(63, 0)) }
            store.edit { it.applyEffects(old, old.withEqGain(8000, -2)) }
            store.edit { it.applyEffects(old, old.copy(level = true)) }
            store.edit { it.applyEffects(old, old.copy(fadeSeconds = 8)) }
        }
        withStore { store ->
            val restored = store.data.first().readAppearance()
            assertFalse(restored.preload)
            assertEquals(8, restored.fadeSeconds)
            assertTrue(restored.level)
            assertEquals(mapOf(63 to 0, 8000 to -2), restored.eqOverrides)
            assertEquals(listOf(5, 0, 5, -4, -4, -4, -4, 7, -2, 7), equalizerHz.map(restored::eqGain))
        }
    }
}
