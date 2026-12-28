package io.github.lizhongpin167.nightwave.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

internal val playbackCacheSizes = listOf(0, 128, 256, 512, 1024, 2048, 4096)

private const val PLAYER_TIME = 720

// Older saves wrote the then-default timing even when only the theme changed.
// Once saved on this version, even an explicit 480 ms must round-trip.
internal fun playerTime(saved: Int?, tide: Boolean, current: Boolean) = when {
    saved == null || (!current && (saved == 480 || saved == 420 && !tide)) -> PLAYER_TIME
    else -> saved.coerceIn(200, 800)
}

private val Context.store by preferencesDataStore("appearance")
data class Appearance(val blur: Float = 16f, val brightness: Float = .6f, val motion: Boolean = true, val wifiOnly: Boolean = true, val lyricOffset: Int = 0, val theme: String = "flow", val uiStyle: String = "glass",
                      val floatingNavigation: Boolean = true, val navigationBlur: Float = 20f, val liquidNavigation: Boolean = true,
                      val audioCacheMb: Int = 512, val playerTransitionMs: Int = PLAYER_TIME,
                      val playerPopIn: Boolean = false, val coverSeekColor: Boolean = true, val lyricProgress: Boolean = false, val lyricGlow: Boolean = true,
                      val predictiveBack: Boolean = false, val touchFeedback: Boolean = false,
                      val hideArt: Boolean = false,
                      val artOpacity: Float = 1f,
                      val accentIndex: Int = -1,
                      val preload: Boolean = false,
                      val fadeSeconds: Int = 0,
                      val bass: Int = 0,
                      val middle: Int = 0,
                      val treble: Int = 0,
                      val level: Boolean = false,
                      val homeBlur: Float = 24f, val lightMotion: Boolean = false)

/** Older Miuix flow selections already rendered light, so preserve that appearance. */
internal fun Appearance.withStyle(style: String = uiStyle): Appearance = copy(
    uiStyle = style,
    theme = if (style == "miuix" && theme == "flow") "mono_light" else theme)

// All playback screens write deltas. A stale theme or another toggle must not
// overwrite a just-committed change while the next DataStore emission is in flight.
internal fun MutablePreferences.applyEffects(before: Appearance, after: Appearance) {
    if (before.preload != after.preload) this[booleanPreferencesKey("preload")] = after.preload
    if (before.fadeSeconds != after.fadeSeconds) this[intPreferencesKey("fadeSeconds")] = after.fadeSeconds.coerceIn(0,8)
    if (before.level != after.level) this[booleanPreferencesKey("level")] = after.level
    if (before.bass != after.bass) this[intPreferencesKey("bass")] = after.bass.coerceIn(-9,9)
    if (before.middle != after.middle) this[intPreferencesKey("middle")] = after.middle.coerceIn(-9,9)
    if (before.treble != after.treble) this[intPreferencesKey("treble")] = after.treble.coerceIn(-9,9)
}

