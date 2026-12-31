package io.github.lizhongpin167.nightwave.ui

import androidx.media3.common.Player
import io.github.lizhongpin167.nightwave.data.Track
import kotlinx.coroutines.flow.StateFlow

enum class QueueOwner { NONE, NIGHTWAVE, REMOTE_DEVICE, PROVIDER }

data class PlaybackDevice(val id: String, val name: String, val remote: Boolean)

data class PlaybackCapabilities(
    val canToggle: Boolean,
    val canPrevious: Boolean,
    val canNext: Boolean,
    val canSeek: Boolean,
    val canChangeMode: Boolean
)

internal enum class PreviousAction { SKIP, RESTART, DISABLED }
internal val Playing.previousAction:PreviousAction
    get() = when {
        capabilities.canPrevious -> PreviousAction.SKIP
        capabilities.canSeek && remoteLabel != null -> PreviousAction.RESTART
        else -> PreviousAction.DISABLED
    }

/** Position is deliberately not part of this snapshot: a clock tick is not a track change. */
data class Playing(val id: String = "", val playing: Boolean = false, val duration: Long = 0,
                   val buffering: Boolean = false, val shuffle: Boolean = false, val repeat: Int = Player.REPEAT_MODE_OFF,
                   val error: String = "", val playRequested: Boolean = false,
                   val canNext: Boolean = true, val canPrevious: Boolean = true, val canSeek: Boolean = true,
                   val metadata: Track? = null, val previewDevice: String? = null,
                   val standbyLabel: String? = null, val canToggle: Boolean = true,
                   val device: PlaybackDevice? = null,
                   val queueOwner: QueueOwner = when {
                       standbyLabel != null || id.isBlank() -> QueueOwner.NONE
                       device?.remote == true || previewDevice != null -> QueueOwner.REMOTE_DEVICE
                       else -> QueueOwner.NIGHTWAVE
                   },
                   val canChangeMode: Boolean? = null) {
    val remoteLabel = if (device == null) previewDevice else device.name.takeIf { device.remote }

    // Derived on every snapshot (including copy); a standby card is a start action, not a live queue.
    private val active = id.isNotBlank() && standbyLabel == null
    val capabilities = PlaybackCapabilities(
        canToggle = id.isNotBlank() && canToggle,
        canPrevious = active && canPrevious,
        canNext = active && canNext,
        canSeek = active && canSeek,
        canChangeMode = active && (canChangeMode ?: (remoteLabel == null))
    )
}

/** An optional action is both the declaration of support and its implementation. */
class PlayerActions(
    val source: String = "",
    lyrics: Boolean = false,
    val favorite: ((Track) -> Unit)? = null,
    val mode: (() -> Unit)? = null,
    val devices: (() -> Unit)? = null,
    val original: (() -> Unit)? = null,
    val artist: ((Track) -> Unit)? = null,
    val remoteQueue: (() -> Unit)? = null,
    val album: ((Track) -> Unit)? = null,
    val origin: ((Track) -> PlayerOrigin?)? = null
) {
    // Connect and fallback ports may expose only a queue. Spotify artwork still opens lyrics.
    val lyrics = lyrics || source == "Spotify"
}

internal enum class CoverTap { LYRICS, QUEUE, DEVICES, CLOSE }

// The same artwork is used by the compact and split layouts. A local queue,
// Spotify Connect or a mixed queue must never steal an available lyrics action.
internal fun PlayerActions.coverTap(queueAvailable: Boolean) = when {
    lyrics -> CoverTap.LYRICS
    queueAvailable -> CoverTap.QUEUE
    devices != null -> CoverTap.DEVICES
    else -> CoverTap.CLOSE
}

class PlayerOrigin(val label:String, val open:()->Unit)

interface PlayerPort {
    val state: StateFlow<Playing>
    val position: StateFlow<Long>
    val actions: PlayerActions
    fun seek(value: Long)
    fun toggle()
    fun previous()
    fun next()
}

/** The engine index wins over a lookup by id (a local timeline may have duplicates). */
internal data class QueueCursor(val count: Int, val index: Int) {
    val valid get() = index in 0 until count
    val firstVisible get() = if (valid) (index - 1).coerceAtLeast(0) else 0
    val hasNext get() = valid && index + 1 < count
}
