package io.github.lizhongpin167.nightwave.ui

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import io.github.lizhongpin167.nightwave.data.LyricLine
import io.github.lizhongpin167.nightwave.data.Lyrics
import org.junit.Assert.*
import org.junit.Test

class LyricDisplayTest {
    // Exercise the actual UI preference holder without touching the device or Android's default store.
    private fun preferences(initial: Map<String, Any> = emptyMap()): SharedPreferences {
        val values = initial.toMutableMap()
        val listeners = mutableSetOf<SharedPreferences.OnSharedPreferenceChangeListener>()
        val loader = javaClass.classLoader
        val pending = mutableMapOf<String, Any>()
        lateinit var store: SharedPreferences
        val editor = Proxy.newProxyInstance(loader, arrayOf(SharedPreferences.Editor::class.java)) { proxy, method, args ->
            when (method.name) {
                "putBoolean", "putInt" -> { pending[args!![0] as String] = args[1]!!; proxy }
                "apply" -> {
                    values.putAll(pending)
                    for (key in pending.keys) listeners.forEach { it.onSharedPreferenceChanged(store, key) }
                    pending.clear()
                    null
                }
                else -> error(method.name)
            }
        }
        store = Proxy.newProxyInstance(loader, arrayOf(SharedPreferences::class.java)) { _, method, args ->
            when (method.name) {
                "contains" -> values.containsKey(args!![0] as String)
                "getBoolean", "getInt" -> values[args!![0] as String] ?: args[1]
                "edit" -> editor
                "registerOnSharedPreferenceChangeListener" ->
                    listeners.add(args!![0] as SharedPreferences.OnSharedPreferenceChangeListener)
                "unregisterOnSharedPreferenceChangeListener" ->
                    listeners.remove(args!![0] as SharedPreferences.OnSharedPreferenceChangeListener)
                else -> error(method.name)
            }
        } as SharedPreferences
        return store
    }

    @Test fun settingsAndPlayerSeeEachOtherAndPersistOnReopen() {
        val store = preferences()
        val settings = LyricDisplay(store)
        val player = LyricDisplay(store)
        settings.observe()
        player.observe()
        assertFalse(player.translation)
        assertNull(player.romanization)
        assertTrue(player.crossPlatform)
        assertFalse(player.includePrivate)
        settings.searchPrivate(true)
        assertTrue(player.includePrivate)
        settings.searchPlatforms(false)
        assertFalse(player.crossPlatform)
        assertFalse(LyricDisplay(store).crossPlatform)
        settings.showTranslation(true)
        assertTrue(player.translation)
        player.showRomanization(true)
        assertEquals(true, settings.romanization)
        player.stop()
        settings.stop()
        val restored = LyricDisplay(store)
        assertTrue(restored.translation)
        assertEquals(true, restored.romanization)
    }

    @Test fun explicitOldTranslationAndPhoneticChoicesSurvive() {
        val store = preferences(mapOf("translation" to true, "romanization" to false))
        val display = LyricDisplay(store)
        display.observe()
        display.showTranslation(true)
        assertTrue(display.translation)
        assertEquals(false, display.romanization)
        display.stop()
    }

    @Test fun denseSizeSurvivesToggleAndRestart() {
        val store = preferences()
        val player = LyricDisplay(store)
        val settings = LyricDisplay(store)
        player.observe()
        assertNull(player.denseSize)
        settings.denseLyrics(true)
        settings.setDenseFont(23)
        assertEquals(23, player.denseSize)
        settings.denseLyrics(false)
        assertFalse(player.dense)
        settings.denseLyrics(true)
        assertEquals(23, LyricDisplay(store).denseSize)
        settings.setDenseFont(100)
        assertEquals(28, player.denseSize)
        assertEquals(12, LyricDisplay(preferences(mapOf("dense_size_sp" to -1))).denseSize)
        player.stop()
    }

    @Test fun tapKeepsMillisecondOffsets() {
        val position = lyricCuePosition(51234, 1500, 100000)
        assertEquals(49734L, position)
        assertEquals(52734L, lyricCuePosition(51234, -1500, 100000))
    }

    @Test fun wordSweepFillsContinuouslyAndHoldsDuringGaps() {
        val line = LyricLine(0, "ABCD", listOf(
            io.github.lizhongpin167.nightwave.data.LyricWord(0, 2, 100, 500),
            io.github.lizhongpin167.nightwave.data.LyricWord(2, 4, 700, 900)))
        assertEquals(0f, lyricFill(line, 1000, 50), .001f)
        assertEquals(.25f, lyricFill(line, 1000, 300), .001f)
        assertEquals(.5f, lyricFill(line, 1000, 650), .001f)
        assertEquals(.75f, lyricFill(line, 1000, 800), .001f)
        assertEquals(1f, lyricFill(line, 1000, 950), .001f)
        assertEquals(.35f, lyricFill(LyricLine(100, "A"), 1100, 450), .001f)
    }

    @Test fun clampOnlyWhenDurationIsKnown() {
        assertEquals(0L, lyricCuePosition(500, 900, 90000))
        assertEquals(90000L, lyricCuePosition(89900, -500, 90000))
        assertEquals(90400L, lyricCuePosition(89900, -500, 0))
        assertEquals(Long.MAX_VALUE, lyricCuePosition(Long.MAX_VALUE, -500, 0))
    }

    @Test fun missingTranslationNeverShiftsLaterRows() {
        val lines = Lyrics.parse(Lyrics.withLayers("[00:01]A\n[00:02]B\n[00:03]C",
            "[00:01]甲\n[00:03]丙", ""))
        assertTrue(hasLyricTimeline(lines))
        assertEquals(listOf("甲", "", "丙"), lines.map { it.translation })
        assertFalse(hasLyricTimeline(listOf(LyricLine(0, "A"), LyricLine(0, "B"))))
    }
}
