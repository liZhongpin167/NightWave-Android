package io.github.lizhongpin167.nightwave.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class MigrationDispatch20Test {
    @get:Rule val tmp = TemporaryFolder()
    private val route = MigrationRouteKey(Platform.QQ, "q", Platform.KUGOU, "k")
    private val source = Pick("source", Recording("Test song", "Artist", "Album", 135000))
    private val target = source.copy(key = "target")
    private var writes = 0
    private var retired = 0
    private var inventories = 0
    private var membership: () -> Boolean = { false }
    private var directory: () -> Unit = {}
    private var receipt: () -> Unit = {}

    private fun open(new: Boolean = false): MigrationSession {
        val store = MigrationJournal(tmp.root)
        val data = if (new) store.start(route) else checkNotNull(store.read())
        val batch = MigrationInventory()
        return MigrationSession({ true }, { listOf(source) }, { inventories++; emptyList() }, { _, guard ->
            listOf(MatchRow.checked(target) { dispatch ->
                batch.add("favorites", null, setOf(target.key), guard, read = { null },
                    live = { membership() }, dispatch = dispatch, write = {
                        // KG refreshes the directory once more inside the SDK, after membership.
                        directory()
                        dispatch.begin(guard)
                        assertEquals(MigrationStatus.UNKNOWN, store.inspect()!!.rows.single().status)
                        assertEquals(1, retired)
                        writes++
                        receipt()
                    })
            })
        }, Mutex(), intervalMs = 0, retire = { retired++ }).also { it.checkpoint(store, data) }
    }

    @Test fun failedMembershipIsRetryableWithoutReconciliation() = runBlocking {
        membership = { throw IOException("membership") }
        val first = open(new = true)
        try { first.commitConfirmed(first.preview()); fail() } catch (_: IOException) {}
        assertEquals(0, retired)
        assertEquals(0, writes)
        val next = open()
        val retry = next.restorePlan()
        assertEquals(1, retry.ready)
        assertEquals(1, inventories) // preview only
        membership = { false }
        next.commitConfirmed(retry)
        assertEquals(1, writes)
        assertEquals(0, open().restorePlan().ready)
    }

    @Test fun failedSdkDirectoryDoesNotReadBackOrConsumeTheRow() = runBlocking {
        var reads = 0
        membership = { reads++; false }
        directory = { throw IOException("fresh directory") }
        val first = open(new = true)
        try { first.commitConfirmed(first.preview()); fail() } catch (_: IOException) {}
        assertEquals(1, reads)
        assertEquals(1, open().restorePlan().ready)
        assertEquals(0, retired)
        assertEquals(0, writes)
    }

    @Test fun alreadyPresentSkipsBothIntentAndRetirement() = runBlocking {
        membership = { true }
        val first = open(new = true)
        first.commitConfirmed(first.preview())
        assertEquals(MigrationStatus.PRESENT, open().restorePlan().rows.single().status)
        assertEquals(0, retired)
        assertEquals(0, writes)
    }

    @Test fun lostReceiptNeverPermitsReplayEvenWhenReadbackIsNegative() = runBlocking {
        receipt = { throw IOException("receipt") }
        val first = open(new = true)
        try { first.commitConfirmed(first.preview()); fail() } catch (_: MigrationUnconfirmed) {}
        val restored = open().restorePlan()
        assertEquals(MigrationStatus.UNKNOWN, restored.rows.single().status)
        assertEquals(0, restored.ready)
        assertEquals(2, inventories) // preview and reconciliation
        assertEquals(1, writes)
    }

    @Test fun receiptSurvivesCancellationBeforeTheUiGetsTheResult() = runBlocking {
        val first = open(new = true)
        try {
            first.commitConfirmed(first.preview()) { _, _ -> throw CancellationException("UI gone") }
            fail()
        } catch (_: CancellationException) {}
        val restored = open().restorePlan()
        assertEquals(MigrationStatus.ADDED, restored.rows.single().status)
        assertEquals(0, restored.ready)
        assertEquals(1, inventories)
        assertEquals(1, writes)
    }

    @Test fun cancelledLikeAtTransportBoundaryIsNotAReceiptLoss() = runBlocking {
        val row = MatchRow.checked(target) { dispatch ->
            addOnce({ true }, { false }, {
                dispatch.begin()
                writes++
            }, onFailure = dispatch::failed)
        }
        assertEquals(LikeResult.CHANGED, row.add(LikeDispatch { false }))
        assertEquals(0, writes)
    }

    @Test fun reauthenticationRechecksTheTaskWithoutDuplicatingTheIntent() = runBlocking {
        var checks = 0
        val row = MatchRow.checked(target) { dispatch ->
            dispatch.begin()
            writes++
            dispatch.begin()
            writes++
            LikeResult.ADDED
        }
        val gate = LikeDispatch(onFirstSend = { retired++ }) { ++checks == 1 }
        assertEquals(LikeResult.CHANGED, row.add(gate))
        assertEquals(2, checks)
        assertEquals(1, writes)
        assertEquals(1, retired)
    }
}
