package io.github.lizhongpin167.nightwave.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.cloud.cloud
import io.github.lizhongpin167.nightwave.data.Source
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.data.sonic
import io.github.lizhongpin167.nightwave.playback.cachePlayback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

internal fun trackCacheRoute(track: Track, playing: Playing, source: Source?, limitMb: Int): Boolean {
    if (playing.id.isBlank() || playing.id != track.id || playing.queueOwner != QueueOwner.NIGHTWAVE ||
        playing.remoteLabel != null || playing.standbyLabel != null) return false
    if (source == null || source.id != track.sourceId || track.cloud || track.providerManaged)
        return false
    // The network-dependent Sonic check is deferred to the IO read below.
    return cachePlayback(source.kind, track.downloadPath.isNotBlank(), 0) { limitMb }
}

internal inline fun trackCacheMegabytes(
    source: Source, serverBitrate: () -> Int, cachedBytes: () -> Long
): Double? {
    if (source.sonic && serverBitrate() != 0) return null
    return cachedBytes().takeIf { it > 0 }?.div(1048576.0)
}

@Composable internal fun trackCacheLabel(model: PlayerPort, track: Track): String? {
    if (model !is PlayerModel || track.providerManaged) return null
    val playing by model.state.collectAsStateWithLifecycle()
    val sources by model.sources.collectAsStateWithLifecycle()
    val appearance by model.appearance.collectAsStateWithLifecycle()
    val source = sources.firstOrNull { it.id == track.sourceId } ?: return null
    if (!trackCacheRoute(track, playing, source, appearance.audioCacheMb)) return null

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val app = model.app
    // Restarting a produceState effect alone retains the last value. Reset the state itself
    // when the active song or any input to MetadataCache.key changes.
    val mb by key(app, lifecycle, track.id, track.sourceId, track.path, track.size, track.modified, source.kind) {
        produceState<Double?>(null) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    while (isActive) {
                        value = withContext(Dispatchers.IO) {
                            try {
                                trackCacheMegabytes(source, { app.cloud.serverBitrate() }) { app.cachedTrackBytes(track) }
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                null
                            }
                        }
                        delay(2_000L)
                    }
                } finally {
                    value = null
                }
            }
        }
    }
    val amount = mb ?: return null
    return if (amount < 0.05) word(R.string.cache_small)
    else language().res.getString(R.string.cache_usage, amount)
}
