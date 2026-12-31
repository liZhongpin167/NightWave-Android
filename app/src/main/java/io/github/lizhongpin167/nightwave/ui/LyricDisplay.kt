package io.github.lizhongpin167.nightwave.ui

import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit

// Both screens observe the same store, including explicit choices from earlier builds.
internal class LyricDisplay(private val store: SharedPreferences) {
    var dense by mutableStateOf(store.getBoolean("dense", false))
        private set
    var denseSize by mutableStateOf(readDenseSize())
        private set
    var writeTags by mutableStateOf(store.getBoolean("ai_write_tags", false))
        private set
    var crossPlatform by mutableStateOf(store.getBoolean("cross_platform", true))
        private set
    var includePrivate by mutableStateOf(store.getBoolean("private_lookup", false))
        private set
    var translation by mutableStateOf(store.getBoolean("translation", false))
        private set
    var romanization by mutableStateOf(readRomanization())
        private set

    private fun readDenseSize() = if (store.contains("dense_size_sp"))
        store.getInt("dense_size_sp", 18).coerceIn(denseSizeRange) else null

    private fun readRomanization() =
        if (store.contains("romanization")) store.getBoolean("romanization", false) else null

    private fun refresh() {
        dense = store.getBoolean("dense", false)
        denseSize = readDenseSize()
        writeTags = store.getBoolean("ai_write_tags", false)
        crossPlatform = store.getBoolean("cross_platform", true)
        includePrivate = store.getBoolean("private_lookup", false)
        translation = store.getBoolean("translation", false)
        romanization = readRomanization()
    }

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }

    fun observe() {
        store.registerOnSharedPreferenceChangeListener(listener)
        refresh()
    }
    fun stop() = store.unregisterOnSharedPreferenceChangeListener(listener)
    fun searchPlatforms(value: Boolean) = store.edit { putBoolean("cross_platform", value) }
    fun searchPrivate(value: Boolean) = store.edit { putBoolean("private_lookup", value) }
    fun showTranslation(value: Boolean) = store.edit {
        putBoolean("translation", value)
        if (!value) putLong("tag_epoch", store.getLong("tag_epoch", 0L) + 1)
    }
    fun denseLyrics(value: Boolean) = store.edit { putBoolean("dense", value) }
    fun setDenseFont(value: Int) = store.edit { putInt("dense_size_sp", value.coerceIn(denseSizeRange)) }
    fun writeAiTags(value: Boolean) = store.edit {
        putBoolean("ai_write_tags", value)
        putLong("tag_epoch", store.getLong("tag_epoch", 0L) + 1)
    }
    fun showRomanization(value: Boolean) = store.edit { putBoolean("romanization", value) }
}

@Composable internal fun rememberLyricDisplay(): LyricDisplay {
    val context = LocalContext.current.applicationContext
    val options = remember(context) { LyricDisplay(context.getSharedPreferences("lyric_layers", 0)) }
    DisposableEffect(options) {
        options.observe()
        onDispose { options.stop() }
    }
    return options
}

// Keep precise seeking when the timestamp rail is hidden.
internal fun lyricCuePosition(start: Long, offset: Int, duration: Long): Long {
    val adjusted = if (offset < 0 && start > Long.MAX_VALUE + offset) Long.MAX_VALUE else start.coerceAtLeast(0) - offset
    return adjusted.coerceIn(0L, if (duration > 0) duration else Long.MAX_VALUE)
}
