package io.github.lizhongpin167.nightwave.orbit

import kotlinx.coroutines.*
import java.io.IOException

internal enum class PollView(val interval: Long) {
    PLAYER(12_000), HOME(30_000), BROWSE(45_000), SETTINGS(60_000), PAUSED(60_000), EMPTY(120_000)
}

// Recompute against the last sample, not the last recomposition. Empty/paused
// screens back off, but expanding the player can wake the poller immediately.
internal fun nextPoll(view: PollView, last: Long, now: Long, end: Long?): Long {
    if (last == 0L) return 0L
    val due = if (end != null && end > last) minOf(last + view.interval, end + 800) else last + view.interval
    return (maxOf(last + 4200, due) - now).coerceAtLeast(0)
}

// Main-thread coordination, scoped to one controller. A disappearing page
// must not cancel a request another page is awaiting. Never share writes.
internal class SharedReads<T> {
    private class Pending<T>(val task: Deferred<T>, var readers: Int = 0)
    private val active = mutableMapOf<String,Pending<T>>()
    suspend fun get(key: String, load: suspend () -> T): T {
        val entry = active.getOrPut(key) {
            val context = currentCoroutineContext().minusKey(Job)
            Pending(CoroutineScope(context).async(start=CoroutineStart.LAZY) { load() })
        }
        entry.readers++
        try {
            return entry.task.await()
        } finally {
            if (--entry.readers == 0 && active[key] === entry) cancel(key)
        }
    }
    fun cancel(key: String) { active.remove(key)?.task?.cancel() }
    fun cancelPrefix(prefix: String) { active.keys.filter { it.startsWith(prefix) }.forEach(::cancel) }
    fun clear() { active.keys.toList().forEach(::cancel) }
}

internal fun IOException.canUseSnapshot() = when (this) {
    is Expired -> false
    is HttpError -> status == 429 || status in 500..599
    else -> true
}

internal const val FULL_SYNC_MS = 18 * 60 * 60_000L

// Saved tracks have no playlist snapshot_id. Reuse a tail only when the entire
// overlap (URI and added_at) agrees with a strictly front-only addition. A
// remote edit beyond that overlap is reconciled at the next full pass.
internal inline fun syncFavourites(previous: CachedShelf?, now: Long, fetch: (Int)->Page): Pair<Shelf,Long> {
    val first = fetch(0)
    val full = previous?.let { it.lastFull.takeIf { stamp -> stamp > 0 } ?: it.time }
    if (previous != null && full != null && now-full in 0 until FULL_SYNC_MS &&
        previous.complete() && first.offset == 0 && first.rows.size == LIMIT && first.next == LIMIT) {
        val old = previous.shelf.rows
        val growth = first.total - old.size
        if (growth in 0..(LIMIT-10) && old.size >= LIMIT &&
            first.rows.all { it.uri!=null && !it.addedAt.isNullOrBlank() } &&
            first.rows.drop(growth).withIndex().all { (i,row) ->
                row.uri == old[i].uri && row.addedAt == old[i].addedAt
            }) {
            val rows = first.rows + old.drop(LIMIT-growth)
            if (rows.all { it.uri!=null } && rows.map { it.uri }.toSet().size == rows.size)
                return Shelf(rows,(rows.size+LIMIT-1)/LIMIT,rows.size) to full
        }
    }
    return collectPages { offset -> if(offset==0) first else fetch(offset) } to now
}

internal data class PlaylistRead(val shelf: Shelf, val fallback: Boolean=false)

// A list snapshot is evidence only when the list was actually fetched after
// the cached detail. Never trust an old Row retained by navigation or search.
internal suspend fun syncPlaylist(
    old: CachedShelf?, now: Long, newerVersion: String?,
    version: suspend () -> String?, pages: suspend () -> Shelf,
    save: suspend (Shelf,String?) -> Unit
): PlaylistRead {
    if (old!=null && old.fresh(now,RECENT_MS) && (newerVersion==null || newerVersion==old.snapshot))
        return PlaylistRead(old.shelf)
    try {
        val current = if (newerVersion!=null && newerVersion==old?.snapshot) newerVersion else version()
        if (current!=null && old!=null && current==old.snapshot) {
            save(old.shelf,current)
            return PlaylistRead(old.shelf)
        }
        val rows = pages()
        // Avoid storing a mix of two revisions if the playlist was edited mid-read.
        if (current!=null && rows.pages>1 && version()!=current) throw Incomplete()
        save(rows,current)
        return PlaylistRead(rows)
    } catch (e: IOException) {
        if (old==null || !e.canUseSnapshot()) throw e
        return PlaylistRead(old.shelf, fallback=true)
    }
}
