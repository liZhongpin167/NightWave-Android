package io.github.lizhongpin167.nightwave.sync

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

class LikeSafety20Test {
    private val song = Recording("Station", "A & B", "North", 185_000L)
    private val task = SyncTask(1, Platform.KUGOU, "k", song, Platform.QQ, "q", 1, sourceId = "hash")
    private val pick = Pick("mid", song)
    private val target = LikePoint(Platform.QQ, "q", song, pick.key)
    private fun row(id: String, item: Pick = pick) = MatchRow(item, id) { error("unexpected write") }

    @Test fun conflictCannotBeConfirmedByRankOrManualRetry() {
        val rows = listOf(row("101:0"), row("202:0"), row("101:0"))
        for (candidates in listOf(rows, rows.reversed(), rows.drop(1), listOf(row(" ")))) {
            val result = task.resolveRows(candidates)
            assertEquals(LikeResult.CHOOSE, result.result)
            assertNull(result.picked)
            assertTrue(result.options.isEmpty())
            assertNull(result.pendingRetry(pick))
            assertNull(task.copy(picked = pick).resolveRows(candidates).picked)
        }
        val weaker = pick.copy(key = "other", song = song.copy(artists = "A"))
        val result = task.resolveRows(rows + row("303:0", weaker))
        assertNull(result.picked)
        assertEquals(listOf(weaker), result.options)
    }

    @Test fun sameWriteKeyCoalescesButTypeChangeNeedsNewConfirmation() {
        val exact = listOf(row("101:0"), row("101:0"))
        val resolved = task.resolveRows(exact)
        assertEquals(LikeResult.RUNNING, resolved.result)
        assertEquals("101:0", resolved.writeKey)
        assertEquals(pick, exact.uniqueRow(resolved.picked)?.pick)
        val retry = checkNotNull(resolved.copy(result = LikeResult.UNKNOWN).pendingRetry(null))
        val changed = retry.resolveRows(listOf(row("101:1")))
        assertEquals(LikeResult.CHOOSE, changed.result)
        assertNull(changed.picked)
        val confirmed = checkNotNull(changed.pendingRetry(pick))
        assertNull(confirmed.resolveRows(exact).picked)
        assertEquals("101:1", confirmed.resolveRows(listOf(row("101:1"))).writeKey)
    }

    @Test fun absenceIsNotADeletionOrAnUndoReceipt() = runBlocking {
        val state = MutableStateFlow(mapOf("song" to LikeResult.PRESENT))
        val prior = checkNotNull(state.claimKgRemoval("song"))
        val result = removeChecked<String>({ true }, { null }, { error("already gone") },
            { error("no write to verify") }, missing = LikeResult.ABSENT)
        assertTrue(state.finishKgRemoval("song", prior, result))
        assertEquals(LikeResult.ABSENT, state.value["song"])
        assertFalse(kgIsLiked(state.value["song"]))
        assertNull(state.claimKgRemoval("song"))
        val ledger = LikeLedger({ null }, { error("unexpected undo authority") })
        ledger.record(task.origin, target, result)
        assertTrue(ledger.take(task.origin).isEmpty())
    }

    @Test fun transientFailuresAllowRecheckButLateReadCannotOverwriteANewTap() {
        val state = MutableStateFlow(mapOf("song" to LikeResult.PRESENT))
        for (result in listOf(LikeResult.MISSING, LikeResult.FAILED, LikeResult.UNKNOWN)) {
            val prior = checkNotNull(state.claimKgRemoval("song"))
            state.applyKgLookup("song", prior, false)
            assertEquals(LikeResult.RUNNING, state.value["song"])
            assertTrue(state.finishKgRemoval("song", prior, result))
            assertEquals(prior, state.value["song"])
            state.applyKgLookup("song", prior, false)
            assertEquals(LikeResult.ABSENT, state.value["song"])
            state.applyKgLookup("song", LikeResult.ABSENT, true)
            assertEquals(LikeResult.PRESENT, state.value["song"])
        }
        state.value = emptyMap()
        state.applyKgLookup("song", LikeResult.PRESENT, true)
        assertTrue(state.value.isEmpty())
    }

