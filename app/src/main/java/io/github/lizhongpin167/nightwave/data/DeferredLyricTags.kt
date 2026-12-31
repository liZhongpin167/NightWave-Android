package io.github.lizhongpin167.nightwave.data

import android.content.Context
import android.net.Uri
import android.system.Os
import android.system.StructStat
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.lyrics.LyricResult.Found
import io.github.lizhongpin167.nightwave.lyrics.lyricImportRevision
import io.github.lizhongpin167.nightwave.lyrics.ai.AiLyrics
import io.github.lizhongpin167.nightwave.lyrics.ai.AiSettings
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

internal data class AudioStamp(val key: String, val size: Long, val seconds: Long) {
    companion object {
        fun of(stat: StructStat) = AudioStamp("${stat.st_dev}:${stat.st_ino}", stat.st_size, stat.st_mtime)
        fun read(context: Context, uri: Uri): AudioStamp? = try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { of(Os.fstat(it.fileDescriptor)) }
        } catch (_: Exception) { null }
    }

    fun matches(track: Track) = size > 0 && (track.downloadPath.isNotBlank() ||
        ((track.size <= 0 || track.size == size) && (track.modified <= 0 || track.modified / 1000 == seconds)))
}

internal data class TagDraft(
    val track: Track, val stamp: AudioStamp, val base: Found, val translated: Found,
    val profile: AiSettings, val revision: Long, val preferenceEpoch: Long, val importRevision: Long
)

internal class DeferredLyricTags(private val app: NightWaveApp) {
    val files = TagFileGate()
    val lastResult = MutableStateFlow<TagStatus?>(null)
    val playback = TagPlayback<Deferred<TagDraft?>>(::submit)
    private val prefs get() = app.getSharedPreferences("lyric_layers", Context.MODE_PRIVATE)

    // Called from a main-thread effect AFTER rendering the translated layer.
    // The player, not the lyrics view, owns the pending result once offered.
    fun offer(track: Track, base: Found, translated: Found, profile: AiSettings, revision: Long) {
        val path = track.downloadPath.ifBlank { track.path }
        if (!path.startsWith("content://") || !playback.accepts(track.id)) return
        val epoch = prefs.getLong("tag_epoch", 0L)
        val imported = lyricImportRevision.value
        // Register before waiting on the provider. A slow stat must not miss EOF.
        playback.offer(track.id, app.scope.async {
            val stamp = AudioStamp.read(app, Uri.parse(path)) ?: return@async null
            if (!stamp.matches(track)) return@async null
            TagDraft(track, stamp, base, translated, profile, revision, epoch, imported)
        })
    }

    private fun submit(pending: Deferred<TagDraft?>) {
        app.scope.launch {
            val draft = pending.await()
            if (draft == null) {
                lastResult.value = TagStatus.SKIP
                return@launch
            }
            val ai = AiLyrics.get(app)
            fun permitted() = !playback.owns(draft.track.id) && ai.revision.value == draft.revision &&
                ai.settings.value === draft.profile && draft.profile.enabled &&
                prefs.getBoolean("translation", false) && prefs.getBoolean("ai_write_tags", false) &&
                prefs.getLong("tag_epoch", 0L) == draft.preferenceEpoch && lyricImportRevision.value == draft.importRevision
            // onMediaItemTransition may precede the Media3 loader's close().
            for (i in 0 until 200) {
                if (!permitted()) return@launch
                if (!files.reading(draft.stamp.key)) break
                delay(50)
            }
            if (!permitted()) return@launch
            if (files.reading(draft.stamp.key)) {
                lastResult.value = TagStatus.SKIP
                return@launch
            }
            val result = try { AiTagWriter.write(app, draft, ::permitted) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { TagStatus.ERROR }
            if (permitted()) lastResult.value = result
        }
    }
}
