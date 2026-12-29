package io.github.lizhongpin167.nightwave.playback

import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import io.github.lizhongpin167.nightwave.cloud.cloud
import io.github.lizhongpin167.nightwave.data.LibraryVersion
import io.github.lizhongpin167.nightwave.data.Track

// Don't walk the whole library for a broken output device or a player-wide failure.
internal fun trackFailure(code: Int, sourceError: Boolean) = sourceError ||
    code in PlaybackException.ERROR_CODE_IO_UNSPECIFIED..PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE ||
    code in PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED..PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ||
    code in PlaybackException.ERROR_CODE_DECODER_INIT_FAILED..PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED

/** Follow the engine's shuffle order, never the session's manual wrap-to-first command. */
internal fun nextAfterFailure(
    current: Int, count: Int, repeatMode: Int, shuffle: Boolean, failed: Set<String>,
    nextWindow: (Int, Int, Boolean) -> Int, mediaId: (Int) -> String
): Int? {
    if (current !in 0 until count) return null
    val mode = if (repeatMode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
    var index = current
    repeat(count - 1) {
        index = nextWindow(index, mode, shuffle)
        if (index !in 0 until count || index == current) return null
        if (mediaId(index) !in failed) return index
    }
    return null
}

// Only the JS plugin path has a local-library fallback. QQ must resolve its own entitlement.
internal fun Track.libraryAlternative(versions: List<LibraryVersion>, failed: Set<String>): String? {
    if (!cloud || artist.isBlank()) return null
    return versions.asSequence().filter {
        it.id !in failed && it.title.equals(title, true) && it.artist.equals(artist, true) &&
            (duration <= 0 || it.duration <= 0 || kotlin.math.abs(it.duration - duration) < 3000)
    }.minByOrNull { if (it.offline) 0 else 1 }?.id
}
