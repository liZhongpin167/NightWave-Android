package io.github.lizhongpin167.nightwave.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

internal val playbackCacheSizes = listOf(0, 128, 256, 512, 1024, 2048, 4096)

private val Context.store by preferencesDataStore("appearance")
private const val DEFAULT_NAVIGATION_BLUR_DP = 1f
private const val DEFAULT_COVER_BLUR_PX = 2f
private const val DEFAULT_BRIGHTNESS = 1f
private const val DEFAULT_PRELOAD = true
internal const val DEFAULT_FADE_SECONDS = 3

internal val equalizerHz = listOf(31, 63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
private val eqKeys = equalizerHz.associateWith { intPreferencesKey("eq.$it") }

// Pre-KG13 profiles split at 200 Hz and 3.2 kHz. Leave their keys in place and
// inherit each range until its individual frequencies are adjusted.
internal fun <T> legacyBand(hz: Int, bass: T, middle: T, treble: T): T = when {
    hz < 200 -> bass
    hz < 3200 -> middle
    else -> treble
}

enum class FontChoice { DEFAULT, SYSTEM, SERIF, UBUNTU, MONO, LOCAL }
data class FontSelection(val choice: FontChoice = FontChoice.DEFAULT, val localId: String = "", val label: String = "")
data class FontSettings(val chinese: FontSelection = FontSelection(), val english: FontSelection = FontSelection())

internal enum class FontScript(val key: String) { CHINESE("zh"), ENGLISH("en") }
internal val localFontId = Regex("[a-f0-9]{32}")

private fun androidx.datastore.preferences.core.Preferences.fontSelection(script: FontScript): FontSelection {
    val key = "font.${script.key}"
    val id = this[stringPreferencesKey("$key.id")]?.takeIf(localFontId::matches).orEmpty()
    val choice = this[stringPreferencesKey(key)]
    val selected = FontChoice.entries.firstOrNull { it.name == choice } ?: FontChoice.DEFAULT
    if (selected == FontChoice.LOCAL && id.isEmpty()) return FontSelection()
    return FontSelection(selected, id, if (id.isEmpty()) "" else this[stringPreferencesKey("$key.label")].orEmpty())
}

internal fun androidx.datastore.preferences.core.Preferences.fontSettings() =
    FontSettings(fontSelection(FontScript.CHINESE), fontSelection(FontScript.ENGLISH))

internal fun MutablePreferences.writeFonts(value: FontSettings) {
    fun put(script: FontScript, selection: FontSelection) {
        val key = "font.${script.key}"
        this[stringPreferencesKey(key)] = selection.choice.name
        this[stringPreferencesKey("$key.id")] = selection.localId
        this[stringPreferencesKey("$key.label")] = selection.label
    }
    put(FontScript.CHINESE, value.chinese)
    put(FontScript.ENGLISH, value.english)
}

data class Appearance(val blur: Float = DEFAULT_COVER_BLUR_PX, val brightness: Float = DEFAULT_BRIGHTNESS, val motion: Boolean = true, val wifiOnly: Boolean = true, val lyricOffset: Int = 0, val theme: String = "flow", val uiStyle: String = "glass",
                      val floatingNavigation: Boolean = true, val navigationBlur: Float = DEFAULT_NAVIGATION_BLUR_DP, val liquidNavigation: Boolean = true,
                      val audioCacheMb: Int = 512, val playerTransitionMs: Int = 450,
                      val playerPopIn: Boolean = false, val coverSeekColor: Boolean = true, val lyricProgress: Boolean = false, val lyricGlow: Boolean = true,
                      val predictiveBack: Boolean = false, val touchFeedback: Boolean = true,
                      val hideArt: Boolean = false,
                      val artOpacity: Float = 1f,
                      val accentIndex: Int = -1,
                      val preload: Boolean = DEFAULT_PRELOAD,
                      val fadeSeconds: Int = DEFAULT_FADE_SECONDS,
                      val bass: Int = 0,
                      val middle: Int = 0,
                      val treble: Int = 0,
                      val level: Boolean = false,
                      val homeBlur: Float = DEFAULT_COVER_BLUR_PX, val lightMotion: Boolean = false,
                      val fonts: FontSettings = FontSettings(),
                      val lyricNeighborBlur: Boolean = true,
                      val eqOverrides: Map<Int, Int> = emptyMap(),
                      val lastFadeSeconds: Int = DEFAULT_FADE_SECONDS)

internal fun Appearance.enableFade(enabled: Boolean): Appearance {
    val last = fadeSeconds.takeIf { it > 0 } ?: lastFadeSeconds
    return copy(fadeSeconds = if (enabled) last.coerceIn(1, 8) else 0, lastFadeSeconds = last.coerceIn(1, 8))
}

internal fun Appearance.eqGain(hz: Int): Int =
    (eqOverrides[hz] ?: legacyBand(hz, bass, middle, treble)).coerceIn(-9, 9)

internal fun Appearance.withEqGain(hz: Int, db: Int): Appearance {
    require(hz in equalizerHz)
    val gain = db.coerceIn(-9, 9)
    return copy(eqOverrides = if (gain == legacyBand(hz, bass, middle, treble)) eqOverrides - hz
        else eqOverrides + (hz to gain))
}

internal fun Appearance.resetEq() = copy(bass = 0, middle = 0, treble = 0, eqOverrides = emptyMap())

/** Older Miuix flow selections already rendered light, so preserve that appearance. */
internal fun Appearance.withStyle(style: String = uiStyle): Appearance = copy(
    uiStyle = style,
    theme = if (style == "miuix" && theme == "flow") "mono_light" else theme)

// All playback screens write deltas. A stale theme or another toggle must not
// overwrite a just-committed change while the next DataStore emission is in flight.
internal fun MutablePreferences.applyEffects(before: Appearance?, after: Appearance) {
    if (before?.preload != after.preload) this[booleanPreferencesKey("preload")] = after.preload
    if (before?.fadeSeconds != after.fadeSeconds) {
        val previous = this[intPreferencesKey("fadeSeconds")] ?: before?.fadeSeconds ?: 0
        val next = after.fadeSeconds.coerceIn(0,8)
        if (next > 0 || previous > 0)
            this[intPreferencesKey("lastFadeSeconds")] = (if (next > 0) next else previous).coerceIn(1,8)
        this[intPreferencesKey("fadeSeconds")] = next
    }
    if (before?.level != after.level) this[booleanPreferencesKey("level")] = after.level
    if (before?.bass != after.bass) this[intPreferencesKey("bass")] = after.bass.coerceIn(-9,9)
    if (before?.middle != after.middle) this[intPreferencesKey("middle")] = after.middle.coerceIn(-9,9)
    if (before?.treble != after.treble) this[intPreferencesKey("treble")] = after.treble.coerceIn(-9,9)
    if (before == null || before.eqOverrides != after.eqOverrides) {
        for ((hz, key) in eqKeys) {
            val gain = after.eqOverrides[hz]
            if (before != null && before.eqOverrides[hz] == gain) continue
            if (gain == null) remove(key) else this[key] = gain.coerceIn(-9, 9)
        }
    }
}

// Keep the retired player timing and pop-in keys untouched. Playback always uses
// Appearance's defaults; only explicit in-memory callers can override them.
internal fun androidx.datastore.preferences.core.Preferences.readAppearance() = Appearance(
    blur = this[floatPreferencesKey("backdropBlur")] ?: DEFAULT_COVER_BLUR_PX,
    brightness = this[floatPreferencesKey("brightness")] ?: DEFAULT_BRIGHTNESS,
    motion = this[booleanPreferencesKey("motion")] ?: true,
    wifiOnly = this[booleanPreferencesKey("wifiOnly")] ?: true,
    lyricOffset = this[intPreferencesKey("offset")] ?: 0,
    theme = this[stringPreferencesKey("theme")] ?: "flow",
    uiStyle = this[stringPreferencesKey("uiStyle")] ?: "glass",
    floatingNavigation = this[booleanPreferencesKey("floatingNavigation")] ?: true,
    navigationBlur = this[floatPreferencesKey("navigationBlur")] ?: DEFAULT_NAVIGATION_BLUR_DP,
    liquidNavigation = this[booleanPreferencesKey("liquidNavigation")] ?: true,
    audioCacheMb = this[intPreferencesKey("audioCacheMb")]?.takeIf { it in playbackCacheSizes } ?: 512,
    coverSeekColor = this[booleanPreferencesKey("coverSeekColor")] ?: true,
    lyricProgress = this[booleanPreferencesKey("lyricProgress")] ?: false,
    lyricGlow = this[booleanPreferencesKey("lyricGlow")] ?: true,
    lyricNeighborBlur = this[booleanPreferencesKey("lyricNeighborBlur")] ?: true,
    predictiveBack = this[booleanPreferencesKey("predictiveBack")] ?: false,
    touchFeedback = this[booleanPreferencesKey("touchFeedback")] ?: true,
    hideArt = this[booleanPreferencesKey("hideArt")] ?: false,
    artOpacity = (this[floatPreferencesKey("artOpacity")] ?: 1f).coerceIn(0f,1f),
    accentIndex = (this[intPreferencesKey("accentIndex")] ?: -1).coerceIn(-1,5),
    preload = this[booleanPreferencesKey("preload")] ?: DEFAULT_PRELOAD,
    fadeSeconds = (this[intPreferencesKey("fadeSeconds")] ?: DEFAULT_FADE_SECONDS).coerceIn(0,8),
    lastFadeSeconds = (this[intPreferencesKey("lastFadeSeconds")] ?: DEFAULT_FADE_SECONDS).coerceIn(1,8),
    bass = (this[intPreferencesKey("bass")] ?: 0).coerceIn(-9,9),
    middle = (this[intPreferencesKey("middle")] ?: 0).coerceIn(-9,9),
    treble = (this[intPreferencesKey("treble")] ?: 0).coerceIn(-9,9),
    eqOverrides = buildMap {
        for ((hz, key) in eqKeys) this@readAppearance[key]?.let { put(hz, it.coerceIn(-9, 9)) }
    },
    level = this[booleanPreferencesKey("level")] ?: false,
    lightMotion = this[booleanPreferencesKey("lightMotion")] ?: false,
    fonts = fontSettings(),
    homeBlur = (this[floatPreferencesKey("homeBlur")] ?: DEFAULT_COVER_BLUR_PX).coerceIn(0f,24f)
).withStyle()

class Preferences(private val context: Context) {
    val appearance = context.store.data.map { it.readAppearance() }

    // Replay edits just this preference, never its temporary theme, palette or motion settings.
    suspend fun setTouchFeedback(enabled: Boolean) {
        context.store.edit { it[booleanPreferencesKey("touchFeedback")] = enabled }
    }

    internal suspend fun saveEffects(before: Appearance, after: Appearance) {
        context.store.edit { it.applyEffects(before, after) }
    }

    // A delayed save() of a slider must not bring back a replaced font file.
    internal suspend fun editFonts(change: (FontSettings) -> FontSettings): FontSettings =
        context.store.edit { it.writeFonts(change(it.fontSettings())) }.fontSettings()

    // Full replacement is reserved for explicit snapshots (e.g. device test setup).
    suspend fun save(value: Appearance) {
        context.store.edit {
            it.applyAppearanceChanges(null, value)
            it.applyEffects(null, value)
        }
    }

    internal suspend fun saveChanges(before: Appearance, after: Appearance) {
        if (before == after) return
        context.store.edit { it.applyAppearanceChanges(before, after) }
    }
}

// Compare the two UI snapshots, not the possibly newer contents of DataStore.
// Only fields touched by this action may replace persisted values.
internal fun MutablePreferences.applyAppearanceChanges(before: Appearance?, value: Appearance) {
    if (before?.homeBlur != value.homeBlur)
        this[floatPreferencesKey("homeBlur")] = value.homeBlur.coerceIn(0f,24f)
    if (before?.blur != value.blur) this[floatPreferencesKey("backdropBlur")] = value.blur.coerceIn(0f, 24f)
    if (before?.brightness != value.brightness)
        this[floatPreferencesKey("brightness")] = value.brightness.coerceIn(0f, 1f)
    if (before?.predictiveBack != value.predictiveBack)
        this[booleanPreferencesKey("predictiveBack")] = value.predictiveBack
    if (before?.touchFeedback != value.touchFeedback)
        this[booleanPreferencesKey("touchFeedback")] = value.touchFeedback
    if (before?.hideArt != value.hideArt) this[booleanPreferencesKey("hideArt")] = value.hideArt
    if (before?.artOpacity != value.artOpacity)
        this[floatPreferencesKey("artOpacity")] = value.artOpacity.coerceIn(0f,1f)
    if (before?.accentIndex != value.accentIndex)
        this[intPreferencesKey("accentIndex")] = value.accentIndex.coerceIn(-1,5)
    if (before?.motion != value.motion) this[booleanPreferencesKey("motion")] = value.motion
    if (before?.lightMotion != value.lightMotion)
        this[booleanPreferencesKey("lightMotion")] = value.lightMotion
    if (before?.floatingNavigation != value.floatingNavigation)
        this[booleanPreferencesKey("floatingNavigation")] = value.floatingNavigation
    if (before?.liquidNavigation != value.liquidNavigation)
        this[booleanPreferencesKey("liquidNavigation")] = value.liquidNavigation
    if (before?.audioCacheMb != value.audioCacheMb)
        this[intPreferencesKey("audioCacheMb")] = value.audioCacheMb.takeIf { size -> size in playbackCacheSizes } ?: 512
    if (before?.coverSeekColor != value.coverSeekColor)
        this[booleanPreferencesKey("coverSeekColor")] = value.coverSeekColor
    if (before?.lyricProgress != value.lyricProgress)
        this[booleanPreferencesKey("lyricProgress")] = value.lyricProgress
    if (before?.lyricGlow != value.lyricGlow) this[booleanPreferencesKey("lyricGlow")] = value.lyricGlow
    if (before?.lyricNeighborBlur != value.lyricNeighborBlur)
        this[booleanPreferencesKey("lyricNeighborBlur")] = value.lyricNeighborBlur
    if (before?.navigationBlur != value.navigationBlur)
        this[floatPreferencesKey("navigationBlur")] = value.navigationBlur.coerceIn(0f, 32f)
    if (before?.uiStyle != value.uiStyle)
        this[stringPreferencesKey("uiStyle")] = value.uiStyle.takeIf {it in setOf("glass","miuix")} ?: "glass"
    if (before?.wifiOnly != value.wifiOnly) this[booleanPreferencesKey("wifiOnly")] = value.wifiOnly
    if (before?.lyricOffset != value.lyricOffset)
        this[intPreferencesKey("offset")] = value.lyricOffset.coerceIn(-5000, 5000)
    if (before?.theme != value.theme)
        this[stringPreferencesKey("theme")] = value.withStyle().theme.takeIf { it in setOf("flow", "mono_dark", "mono_light") } ?: "flow"
}
