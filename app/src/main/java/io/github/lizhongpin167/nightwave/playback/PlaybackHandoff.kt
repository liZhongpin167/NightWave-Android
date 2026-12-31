package io.github.lizhongpin167.nightwave.playback

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Main-thread bridge between the two renderers, independent of which library is
 * visible. Registering, refreshing Connect, or receiving a remote preview never
 * requests playback. Only an explicitly requested, confirmed local start does.
 */
internal class PlaybackHandoff(private val clock: () -> Long = { SystemClock.elapsedRealtime() }) {
    private var pauseLibrary: (() -> Unit)? = null
    private var pauseSpotify: (() -> Unit)? = null
    internal class Request(val device: String, val uri: String?, val until: Long, var superseded: Boolean = false)
    private var request: Request? = null
    private var spotifyOwner: String? = null
    private var libraryRequested = false

    // The visible transport outlives a pause. Do not use spotifyOwner for this:
    // that field is intentionally cleared when listening-time accounting stops.
    private val visibleSpotify = MutableStateFlow<String?>(null)
    val dockDevice = visibleSpotify.asStateFlow()

    // A Connect renderer is never a local audio claim. Only carry an already
    // playing device the user was looking at when they left Spotify.
    fun carrySpotify(device: String?, playing: Boolean) {
        if (playing && !device.isNullOrBlank() && !libraryRequested) visibleSpotify.value = device
    }

    // Order async QQ/cloud selections by the user's tap, not by when the SDK replies.
    var spotifyRequestRevision = 0L
        private set

    // Already-running recovery work is retired only on an actual handoff.
    var spotifyRevision = 0L
        private set

    fun bindLibrary(pause: () -> Unit): () -> Unit {
        libraryRequested = false
        pauseLibrary = pause
        return {
            if (pauseLibrary === pause) {
                pauseLibrary = null
                libraryRequested = false
            }
        }
    }

    fun bindSpotify(pause: () -> Unit): () -> Unit {
        cancelSpotify()
        pauseSpotify = pause
        return {
            if (pauseSpotify === pause) {
                pauseSpotify = null
                cancelSpotify()
            }
        }
    }

    // A buffering or focus recovery also raises isPlaying; neither is a new selection.
    fun requestLibrary() { libraryRequested = true }
    fun cancelLibrary() { libraryRequested = false }

    fun libraryStarted() {
        if (!libraryRequested) return
        libraryRequested = false
        visibleSpotify.value = null
        supersedeSpotify()
        pauseSpotify?.invoke()
    }

    fun requestSpotify(device: String, uri: String?): Request? {
        if (device.isBlank()) return null
        spotifyRequestRevision++
        libraryRequested = false
        // A skip in a provider-owned queue may not expose the upcoming URI.
        return Request(device, uri, clock() + 30_000L).also { request = it }
    }

    fun rejectSpotify(failed: Request) {
        if (request === failed) request = null
    }

    fun supersedeSpotify() {
        // Keep the cancelled target until its late start can be silenced.
        request?.superseded = true
        spotifyOwner = null
    }

    fun cancelSpotify() {
        request = null
        spotifyOwner = null
        visibleSpotify.value = null
    }

    /** Only an accepted renderer may accrue time, including subsequent automatic tracks. */
    fun spotifyPlaying(device: String, uri: String?, original: String?): Boolean {
        if (uri.isNullOrBlank()) return false
        val pending = request
        if (pending != null && clock() > pending.until) request = null
        else if (pending != null && device == pending.device &&
            (pending.uri == null || pending.uri == uri || pending.uri == original)) {
            request = null
            if (pending.superseded) {
                pauseSpotify?.invoke()
                return false
            }
            spotifyOwner = device
            // A newer library selection still preparing must be allowed to finish.
            if (!libraryRequested) {
                visibleSpotify.value = device
                spotifyRevision++
                pauseLibrary?.invoke()
            }
        }
        return device == spotifyOwner
    }
}
