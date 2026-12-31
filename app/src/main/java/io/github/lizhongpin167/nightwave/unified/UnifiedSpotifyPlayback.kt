package io.github.lizhongpin167.nightwave.unified

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import io.github.lizhongpin167.nightwave.orbit.Now
import io.github.lizhongpin167.nightwave.orbit.OrbitController
import io.github.lizhongpin167.nightwave.orbit.SpotifyAccountState
import io.github.lizhongpin167.nightwave.orbit.kind
import io.github.lizhongpin167.nightwave.provider.SpotifyProvider
import io.github.lizhongpin167.nightwave.sync.Platform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal enum class UnifiedStatus { STARTING, PLAYING, PAUSED, ENDED, FAILED, REPLACED, SUSPENDED }
internal class UnifiedSpotifyInterrupted(val replaced: Boolean) : CancellationException()

/** One occurrence, not a URI-indexed cache. Only Orbit's fresh start receipt can accept it. */
internal class UnifiedSpotifyTurn(
    val owner: String, val uri: String, val device: String,
    checkCaller: () -> Unit
) {
    var status by mutableStateOf(UnifiedStatus.STARTING)
        private set
    val active get() = status == UnifiedStatus.STARTING || status == UnifiedStatus.PLAYING ||
        status == UnifiedStatus.PAUSED
    @Volatile var cancelled = false
        private set
    @Volatile var attempted = false
        private set
    @Volatile private var caller: (() -> Unit)? = checkCaller
    private var tail: Job? = null
    private var pausing = false
    private var finishing = false
    private var wrapped = false

    // Transport may still be verifying the device on IO after the UI has skipped this row.
    @Synchronized fun beforeWrite() {
        caller?.invoke()
        caller = null
        if (cancelled) throw CancellationException()
        attempted = true
    }

    fun matches(n: Now?) = n != null && n.context == null && n.matches(device, uri)

    fun needsConnectConfirmation(local: Boolean, sample: Now?) =
        !local && status == UnifiedStatus.PLAYING && sample?.playing == true && matches(sample)

    fun staleRemote(local: Boolean, sample: Now?, elapsed: Long) =
        needsConnectConfirmation(local, sample) && elapsed >= 90_000L

    fun accept(n: Now?) {
        if (status != UnifiedStatus.STARTING) return
        caller = null
        status = if (matches(n) && n?.playing == true) UnifiedStatus.PLAYING else UnifiedStatus.FAILED
    }

    @Synchronized fun cancel(reason: UnifiedStatus) {
        cancelled = true
        caller = null
        tail?.cancel()
        if (active) status = reason
    }

    // Includes hardware/notification requests, not just the mixed queue's button.
    fun controlIntent(op: String) {
        if (!active) return
        when (op) {
            "pause" -> if (!finishing) pausing = true
            "play", "seek" -> {
                tail?.cancel()
                pausing = false
                finishing = false
            }
        }
    }

    // SDKs may publish an idle sample, a pause at the duration, or a reset to zero.
    // A clock tick alone is not an end receipt; a new device or track is a takeover.
    fun observe(previous: Now?, previousPosition: Long, sample: Now?) {
        if (!active || status == UnifiedStatus.STARTING) return
        val duration = previous?.row?.duration ?: 0
        val atEnd = !pausing && previous?.playing == true && duration > 0 &&
            previousPosition >= duration - 1_000L
        wrapped = atEnd && sample != null && sample.playing && sample.repeat != "off" &&
            sample.pos < 2_000 && sample.pos < previousPosition
        if (wrapped) finishing = false
        status = when {
            sample == null && atEnd -> UnifiedStatus.ENDED
            sample == null || !matches(sample) -> UnifiedStatus.REPLACED
            sample.playing -> UnifiedStatus.PLAYING
            finishing || atEnd && (sample.pos <= 500 || sample.pos >= duration - 750) -> UnifiedStatus.ENDED
            else -> UnifiedStatus.PAUSED
        }
        if (sample?.playing != true) pausing = false
    }

    // Do not change the account's repeat, shuffle or autoplay preferences. Arm only
    // from actual playback samples, and advance only after observing pause/idle.
    fun protectTail(scope: CoroutineScope, c: OrbitController, sample: Now?) {
        tail?.cancel()
        if (status != UnifiedStatus.PLAYING || sample == null || !matches(sample) ||
            sample.row.duration <= 0 || finishing || pausing) return
        val remaining = if (wrapped) 0L else sample.row.duration.toLong() - sample.pos
        if (c.local && remaining > 25_000L) return
        tail = scope.launch {
            // Connect first re-reads the exact device and URI before sending pause.
            delay((remaining - if (c.local) 80L else 400L).coerceAtLeast(1L))
            if (c.unifiedTurn !== this@UnifiedSpotifyTurn || status != UnifiedStatus.PLAYING ||
                pausing || !matches(c.track) || !c.state.value.capabilities.canToggle ||
                !c.enabled || c.portraitOwner != "spotify:" + owner) return@launch
            finishing = true
            c.toggle()
        }
    }
}