class Preferences(private val context: Context) {
    val appearance = context.store.data.map {
        Appearance(it[floatPreferencesKey("backdropBlur")] ?: 16f, it[floatPreferencesKey("brightness")] ?: .6f,
            it[booleanPreferencesKey("motion")] ?: true, it[booleanPreferencesKey("wifiOnly")] ?: true,
            it[intPreferencesKey("offset")] ?: 0, it[stringPreferencesKey("theme")] ?: "flow", it[stringPreferencesKey("uiStyle")] ?: "glass",
            it[booleanPreferencesKey("floatingNavigation")] ?: true, it[floatPreferencesKey("navigationBlur")] ?: 20f,
            it[booleanPreferencesKey("liquidNavigation")] ?: true,
            it[intPreferencesKey("audioCacheMb")]?.takeIf { size -> size in playbackCacheSizes } ?: 512,
            playerTime(it[intPreferencesKey("playerTransitionMs")], it[booleanPreferencesKey("tideTiming")] == true,
                it[booleanPreferencesKey("playerTiming110")] == true),
            it[booleanPreferencesKey("playerPopIn")] ?: false,
            it[booleanPreferencesKey("coverSeekColor")] ?: true,
            it[booleanPreferencesKey("lyricProgress")] ?: false,
            it[booleanPreferencesKey("lyricGlow")] ?: true,
            it[booleanPreferencesKey("predictiveBack")] ?: false,
            it[booleanPreferencesKey("touchFeedback")] ?: false,
            (it[booleanPreferencesKey("hideArt")] ?: false),
            (it[floatPreferencesKey("artOpacity")] ?: 1f).coerceIn(0f,1f),
            (it[intPreferencesKey("accentIndex")] ?: -1).coerceIn(-1,5),
            (it[booleanPreferencesKey("preload")] ?: false),
            (it[intPreferencesKey("fadeSeconds")] ?: 0).coerceIn(0,8),
            (it[intPreferencesKey("bass")] ?: 0).coerceIn(-9,9),
            (it[intPreferencesKey("middle")] ?: 0).coerceIn(-9,9),
            (it[intPreferencesKey("treble")] ?: 0).coerceIn(-9,9),
            (it[booleanPreferencesKey("level")] ?: false),
            lightMotion = it[booleanPreferencesKey("lightMotion")] ?: false,
            homeBlur = (it[floatPreferencesKey("homeBlur")] ?: 24f).coerceIn(0f,24f)).withStyle()
    }
    // Replay edits just this preference, never its temporary theme, palette or motion settings.
    suspend fun setTouchFeedback(enabled: Boolean) {
        context.store.edit { it[booleanPreferencesKey("touchFeedback")] = enabled }
    }

    internal suspend fun saveEffects(before: Appearance, after: Appearance) {
        context.store.edit { it.applyEffects(before, after) }
    }

    suspend fun save(value: Appearance) { context.store.edit {
        it[floatPreferencesKey("homeBlur")] = value.homeBlur.coerceIn(0f,24f)
        it[floatPreferencesKey("backdropBlur")] = value.blur.coerceIn(0f, 24f)
        it[floatPreferencesKey("brightness")] = value.brightness.coerceIn(0f, 1f)
        it[booleanPreferencesKey("predictiveBack")] = value.predictiveBack
        it[booleanPreferencesKey("touchFeedback")] = value.touchFeedback
        it[booleanPreferencesKey("hideArt")] = value.hideArt
        it[floatPreferencesKey("artOpacity")] = value.artOpacity.coerceIn(0f,1f)
        it[intPreferencesKey("accentIndex")] = value.accentIndex.coerceIn(-1,5)
        it[booleanPreferencesKey("motion")] = value.motion
        it[booleanPreferencesKey("lightMotion")] = value.lightMotion
        it[booleanPreferencesKey("floatingNavigation")] = value.floatingNavigation
        it[booleanPreferencesKey("liquidNavigation")] = value.liquidNavigation
        it[intPreferencesKey("audioCacheMb")] = value.audioCacheMb.takeIf { size -> size in playbackCacheSizes } ?: 512
        it[booleanPreferencesKey("tideTiming")] = true
        it[booleanPreferencesKey("playerTiming110")] = true
        it[intPreferencesKey("playerTransitionMs")] = value.playerTransitionMs.coerceIn(200, 800)
        it[booleanPreferencesKey("playerPopIn")] = value.playerPopIn
        it[booleanPreferencesKey("coverSeekColor")] = value.coverSeekColor
        it[booleanPreferencesKey("lyricProgress")] = value.lyricProgress
        it[booleanPreferencesKey("lyricGlow")] = value.lyricGlow
        it[floatPreferencesKey("navigationBlur")] = value.navigationBlur.coerceIn(0f, 32f)
        it[stringPreferencesKey("uiStyle")] = value.uiStyle.takeIf {it in setOf("glass","miuix")} ?: "glass"
        it[booleanPreferencesKey("wifiOnly")] = value.wifiOnly
        it[intPreferencesKey("offset")] = value.lyricOffset.coerceIn(-5000, 5000)
        it[stringPreferencesKey("theme")] = value.withStyle().theme.takeIf { it in setOf("flow", "mono_dark", "mono_light") } ?: "flow"
    } }
}
