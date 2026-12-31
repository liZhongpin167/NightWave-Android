package io.github.lizhongpin167.nightwave.unified

import androidx.media3.common.Player
import io.github.lizhongpin167.nightwave.ui.PlayerPort

// One process, main thread. The service supplies its actual renderer, never a
// second MediaController. A stopped service must not keep a background queue alive.
internal object MixedSession {
    var player: Player? = null
        private set
    var refresh: (() -> Unit)? = null
        private set
    var queue: UnifiedQueue? = null
    var revision = 0L
        private set

    fun bind(engine: Player, invalidate: () -> Unit) {
        revision++
        player = engine
        refresh = invalidate
    }

    fun unbind(engine: Player) {
        if (player !== engine) return
        revision++
        player = null
        refresh = null
        queue?.serviceStopped()
    }

    fun playlistChanged() { revision++ }

    fun route(engine: Player): UnifiedQueue? {
        if (engine !== player || engine.isPlayingAd || engine.mediaItemCount != 1) return null
        val id = engine.currentMediaItem?.mediaId ?: return null
        return queue?.takeIf { it.ownsLibraryItem(id) }
    }
}

internal fun hasRunningMixedQueue() = MixedSession.queue?.active == true

internal fun routeMixedSpotify(port: PlayerPort, operation: String): Boolean {
    val queue = MixedSession.queue ?: return false
    if (!queue.controls(port, port.state.value.id)) return false
    when (operation) {
        "next" -> queue.next()
        "previous" -> queue.previous()
        else -> return false
    }
    return true
}

internal fun UnifiedOrder.afterEnd(repeat: Int): Int? = when {
    repeat == Player.REPEAT_MODE_ONE && selected != null -> index
    else -> successor(manual = repeat == Player.REPEAT_MODE_ALL)
}

// Shuffle the visible upcoming occurrences, not Media3's one-item timeline.
// A subsequent swipe still moves a real occurrence into the next slot.
internal class MixedShuffle {
    private var original: Map<Long, Int>? = null
    fun apply(order: UnifiedOrder, enabled: Boolean): UnifiedOrder {
        if (enabled == (original != null)) return order
        val cut = order.index + 1
        val future = order.rows.drop(cut)
        val next = if (enabled) {
            original = order.rows.mapIndexed { index, row -> row.id to index }.toMap()
            future.shuffled()
        } else {
            val ranks = requireNotNull(original)
            original = null
            future.sortedBy { ranks[it.id] ?: Int.MAX_VALUE }
        }
        return order.copy(rows = order.rows.take(cut) + next)
    }
}
