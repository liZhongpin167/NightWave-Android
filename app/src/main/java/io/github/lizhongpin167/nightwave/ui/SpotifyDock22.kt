package io.github.lizhongpin167.nightwave.ui

/** No library tab or size class is involved in picking a transport. A passive
 * Connect preview must never cover a local queue, and a stale paused library
 * item must not replace a carried Spotify session when the tab changes. */
internal fun useSpotifyDock22(deviceId: String?, streamed: Playing?, native: Playing): Boolean {
    if (streamed == null || deviceId.isNullOrBlank() || streamed.device?.id != deviceId) return false
    val row = streamed.metadata ?: return false
    if (row.sourceId != "spotify" || row.id.isBlank() || streamed.id != row.id || streamed.standbyLabel != null)
        return false
    if (native.playing || native.playRequested && native.id.isNotBlank()) return false
    return true
}
