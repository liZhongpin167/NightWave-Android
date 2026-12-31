package io.github.lizhongpin167.nightwave.provider.kugou

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.musicone.source.sdk.SourceLibrarySection
import kotlinx.coroutines.*

// Main-thread state, like KgAccount. A page owns the spinner; a shared metadata
// preload does not. Closing and reopening the same object still creates a new owner.
internal class KgPageRequest {
    private var generation = 0L
    private var job: Job? = null
    var loading by mutableStateOf(false)
        private set

    fun cancel() {
        generation++
        job?.cancel()
        job = null
        loading = false
    }

    fun start(scope: CoroutineScope, interrupted: () -> Unit, read: suspend CoroutineScope.() -> Unit) {
        if (loading || !scope.isActive) return
        val token = ++generation
        loading = true
        val next = scope.launch(start = CoroutineStart.LAZY) {
            try {
                read()
            } catch (cancel: CancellationException) {
                // Only the shared request was cancelled: leave a usable retry action.
                if (!isActive || generation != token) throw cancel
                interrupted()
            } finally {
                if (generation == token) {
                    loading = false
                    job = null
                }
            }
        }
        job = next
        next.start()
    }
}

// Never suspend the SDK change collector. A burst while refreshing/paused is
// consumed as one set of dirty sections once reads are allowed again.
internal class KgShelfChanges {
    private val pending = mutableSetOf<SourceLibrarySection>()
    fun offer(parts: Collection<SourceLibrarySection>) { pending.addAll(parts) }
    fun clear() = pending.clear()
    fun take(blocked: Boolean): Set<SourceLibrarySection>? {
        if (blocked || pending.isEmpty()) return null
        return pending.toSet().also { pending.clear() }
    }
}

// Only successfully read sections may invalidate existing pages. An account
// favorites notification can mean a same-count edit with a lagging list_ver.
internal fun kgChangedShelves(previous: KgShelves, updated: KgShelves, notified: Boolean): Set<String> =
    buildSet {
        for ((part, rows) in updated) {
            val current = rows.associateBy { it.stableId }
            for (old in previous[part].orEmpty()) {
                val fresh = current[old.stableId]
                if ((notified && part == SourceLibrarySection.FAVORITE_TRACKS) ||
                    fresh == null || fresh.count != old.count || fresh.payload != old.payload)
                    add(old.stableId)
            }
        }
    }
