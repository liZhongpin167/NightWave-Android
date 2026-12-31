package io.github.lizhongpin167.nightwave.sync

import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.ConcurrentHashMap

/** Source callbacks can arrive while an HTTP write is awaiting its receipt.
 * Queue action boundaries, not individual requests: providers run in parallel within
 * one action, and the following undo sees all confirmed receipts before it starts. */
internal class LikeLedgerQueue(scope: CoroutineScope, onError: suspend () -> Unit) {
    private val actions = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val latest = ConcurrentHashMap<Triple<Platform, String, Any>, Any>()

    init {
        scope.launch {
            for (action in actions) try {
                action()
            } catch (_: Exception) {
                ensureActive()
                onError()
            }
        }
    }

    fun submit(action: suspend () -> Unit) {
        actions.trySend(action)
    }

    fun pending(point: LikePoint) = latest.containsKey(point.identity)

    @Synchronized fun observe(source: LikePoint, action: suspend (current: () -> Boolean) -> Unit) {
        val key = source.identity
        val ticket = Any()
        latest[key] = ticket
        submit {
            try { action { latest[key] === ticket } }
            finally { latest.remove(key, ticket) }
        }
    }
}

internal fun undoTargets(
    group: List<LikePoint>, source: LikePoint, selected: Set<Platform>, owners: Map<Platform, String?>
): List<LikePoint> {
    if (owners[source.platform] != source.account || group.any { it.key.isNullOrBlank() } ||
        group.none { it.matches(source) }) return emptyList()
    return group.filter { it.platform != source.platform && it.platform in selected &&
        it.pick != null && owners[it.platform] == it.account }
}
