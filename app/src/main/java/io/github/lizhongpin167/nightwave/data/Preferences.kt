package io.github.lizhongpin167.nightwave.data

import android.content.Context
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.map

internal val playbackCacheSizes = listOf(0, 128, 256, 512, 1024, 2048, 4096)

private val Context.store by preferencesDataStore("appearance")
private const val DEFAULT_NAVIGATION_BLUR_DP = 1f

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

data class Appearance(val blur: Float = 16f, val brightness: Float = .6f, val motion: Boolean = true, val wifiOnly: Boolean = true, val lyricOffset: Int = 0, val theme: String = "flow", val uiStyle: String = "glass",
                      val floatingNavigation: Boolean = true, val navigationBlur: Float = DEFAULT_NAVIGATION_BLUR_DP, val liquidNavigation: Boolean = true,
                      val audioCacheMb: Int = 512, val playerTransitionMs: Int = 450,
                      val playerPopIn: Boolean = false, val coverSeekColor: Boolean = true, val lyricProgress: Boolean = false, val lyricGlow: Boolean = true,
                      val predictiveBack: Boolean = false, val touchFeedback: Boolean = true,
                      val hideArt: Boolean = false,
                      val artOpacity: Float = 1f,
                      val accentIndex: Int = -1,
                      val preload: Boolean = false,
                      val fadeSeconds: Int = 0,
                      val bass: Int = 0,
                      val middle: Int = 0,
                      val treble: Int = 0,
                      val level: Boolean = false,
                      val homeBlur: Float = 24f, val lightMotion: Boolean = false,
                      val fonts: FontSettings = FontSettings(),
                      val lyricNeighborBlur: Boolean = true)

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

// Keep the retired player timing and pop-in keys untouched. Playback always uses
// Appearance's defaults; only explicit in-memory callers can override them.
internal fun androidx.datastore.preferences.core.Preferences.readAppearance() = Appearance(
    blur = this[floatPreferencesKey("backdropBlur")] ?: 16f,
    brightness = this[floatPreferencesKey("brightness")] ?: .6f,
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
    preload = this[booleanPreferencesKey("preload")] ?: false,
    fadeSeconds = (this[intPreferencesKey("fadeSeconds")] ?: 0).coerceIn(0,8),
    bass = (this[intPreferencesKey("bass")] ?: 0).coerceIn(-9,9),
    middle = (this[intPreferencesKey("middle")] ?: 0).coerceIn(-9,9),
    treble = (this[intPreferencesKey("treble")] ?: 0).coerceIn(-9,9),
    level = this[booleanPreferencesKey("level")] ?: false,
    lightMotion = this[booleanPreferencesKey("lightMotion")] ?: false,
    fonts = fontSettings(),
    homeBlur = (this[floatPreferencesKey("homeBlur")] ?: 24f).coerceIn(0f,24f)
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
        it[booleanPreferencesKey("coverSeekColor")] = value.coverSeekColor
        it[booleanPreferencesKey("lyricProgress")] = value.lyricProgress
        it[booleanPreferencesKey("lyricGlow")] = value.lyricGlow
        it[booleanPreferencesKey("lyricNeighborBlur")] = value.lyricNeighborBlur
        it[floatPreferencesKey("navigationBlur")] = value.navigationBlur.coerceIn(0f, 32f)
        it[stringPreferencesKey("uiStyle")] = value.uiStyle.takeIf {it in setOf("glass","miuix")} ?: "glass"
        it[booleanPreferencesKey("wifiOnly")] = value.wifiOnly
        it[intPreferencesKey("offset")] = value.lyricOffset.coerceIn(-5000, 5000)
        it[stringPreferencesKey("theme")] = value.withStyle().theme.takeIf { it in setOf("flow", "mono_dark", "mono_light") } ?: "flow"
    } }
}
