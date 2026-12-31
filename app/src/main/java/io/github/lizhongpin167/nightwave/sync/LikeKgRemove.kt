package io.github.lizhongpin167.nightwave.sync

import android.content.res.Resources
import com.musicone.source.sdk.SourceTrackDetails
import io.github.lizhongpin167.nightwave.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal fun kgIsLiked(result: LikeResult?) = result == LikeResult.ADDED || result == LikeResult.PRESENT

internal fun MutableStateFlow<Map<String, LikeResult>>.applyKgLookup(
    key: String, prior: LikeResult?, liked: Boolean
) = update { rows ->
    if (rows[key] != prior || prior == LikeResult.RUNNING) rows
    else rows + (key to if (liked) LikeResult.PRESENT else LikeResult.ABSENT)
}

// A dialog can outlive a refresh. Only one of the player and menu may claim the same heart.
internal fun MutableStateFlow<Map<String, LikeResult>>.claimKgRemoval(key: String): LikeResult? {
    while (true) {
        val before = value
        val prior = before[key]
        if (!kgIsLiked(prior)) return null
        if (compareAndSet(before, before + (key to LikeResult.RUNNING))) return prior
    }
}

// Keep the last confirmed heart on a failed/uncertain write. Never recreate a cleared account.
internal fun MutableStateFlow<Map<String, LikeResult>>.finishKgRemoval(
    key: String, prior: LikeResult, result: LikeResult
): Boolean {
    while (true) {
        val before = value
        if (before[key] != LikeResult.RUNNING) return false
        val after = when (result) {
            LikeResult.REMOVED, LikeResult.ABSENT -> before + (key to result)
            LikeResult.CHANGED -> before - key
            else -> before + (key to prior)
        }
        if (compareAndSet(before, after)) return true
    }
}

// RUNNING alone cannot identify the operation: signing back into the same account
// can create a second request for the same song before the first one unwinds.
internal class KgPending(
    private val state: MutableStateFlow<Map<String, LikeResult>>, private val owner: () -> String?
) {
    private class Ticket(val key: String, val account: String, val removalPrior: LikeResult?) {
        var invalid = false
    }
    private val tickets = mutableMapOf<String, Ticket>()

    @Synchronized fun clear() {
        tickets.clear()
        state.value = emptyMap()
    }

    private fun owns(account: String) = try { owner() == account } catch (_: Exception) { false }

    @Synchronized private fun claim(key: String, account: String, removing: Boolean): Ticket? {
        if (account.isBlank() || !owns(account)) return null
        val prior = if (removing) {
            state.claimKgRemoval(key) ?: return null
        } else {
            while (true) {
                val before = state.value
                if (before[key] == LikeResult.RUNNING) return null
                if (state.compareAndSet(before, before + (key to LikeResult.RUNNING))) break
            }
            null
        }
        return Ticket(key, account, prior).also { tickets[key] = it }
    }

    @Synchronized private fun current(ticket: Ticket): Boolean {
        if (tickets[ticket.key] !== ticket || ticket.invalid) return false
        if (!owns(ticket.account)) ticket.invalid = true
        return !ticket.invalid
    }

    @Synchronized private fun finish(ticket: Ticket, result: LikeResult): Boolean {
        val key = ticket.key
        if (tickets[key] !== ticket) return false
        val outcome = if (current(ticket)) result else LikeResult.CHANGED
        if (ticket.removalPrior != null) {
            if (!state.finishKgRemoval(key, ticket.removalPrior, outcome)) return false
        } else while (true) {
            val before = state.value
            if (before[key] != LikeResult.RUNNING) return false
            val after = if (outcome == LikeResult.CHANGED) before - key else before + (key to outcome)
            if (state.compareAndSet(before, after)) break
        }
        return outcome != LikeResult.CHANGED
    }

    @Synchronized private fun release(ticket: Ticket) {
        if (tickets[ticket.key] !== ticket) return
        if (state.value[ticket.key] == LikeResult.RUNNING) finish(ticket, LikeResult.UNKNOWN)
        tickets.remove(ticket.key)
    }

    fun submit(scope: CoroutineScope, lane: Mutex, key: String, account: String, removing: Boolean,
               request: suspend (allowed: () -> Boolean) -> LikeResult,
               report: suspend (result: LikeResult, current: () -> Boolean) -> Unit): Job? {
        val ticket = claim(key, account, removing) ?: return null
        val job = scope.launch {
            val result = try {
                lane.withLock {
                    val allowed = { current(ticket) && state.value[key] == LikeResult.RUNNING }
                    if (allowed()) request(allowed) else LikeResult.CHANGED
                }
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive()
                LikeResult.UNKNOWN
            } catch (_: Exception) { LikeResult.FAILED }
            if (finish(ticket, result)) report(result) { current(ticket) }
        }
        // Also runs for a cancelled scope that never entered the launch body.
        job.invokeOnCompletion { release(ticket) }
        return job
    }
}

internal fun LikeSync.removeKg(song: SourceTrackDetails, res: Resources) = changeKg(song, res, removing = true)

internal fun kgRemovalLabel(result: LikeResult) = when (result) {
    LikeResult.REMOVED -> R.string.kg_remove_done
    LikeResult.ABSENT -> R.string.kg_already_absent
    LikeResult.UNKNOWN -> R.string.kg_remove_unknown
    else -> R.string.kg_remove_failed
}