    @Test fun capturedAccountsAndEpochBelongToTheOriginalClick() {
        val tap = LikeCapture(task.source, 1, setOf(task.target),
            mapOf(task.source to "k", task.target to "q"))
        assertTrue(tap.matches(task.source, "k", 1))
        assertFalse(tap.matches(task.source, "new", 1))
        assertFalse(tap.matches(task.source, "k", 2))
        assertFalse(tap.matches(task.target, "q", 1))
        assertFalse(LikeCapture(task.source, 1, emptySet(), emptyMap()).matches(task.source, "k", 1))
        val local = task.copy(source = Platform.LOCAL, sourceAccount = "local", sourceId = "file1")
        assertFalse(local.event.sameItem(local.copy(sourceId = "file2").event))
        assertTrue(local.event.sameItem(local.copy(song = song.copy(album = "Changed")).event))
        assertNull(local.event.pick)
        assertNull(local.origin.key)
    }

    private enum class Pause { MEMBERSHIP, DISPATCH, RECEIPT, RETRY }

    private suspend fun race(pause: Pause, pending: LikePoint) = coroutineScope {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val stopped = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val consumed = CompletableDeferred<List<LikePoint>>()
        val queue = LikeLedgerQueue(scope) {
            val error = AssertionError("queue failed at $pause")
            stopped.completeExceptionally(error)
            consumed.completeExceptionally(error)
        }
        var disk: String? = null
        val ledger = LikeLedger({ disk }, { disk = it })
        var result: LikeResult? = null
        var writes = 0
        suspend fun at(stage: Pause) {
            if (stage != pause) return
            stopped.complete(Unit)
            resume.await()
        }
        try {
            queue.observe(task.origin) { current ->
                val guard = LikeWriteGuard({ true }, current, queue::pending)
                val match = MatchRow.checked(pick, "101:0") { dispatch ->
                    addOnce(guard::allowed, {
                        at(Pause.MEMBERSHIP)
                        writes > 0
                    }, {
                        at(Pause.DISPATCH)
                        dispatch.begin(guard::allowed)
                        writes++
                        if (pause == Pause.RETRY) {
                            at(Pause.RETRY)
                            dispatch.begin(guard::allowed)
                            writes++
                        }
                        at(Pause.RECEIPT)
                    }, requireReceipt = true, onFailure = dispatch::failed)
                }
                val rows = listOf(match)
                val resolved = task.resolveRows(rows)
                guard.target = target
                val receipt = checkNotNull(rows.uniqueRow(resolved.picked)).add(guard.dispatch(queue))
                ledger.record(task.origin, target, receipt)
                result = receipt
            }
            withTimeout(3000) { stopped.await() }
            queue.observe(pending) { consumed.complete(ledger.take(pending)) }
            resume.complete(Unit)
            val group = withTimeout(3000) { consumed.await() }
            if (pause == Pause.RECEIPT) {
                assertEquals(1, writes)
                assertEquals(LikeResult.ADDED, result)
                assertEquals(listOf(task.origin, target), group)
                assertTrue(ledger.take(pending).isEmpty())
            } else {
                assertEquals(if (pause == Pause.RETRY) 1 else 0, writes)
                assertEquals(LikeResult.CHANGED, result)
                assertTrue(group.isEmpty())
            }
        } finally { scope.cancel() }
    }

    @Test fun sourceUntapDuringMembershipReadBlocksTheWrite() = runBlocking {
        race(Pause.MEMBERSHIP, task.origin)
    }

    @Test fun supersedingEventAtFinalDispatchBlocksSourceAndDestination() = runBlocking {
        race(Pause.DISPATCH, task.origin)
        race(Pause.DISPATCH, target)
    }

    @Test fun queuedUndoAfterDispatchConsumesOnlyTheConfirmedReceipt() = runBlocking {
        race(Pause.RECEIPT, task.origin)
    }

    @Test fun supersededRetryCannotReconnectAfterUnauthorizedResponse() = runBlocking {
        race(Pause.RETRY, task.origin)
    }
}