private fun SpotifyProvider.owns(track: UnifiedTrack) =
    track.platform == Platform.SPOTIFY && track.owner.isNotBlank() &&
        track.spotify?.uri == track.key && track.key.kind() == "track" &&
        controller.enabled && controller.portraitOwner == "spotify:" + track.owner

private fun SpotifyProvider.turn(track: UnifiedTrack) = controller.unifiedTurn?.takeIf {
    it.owner == track.owner && it.uri == track.key && controller.connected && owns(track)
}

// Called on Main. Do not restore a second grant or start a second WebView for the mixed queue.
internal suspend fun SpotifyProvider.playUnified(track: UnifiedTrack): Boolean {
    val row = track.spotify ?: return false
    val c = controller
    if (!owns(track)) return false
    var pending: UnifiedSpotifyTurn? = null
    var accepted = false
    var remote = false
    try {
        accepted = withTimeoutOrNull(20_000L) {
            snapshotFlow { c.accountState }.first { it != SpotifyAccountState.RESTORING }
            if (!c.connected || !owns(track)) return@withTimeoutOrNull false
            c.awaitUnifiedStart()
            if (c.output == null) c.discoverUnifiedOutput()
            snapshotFlow { c.ready || !c.connected }.first { it }
            val target = c.output ?: return@withTimeoutOrNull false
            if (!c.connected || !owns(track) || !c.ready) return@withTimeoutOrNull false
            val deadline = currentCoroutineContext().job
            val ticket = UnifiedSpotifyTurn(track.owner, track.key, target.id) {
                deadline.ensureActive()
            }
            pending = ticket
            remote = !c.local
            c.startUnified(row, ticket)
            snapshotFlow { ticket.status }.first { it != UnifiedStatus.STARTING } == UnifiedStatus.PLAYING &&
                turn(track) === ticket
        } == true
        if (!accepted) pending?.let { ticket ->
            if (ticket.status == UnifiedStatus.REPLACED || c.unifiedTurn !== ticket)
                throw UnifiedSpotifyInterrupted(replaced = true)
            // A lost response to a Connect write is not proof of rejection. Don't
            // bring up a second renderer until the first one's state is known.
            if (remote && ticket.attempted) throw UnifiedSpotifyInterrupted(replaced = false)
        }
        return accepted
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return false
    } finally {
        if (!accepted) pending?.let { c.abortUnified(it) }
    }
}

internal fun SpotifyProvider.unifiedStatus(track: UnifiedTrack): UnifiedStatus {
    val ticket = turn(track) ?: return UnifiedStatus.REPLACED
    if (ticket.staleRemote(controller.local, controller.track, controller.unifiedSampleAge))
        ticket.cancel(UnifiedStatus.SUSPENDED)
    return ticket.status
}

internal fun SpotifyProvider.unifiedPosition(track: UnifiedTrack): Long {
    val ticket = turn(track) ?: return 0
    if (!ticket.matches(controller.track)) return 0
    controller.tick()
    return controller.position.value
}

internal fun SpotifyProvider.unifiedToggle(track: UnifiedTrack) {
    val ticket = turn(track) ?: return
    if (!ticket.active || !ticket.matches(controller.track) ||
        !controller.state.value.capabilities.canToggle) return
    controller.toggle()
}

internal fun SpotifyProvider.unifiedPause(track: UnifiedTrack) {
    if (unifiedStatus(track) == UnifiedStatus.PLAYING) unifiedToggle(track)
}

internal suspend fun SpotifyProvider.unifiedStop(track: UnifiedTrack): Boolean {
    val ticket = turn(track) ?: return false
    if (ticket.status == UnifiedStatus.PLAYING) unifiedPause(track)
    val stopped = withTimeoutOrNull(7_000L) {
        snapshotFlow { ticket.status }.first { it != UnifiedStatus.PLAYING }
    }
    if (stopped != UnifiedStatus.PAUSED && stopped != UnifiedStatus.ENDED) return false
    ticket.cancel(UnifiedStatus.REPLACED)
    return true
}
