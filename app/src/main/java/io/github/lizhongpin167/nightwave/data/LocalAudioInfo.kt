package io.github.lizhongpin167.nightwave.data

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class AudioInfo(
    val bitrate: Long = 0, val sampleRate: Long = 0, val durationMs: Long = 0, val bytes: Long = 0
) {
    fun merge(other: AudioInfo) = AudioInfo(
        if (bitrate > 0) bitrate else other.bitrate,
        if (sampleRate > 0) sampleRate else other.sampleRate,
        if (durationMs > 0) durationMs else other.durationMs,
        if (bytes > 0) bytes else other.bytes
    )

    // Bytes / milliseconds gives kilobits/s after multiplying by eight.
    // This includes file headers and artwork, so never present it as a measured stream rate.
    fun bitrateLabel(): String? = when {
        bitrate >= 1000 -> "${bitrate / 1000} kbps"
        bytes > 0 && durationMs > 0 -> (bytes * 8.0 / durationMs).toLong()
            .takeIf { it > 0 }?.let { "≈ $it kbps" }
        else -> null
    }
}

internal fun Track.needsLocalInfo(source: Source?) =
    source?.kind == SourceKind.LOCAL.name && source.id == sourceId && path.startsWith("content://") &&
        (bitrate <= 0 || sampleRate <= 0 || duration <= 0 || size <= 0)

// Only the local item currently shown in the sheet. No playback, file edits or network fallback.
internal suspend fun Context.readLocalInfo(track: Track, source: Source?): AudioInfo = withContext(Dispatchers.IO) {
    if (!track.needsLocalInfo(source)) return@withContext AudioInfo()
    val uri = Uri.parse(track.path)
    var info = AudioInfo()
    try {
        contentResolver.openAssetFileDescriptor(uri, "r")?.use { fd ->
            info = AudioInfo(bytes = fd.length.coerceAtLeast(0))
            val extractor = MediaExtractor()
            try {
                if (fd.declaredLength >= 0) extractor.setDataSource(fd.fileDescriptor, fd.startOffset, fd.declaredLength)
                else extractor.setDataSource(fd.fileDescriptor)
                for (i in 0 until extractor.trackCount) {
                    val f = extractor.getTrackFormat(i)
                    if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") != true) continue
                    fun number(key: String) = if (f.containsKey(key)) f.getInteger(key).toLong() else 0L
                    info = info.copy(sampleRate = number(MediaFormat.KEY_SAMPLE_RATE),
                        bitrate = number(MediaFormat.KEY_BIT_RATE),
                        durationMs = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) / 1000 else 0)
                    break
                }
            } finally { extractor.release() }
        }
    } catch (_: Exception) { ensureActive() }
    ensureActive()
    if ((info.bitrate <= 0 && track.bitrate <= 0) || (info.sampleRate <= 0 && track.sampleRate <= 0) ||
        (info.durationMs <= 0 && track.duration <= 0)) {
        try {
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(this@readLocalInfo, uri)
                fun number(key: Int) = reader.extractMetadata(key)?.toLongOrNull() ?: 0L
                info = info.merge(AudioInfo(number(MediaMetadataRetriever.METADATA_KEY_BITRATE),
                    if (Build.VERSION.SDK_INT >= 31) number(MediaMetadataRetriever.METADATA_KEY_SAMPLERATE) else 0,
                    number(MediaMetadataRetriever.METADATA_KEY_DURATION)))
            } finally { reader.release() }
        } catch (_: Exception) { ensureActive() }
    }
    info
}
