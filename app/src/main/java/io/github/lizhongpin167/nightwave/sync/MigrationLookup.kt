package io.github.lizhongpin167.nightwave.sync

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

// A serial lane. Count elapsed work towards the gap, never bank idle time for a burst.
internal class MigrationPacer(
    private val gapMs: Long,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val wait: suspend (Long) -> Unit = { delay(it) }
) {
    private var started: Long? = null
    suspend fun next() {
        currentCoroutineContext().ensureActive()
        started?.let {
            val remaining = gapMs - (clock() - it).coerceAtLeast(0L)
            if (remaining > 0) wait(remaining)
        }
        currentCoroutineContext().ensureActive()
        started = clock()
    }
}

/** A single preview owns one serial search lane. No account, transport or add closures retained. */
internal class MigrationLookup(
    private val clock: () -> Long = { System.nanoTime() / 1_000_000L },
    private val wait: suspend (Long) -> Unit = { delay(it) }
) {
    private val recent = LinkedHashMap<String, List<MatchRow>>(96, 0.75f, true)
    private val pace = MigrationPacer(650L, clock, wait)

    suspend fun query(term: String, allowed: () -> Boolean, fetch: suspend (String) -> List<MatchRow>): List<MatchRow> {
        val context = currentCoroutineContext()
        context.ensureActive()
        if (!allowed()) throw MigrationChanged()
        val key = term.trim().lowercase(java.util.Locale.ROOT)
        recent[key]?.let { return it }
        // Start-to-start, not response-to-start. A 480 ms lookup leaves 170 ms, not another 650.
        pace.next()
        context.ensureActive()
        if (!allowed()) throw MigrationChanged()
        val matches = fetch(term)
        context.ensureActive()
        if (!allowed()) throw MigrationChanged()
        val rows = matches.map { row -> MatchRow(row.pick, row.writeKey) { error("Preview is read-only") } }
        recent[key] = rows
        if (recent.size > 96) recent.remove(recent.keys.first())
        return rows
    }
}
