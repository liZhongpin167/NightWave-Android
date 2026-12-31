package io.github.lizhongpin167.nightwave.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicReference

internal enum class MigrationStatus {
    READY, PRESENT, DUPLICATE, AMBIGUOUS, MISSING, FAILED, CHANGED, ADDED, UNKNOWN
}

internal data class MigrationRow(val source: Pick, val status: MigrationStatus, val target: Pick? = null,
                                 val writeKey: String? = null)
internal class MigrationChanged : Exception()
internal class MigrationUnconfirmed : Exception()

/** A read-only snapshot, scoped to one route, account pair and session. No write closures survive preview. */
internal class MigrationPlan(val rows: List<MigrationRow>) {
    val ready = rows.count { it.status == MigrationStatus.READY }
}

internal class MigrationSession(
    private val current: () -> Boolean,
    private val readSource: suspend () -> List<Pick>,
    private val readTarget: suspend () -> List<Pick>,
    private val find: suspend (Recording, () -> Boolean) -> List<MatchRow>,
    private val lane: Mutex,
    private val intervalMs: Long = 650L,
    private val targetKey: (String) -> String = { it },
    private val retire: (Pick) -> Unit = {},
    private val finish: suspend () -> Unit = {},
    private val beginBatch: () -> Unit = {},
    private val previewFind: (suspend (Recording, () -> Boolean) -> List<MatchRow>)? = null
) {
    private val pending = AtomicReference<MigrationPlan?>()
    private var journal: MigrationJournal? = null
    private var saved: MigrationCheckpoint? = null
    private var unavailable: () -> Int = { 0 }

    fun checkpoint(store: MigrationJournal, data: MigrationCheckpoint, missing: () -> Int = { 0 }) {
        check(saved == null && pending.get() == null)
        journal = store
        saved = data
        unavailable = missing
    }

    // Recovery never calls add(). An in-flight operation can be credited by a fresh
    // inventory. If still uncertain it remains outside the list of authorized writes.
    suspend fun restorePlan(): MigrationPlan {
        checkSession()
        val snapshot = checkNotNull(saved)
        check(snapshot.prepared)
        val unknown = snapshot.rows.indices.filter { snapshot.rows[it].status == MigrationStatus.UNKNOWN }
        if (unknown.isNotEmpty()) {
            val fresh = readTarget().groupBy { targetKey(it.key) }
            checkSession()
            for (i in unknown) {
                val pick = snapshot.rows[i].target ?: continue
                if (fresh[targetKey(pick.key)]?.any { it.song == pick.song } == true)
                    journal!!.status(snapshot, i, MigrationStatus.PRESENT)
            }
        }
        checkSession()
        return MigrationPlan(snapshot.rows.toList()).also { pending.set(it) }
    }

    private suspend fun checkSession() {
        currentCoroutineContext().ensureActive()
        if (!current()) throw MigrationChanged()
    }

    private suspend fun guard(): () -> Boolean {
        val context = currentCoroutineContext()
        return { context.isActive && current() }
    }

    // Authentication failures and rate limits stop the operation. One unavailable song does not.
    private suspend fun tryRow(source: Pick, committing: Boolean = false,
                               block: suspend () -> MigrationRow): MigrationRow {
        checkSession()
        val row = try {
            block()
        } catch (e: CancellationException) { throw e }
        catch (e: MigrationChanged) { throw e }
        catch (e: NeedPermission) { throw e }
        catch (e: CheckpointFailure) { throw e }
        catch (e: Exception) {
            // A failed read during a confirmed import must not consume a saved READY row.
            if (saved != null && (committing || io.github.lizhongpin167.nightwave.unified.searchFailure(e) ==
                io.github.lizhongpin167.nightwave.unified.UnifiedSearchFailure.NETWORK)) throw e
            checkLikeService(e)
            MigrationRow(source, MigrationStatus.FAILED)
        }
        checkSession()
        return row
    }

    suspend fun preview(
        scanned: suspend (Boolean, Int) -> Unit = { _, _ -> },
        progress: suspend (Int, Int) -> Unit = { _, _ -> }
    ): MigrationPlan {
        pending.set(null)
        checkSession()
        val (songs, existing) = coroutineScope {
            val reporting = Mutex()
            suspend fun scan(source: Boolean, read: suspend () -> List<Pick>): List<Pick> {
                checkSession()
                val data = saved
                val cached = if (source) data?.source else data?.target
                val result = cached ?: read()
                reporting.withLock {
                    checkSession()
                    if (data != null && cached == null)
                        journal!!.scanned(data, source, result, if (source) unavailable() else 0)
                    scanned(source, result.size)
                    checkSession()
                }
                return result
            }
            // Whichever read fails (even by cancellation) must stop the other and invalidate the preview.
            awaitAll(async { scan(true, readSource) }, async { scan(false, readTarget) })
        }
        checkSession()
        val data = saved
        progress(data?.rows?.size ?: 0, songs.size)
        checkSession()
        val present = MigrationIndex(existing, targetKey)
        val conflicting = conflictingKeys(songs)
        val seen = hashSetOf<Recording>()
        val queued = hashSetOf<String>()
        val queuedWrites = hashSetOf<String>()
        val queuedVersions = hashSetOf<Recording>()
        val rows = ArrayList<MigrationRow>(songs.size)
        if (data != null) {
            for (row in data.rows) {
                check(row.source == songs[rows.size])
                if (row.source.key.isNotBlank() && row.source.key !in conflicting &&
                    row.source.song.ms > 0 && Signature(row.source.song).valid) seen += row.source.song
                if (row.status == MigrationStatus.READY) {
                    val pick = checkNotNull(row.target)
                    queued += targetKey(pick.key)
                    queuedWrites += checkNotNull(row.writeKey)
                    queuedVersions += pick.song
                }
                rows += row
            }
        }
        // Flush each network match immediately. Group cheap local hits to avoid
        // thousands of synchronous writes; they can be reconstructed without a request.
        fun flush() {
            if (data != null && data.rows.size < rows.size)
                journal!!.matched(data, rows.subList(data.rows.size, rows.size))
        }
        for (index in rows.size until songs.size) {
            val source = songs[index]
            var searched = false
            rows += tryRow(source) {
                val song = source.song
                when {
                    source.key.isBlank() || source.key in conflicting || !Signature(song).valid || song.ms <= 0 ->
                        MigrationRow(source, MigrationStatus.AMBIGUOUS)
                    !seen.add(song) || song in queuedVersions -> MigrationRow(source, MigrationStatus.DUPLICATE)
                    else -> {
                        // IDs are provider-local; only compare recordings across the two libraries.
                        present.lookup(song)?.let { return@tryRow MigrationRow(source, MigrationStatus.PRESENT, it) }
                        flush()
                        searched = true
                        if (previewFind == null) delay(intervalMs)
                        checkSession()
                        val matches = (previewFind ?: find)(song, guard())
                        val candidates = matches.map { it.pick }
                        val selection = selectRecording(song, candidates)
                        val pick = selection.automatic
                        val actual = matches.filter { it.pick == pick }.map { it.writeKey }.distinct().singleOrNull()
                        val status = when {
                            pick == null && selection.choices.isEmpty() &&
                                relatedLikeChoices(song, candidates).isEmpty() -> MigrationStatus.MISSING
                            pick == null || actual.isNullOrBlank() -> MigrationStatus.AMBIGUOUS
                            present.contains(pick) -> MigrationStatus.PRESENT
                            targetKey(pick.key) in queued || actual in queuedWrites ||
                                pick.song in queuedVersions -> MigrationStatus.DUPLICATE
                            else -> {
                                queued += targetKey(pick.key)
                                queuedWrites += actual
                                queuedVersions += pick.song
                                MigrationStatus.READY
                            }
                        }
                        MigrationRow(source, status, pick, actual.takeIf { status == MigrationStatus.READY })
                    }
                }
            }
            if (searched || data != null && rows.size - data.rows.size >= 32 || rows.size == songs.size) flush()
            if (data == null || searched || data.rows.size == rows.size) progress(rows.size, songs.size)
        }
        checkSession()
        if (data != null) journal!!.prepared(data)
        return MigrationPlan(rows.toList()).also { pending.set(it) }
    }

    // Only an explicit UI confirmation submits this exact, single-use plan. Re-read the source
    // and re-match each candidate: additions, replacements and newly ambiguous cuts stay out.
    suspend fun commitConfirmed(
        plan: MigrationPlan,
        writing: suspend (Int) -> Unit = {},
        result: suspend (Int, MigrationRow) -> Unit = { _, _ -> }
    ) {
        check(plan.ready > 0 && pending.compareAndSet(plan, null))
        saved?.let { journal!!.writing(it) }
        beginBatch()
        try {
            commitRows(plan, writing, result)
        } finally {
            // Even if the user cancels, publish previously acknowledged saves once per batch.
            finish()
        }
    }

    private suspend fun commitRows(
        plan: MigrationPlan, writing: suspend (Int) -> Unit, result: suspend (Int, MigrationRow) -> Unit
    ) {
        checkSession()
        val refreshed = readSource()
        val conflicting = conflictingKeys(refreshed)
        val sourceNow = refreshed.toHashSet()
        val searches = MigrationPacer(intervalMs)
        val writes = MigrationPacer(intervalMs)
        checkSession()
        for ((index, row) in plan.rows.withIndex()) {
            if (row.status != MigrationStatus.READY) continue
            val completed = tryRow(row.source, committing = true) {
                val changed = row.copy(status = MigrationStatus.CHANGED)
                if (row.source.key in conflicting || row.source !in sourceNow) return@tryRow changed
                searches.next()
                checkSession()
                val allowed = guard()
                val matches = find(row.source.song, allowed)
                val selected = selectRecording(row.source.song, matches.map { it.pick }).automatic
                if (selected == null || selected != row.target) return@tryRow changed
                val match = matches.filter { it.pick == selected }.distinctBy { it.writeKey }.singleOrNull()
                    ?.takeIf { it.writeKey == row.writeKey } ?: return@tryRow changed
                lane.withLock {
                    writes.next()
                    checkSession()
                    // UI progress only. Directory and membership checks can still fail or
                    // discover an existing favorite, so the durable row stays READY.
                    writing(index)
                    checkSession()
                    val dispatch = LikeDispatch(onFirstSend = {
                        if (!allowed()) throw MigrationChanged()
                        // An independent import must never be undone by an old link.
                        retire(selected)
                        if (!allowed()) throw MigrationChanged()
                        saved?.let { journal!!.status(it, index, MigrationStatus.UNKNOWN) }
                    })
                    val outcome = try { match.add(dispatch) }
                    catch (e: CancellationException) { throw e }
                    catch (e: NeedPermission) { throw e }
                    catch (e: MigrationChanged) { throw e }
                    catch (e: CheckpointFailure) { throw e }
                    catch (e: Exception) {
                        if (!dispatch.started) throw e
                        checkLikeService(e)
                        LikeResult.UNKNOWN
                    }
                    row.copy(status = when (outcome) {
                        LikeResult.ADDED -> MigrationStatus.ADDED
                        LikeResult.PRESENT -> MigrationStatus.PRESENT
                        LikeResult.UNKNOWN -> MigrationStatus.UNKNOWN
                        LikeResult.CHANGED -> throw MigrationChanged()
                        LikeResult.PERMISSION -> throw NeedPermission()
                        else -> MigrationStatus.FAILED
                    })
                }
            }
            saved?.let { journal!!.status(it, index, completed.status) }
            result(index, completed)
            // A lost receipt may hide a provider challenge or limit. Keep this row visible
            // and leave the remainder untouched until the user requests a new preview.
            if (completed.status == MigrationStatus.UNKNOWN) throw MigrationUnconfirmed()
        }
    }

    private fun conflictingKeys(songs: List<Pick>): Set<String> {
        val seen = hashMapOf<String, Recording>()
        val conflicts = hashSetOf<String>()
        for ((id, recording) in songs) {
            if (seen.getOrPut(id) { recording } != recording) conflicts += id
        }
        return conflicts
    }
}
