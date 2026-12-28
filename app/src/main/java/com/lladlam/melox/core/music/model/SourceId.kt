// MiMo Music 1.3.1 / MeloX-Android, GPL-3.0. NightWave 2026-12-25: see THIRD_PARTY_NOTICES.md.
package com.lladlam.melox.core.music.model

/** Stable storage identity. A syntactically valid identity does not imply an installed provider. */
@JvmInline
value class SourceId private constructor(val value: String) {
    val builtIn: MusicSource?
        get() = MusicSource.entries.firstOrNull { it.storageValue == value }
    val displayName: String get() = builtIn?.displayName ?: value.removePrefix("plugin:")

    companion object {
        private val builtInNamespace = Regex("[a-z][a-z0-9_]{0,63}")
        private val pluginNamespace = Regex("plugin:[a-z0-9]+(?:-[a-z0-9]+)*(?:\\.[a-z0-9]+(?:-[a-z0-9]+)*)+")

        fun parse(value: String): SourceId? = value.takeIf {
            it.length <= 128 && (builtInNamespace.matches(it) || pluginNamespace.matches(it))
        }?.let(::SourceId)

        fun fromBuiltIn(source: MusicSource): SourceId = SourceId(source.storageValue)
    }
}
