package io.github.lizhongpin167.nightwave.sync

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class LikeLedger13Test {
    private val song = Recording("Night \"A\" | 航", "A、B", "Summer", 170021L)
    private val qq = LikePoint(Platform.QQ, "q:1", song, "mid")
    private val spotify = LikePoint(Platform.SPOTIFY, "s", song.copy(ms = 170019), "spotify:track:one")
    private val kg = LikePoint(Platform.KUGOU, "k", song.copy(album = "Summer 1"), "1234")
    private val all = listOf(qq, spotify, kg)
    private val owners = all.associate { it.platform to it.account }
    private var stored: String? = null

    private fun open() = LikeLedger({ stored }, { stored = it })
    private fun record() = open().apply {
        record(qq, spotify, LikeResult.ADDED)
        record(qq, kg, LikeResult.ADDED)
    }

    @Test fun undoFromAnyEndpointUsesItsOwnExactRecordingAfterRestart() {
        for (origin in all) {
            record()
            val rows = open().take(origin)
            val undo = undoTargets(rows, origin, owners.keys, owners)
            assertEquals((all - origin).map { it.pick }.toSet(), undo.map { it.pick }.toSet())
            assertTrue(open().take(qq).isEmpty())
            assertTrue(open().take(spotify).isEmpty())
            assertTrue(open().take(kg).isEmpty())
        }
    }

    @Test fun noReceiptNoDelete() {
        val ledger = open()
        LikeResult.entries.filterNot { it == LikeResult.ADDED }.forEach { ledger.record(qq, kg, it) }
        ledger.record(qq, spotify.copy(key = ""), LikeResult.ADDED)
        assertNull(stored)
        assertTrue(ledger.take(qq).isEmpty())
        ledger.record(qq, spotify, LikeResult.ADDED)
        ledger.record(qq, kg, LikeResult.PRESENT)
        assertTrue(ledger.take(kg).isEmpty())
        assertEquals(listOf(qq, spotify), open().take(qq))
    }

    @Test fun unkeyedOriginCannotGrantAnyDeleteAuthority() {
        open().apply {
            record(qq.copy(key = null), kg, LikeResult.ADDED)
            record(qq.copy(key = null), spotify, LikeResult.ADDED)
        }
        assertNull(stored)
        assertTrue(open().take(kg).isEmpty())
        val ledger = record()
        assertTrue(ledger.take(qq.copy(key = null)).isEmpty())
        assertEquals(all, ledger.take(qq))
    }

    @Test fun uncertainOrLocalOriginCannotBecomeRemoteDeleteTarget() {
        val local = LikePoint(Platform.LOCAL, "local", song, "some-id")
        for (source in listOf(qq.copy(reversible = false), local)) {
            open().apply {
                record(source, kg, LikeResult.ADDED)
                record(source, spotify, LikeResult.ADDED)
            }
            val signed = owners + (source.platform to source.account)
            assertEquals(listOf(spotify), undoTargets(open().take(kg), kg, signed.keys, signed))
        }
    }

    @Test fun wrongAccountOrVersionDoesNotMatch() {
        val ledger = record()
        for (other in listOf(qq.copy(account = "q:2"), qq.copy(key = "other"),
            qq.copy(song = song.copy(title = song.title + " (Live)")),
            qq.copy(song = song.copy(album = "remastered")),
            qq.copy(song = song.copy(ms = song.ms + 1)), qq.copy(song = song.copy(artists = "A")))) {
            assertTrue(ledger.take(other).isEmpty())
        }
        assertEquals(all, ledger.take(qq))
    }

    @Test fun targetOptOutAndSwitchedOrSignedOutAccountsAreSkipped() {
        val rows = record().take(qq)
        assertTrue(undoTargets(rows, qq, owners.keys, owners + (Platform.QQ to "another")).isEmpty())
        assertEquals(listOf(kg), undoTargets(rows, qq, owners.keys, owners + (Platform.SPOTIFY to "other")))
        assertEquals(listOf(spotify), undoTargets(rows, qq, owners.keys, owners - Platform.KUGOU))
        assertEquals(listOf(spotify), undoTargets(rows, qq, setOf(Platform.SPOTIFY), owners))
    }

    @Test fun logoutAndDisableRetireReceiptsDurably() {
        record().forget(Platform.SPOTIFY)
        assertEquals(listOf(qq, kg), open().take(qq))
        record().forget()
        assertTrue(open().take(kg).isEmpty())
    }

    @Test fun separateVersionsDoNotAcquireEachOthersReceipts() {
        val ledger = record()
        val second = qq.copy(key = "mid2")
        val secondCopy = spotify.copy(key = "spotify:track:two")
        ledger.record(second, secondCopy, LikeResult.ADDED)
        assertEquals(listOf(second, secondCopy), ledger.take(second))
        assertEquals(all, open().take(qq))
    }

    @Test fun missingSourceIdCannotChooseBetweenAmbiguousGroups() {
        val ledger = record()
        ledger.record(qq.copy(key = "mid2"), spotify.copy(key = "spotify:track:two"), LikeResult.ADDED)
        assertTrue(ledger.take(qq.copy(key = null)).isEmpty())
    }

    @Test fun aReacquiredPickCannotBeDeletedByItsOldGroup() {
        val ledger = record()
        val second = qq.copy(key = "other")
        ledger.record(second, kg, LikeResult.ADDED)
        assertEquals(listOf(qq, spotify), ledger.take(qq))
        assertEquals(listOf(second, kg), open().take(kg))
    }

    @Test fun corruptOrUnwritableLedgerDoesNotIssueDeleteAuthority() {
        stored = "[[1]"
        assertTrue(open().take(qq).isEmpty())
        record()
        val readOnly = LikeLedger({ stored }, { error("storage unavailable") })
        assertTrue(runCatching { readOnly.take(qq) }.isFailure)
    }

    @Test fun noRetryCanReplayAnOldDeletion() {
        val task = SyncTask(23, qq.platform, qq.account, qq.song, kg.platform, kg.account, 17,
            LikeResult.UNKNOWN, removing = true, sourceId = qq.key, picked = kg.pick)
        assertTrue(task.touches(kg))
        assertFalse(task.touches(kg.copy(account = "another")))
        LikeResult.entries.forEach { assertNull(task.copy(result = it).pendingRetry(null)) }
        assertNull(task.pendingRetry(spotify.pick))
    }

    @Test fun migrationRetiresExactIdEvenWhenTheMetadataOrHashCaseChanges() {
        val first = kg.copy(key = "abcd")
        val newer = first.copy(key = "ABCD", song = song.copy(album = "another"))
        val ledger = open()
        ledger.record(qq, first, LikeResult.ADDED)
        ledger.record(qq, spotify, LikeResult.ADDED)
        assertTrue(ledger.take(newer).isEmpty())
        ledger.retire(newer)
        assertEquals(listOf(qq, spotify), open().take(qq))
    }

    @Test fun uncertainSourceStillHasToIdentifyTheRightTrack() {
        val origin = qq.copy(reversible = false)
        open().record(origin, spotify, LikeResult.ADDED)
        assertTrue(open().take(qq.copy(key = "wrong-id")).isEmpty())
        val group = open().take(qq)
        assertEquals(listOf(spotify), undoTargets(group, qq, owners.keys, owners))
        assertTrue(undoTargets(group, spotify, owners.keys, owners).isEmpty())
    }

    @Test fun manualSelectionCannotSwitchIdsOnRetry() {
        val choice = requireNotNull(kg.pick)
        val task = SyncTask(3, qq.platform, qq.account, qq.song, kg.platform, kg.account, 1,
            LikeResult.CHOOSE, listOf(choice))
        assertNull(task.pendingRetry(null))
        assertNull(task.pendingRetry(choice.copy(key = "substitute")))
        val selected = requireNotNull(task.pendingRetry(choice))
        assertEquals(choice, selected.copy(result = LikeResult.FAILED).pendingRetry(null)?.picked)
    }

    @Test fun undoQueuedDuringWriteWaitsForTheReceipt() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val failed = CompletableDeferred<Unit>()
        val queue = LikeLedgerQueue(scope) { failed.complete(Unit) }
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val completed = CompletableDeferred<List<LikePoint>>()
        try {
            queue.observe(qq) {
                started.complete(Unit)
                release.await()
                open().record(qq, kg, LikeResult.ADDED)
            }
            withTimeout(3000) { started.await() }
            queue.observe(qq) { completed.complete(open().take(qq)) }
            release.complete(Unit)
            assertEquals(listOf(qq, kg), withTimeout(3000) { completed.await() })
            assertFalse(failed.isCompleted)
        } finally { scope.cancel() }
    }

    @Test fun queuedOppositeTapSupersedesUnstartedAdd() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val done = CompletableDeferred<Boolean>()
        val queue = LikeLedgerQueue(scope) { done.completeExceptionally(AssertionError("queue failed")) }
        val release = CompletableDeferred<Unit>()
        var stale = false
        try {
            queue.submit { release.await() }
            queue.observe(qq) { current -> stale = !current() }
            queue.observe(qq) { current -> done.complete(stale && current()) }
            release.complete(Unit)
            assertTrue(withTimeout(3000) { done.await() })
        } finally { scope.cancel() }
    }

    @Test fun freshSaveVoidsAnUndoWaitingForTheWriteLane() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val start = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val result = CompletableDeferred<Boolean>()
        val queue = LikeLedgerQueue(scope) { result.completeExceptionally(AssertionError("queue failed")) }
        try {
            val original = kg.copy(key = "1234abcd", reversible = false)
            queue.observe(original) { current ->
                start.complete(Unit)
                release.await()
                result.complete(current())
            }
            withTimeout(3000) { start.await() }
            queue.observe(kg.copy(key = "1234ABCD", song = song.copy(album = "other"))) {}
            assertTrue(queue.pending(original))
            release.complete(Unit)
            assertFalse(withTimeout(3000) { result.await() })
        } finally { scope.cancel() }
    }
}
