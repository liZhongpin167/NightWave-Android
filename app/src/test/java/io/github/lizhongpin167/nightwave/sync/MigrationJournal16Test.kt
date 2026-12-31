package io.github.lizhongpin167.nightwave.sync

import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

class MigrationJournal16Test {
    @get:Rule val tmp = TemporaryFolder()
    private fun open() = MigrationJournal(tmp.root)
    private val route = MigrationRouteKey(Platform.QQ,"q",Platform.KUGOU,"k")
    private fun song(i: Int) = Recording("曲目 $i", "Singer", "Album", 125000L)
    private fun src(i: Int) = Pick("S$i",song(i))
    private fun dst(i: Int) = Pick("T$i",song(i))
    private fun setup(total: Int = 3, target: List<Pick> = emptyList(),
                      lookup: suspend (Recording) -> List<MatchRow>) =
        MigrationSession({ true }, { (1..total).map(::src) }, { target }, { seed, _ -> lookup(seed) },
            Mutex(), intervalMs = 0)

    @Test fun interruptionAfterAThousandSongsDoesNotReadEitherListOrRepeatSearch() = runBlocking {
        val store = open()
        val data = store.start(route)
        val count = 1040
        val engine = setup(count, (1..1024).map(::dst)) { r ->
            if (r == song(1031)) throw IOException("offline")
            listOf(MatchRow(Pick("hit-"+r.title,r)) { error("preview") })
        }
        engine.checkpoint(store, data) { 4 }
        try { engine.preview(); fail() } catch (_: IOException) {}
        val next = open()
        val recovered = next.read()!!
        assertEquals(1030, recovered.rows.size)
        assertEquals(4, recovered.unavailable)
        var calls = 0
        val resumed = MigrationSession({true}, {error("repeated source")}, {error("repeated destination")},
            { r, _ -> calls++; listOf(MatchRow(Pick("hit-"+r.title,r)) { error("preview") }) },
            Mutex(), intervalMs = 0)
        resumed.checkpoint(next, recovered)
        val plan = resumed.preview()
        assertEquals(10, calls)
        assertEquals(16, plan.ready)
        assertEquals(plan.rows, open().read()!!.rows)
        assertTrue(open().read()!!.prepared)
    }

    @Test fun oneCompleteSideSurvivesLossOfTheOtherSide() = runBlocking {
        val store = open()
        store.scanned(store.start(route), true, listOf(src(1)), 7)
        val next = open()
        val data = next.read()!!
        val engine = MigrationSession({true}, {error("source must not be rescanned")}, {listOf(dst(1))},
            { _, _ -> error("indexed") }, Mutex(), intervalMs = 0)
        engine.checkpoint(next, data)
        assertEquals(MigrationStatus.PRESENT, engine.preview().rows.single().status)
        assertEquals(7, open().read()!!.unavailable)
    }

    @Test fun receiptLossReconcilesWithoutReplayAndOtherRowsNeedConfirmation() = runBlocking {
        val store = open()
        val data = store.start(route)
        val sent = mutableListOf<String>()
        val engine = setup { r ->
            listOf(MatchRow(Pick("id:"+r.title,r)) {
                sent.add(r.title)
                if (r == song(2)) throw CancellationException("killed")
                LikeResult.ADDED
            })
        }
        engine.checkpoint(store, data)
        val approved = engine.preview()
        try { engine.commitConfirmed(approved); fail() } catch (_: CancellationException) {}
        val next = open()
        val recovered = next.read()!!
        assertEquals(listOf(MigrationStatus.ADDED,MigrationStatus.UNKNOWN,MigrationStatus.READY),
            recovered.rows.map { it.status })
        val resumed = setup(target=listOf(Pick("id:"+song(2).title, song(2)))) { r ->
            listOf(MatchRow(Pick("id:"+r.title,r)) { sent.add(r.title); LikeResult.ADDED })
        }
        resumed.checkpoint(next, recovered)
        val after = resumed.restorePlan()
        assertEquals(2, sent.size)
        assertEquals(1, after.ready)
        assertEquals(MigrationStatus.PRESENT, after.rows[1].status)
        resumed.commitConfirmed(after)
        assertEquals(listOf(song(1).title,song(2).title,song(3).title), sent)
        assertTrue(open().read()!!.completed)
    }

    @Test fun unverifiedWriteIsNeverReissuedEvenWhenAbsent() = runBlocking {
        val store = open()
        val data = store.start(route)
        val engine = setup(1) { listOf(MatchRow(dst(1)) { LikeResult.UNKNOWN }) }
        engine.checkpoint(store, data)
        try { engine.commitConfirmed(engine.preview()); fail() } catch (_: MigrationUnconfirmed) {}
        val next = open()
        val resumed = setup(1) { error("must not search") }
        resumed.checkpoint(next, next.read()!!)
        val plan = resumed.restorePlan()
        assertEquals(0,plan.ready)
        assertEquals(MigrationStatus.UNKNOWN, plan.rows.single().status)
    }

    @Test fun truncatedReceiptLeavesDurableIntent() {
        val store = open()
        val data = store.start(route)
        store.scanned(data,true,listOf(src(1)),0)
        store.scanned(data,false,emptyList(),0)
        store.matched(data,listOf(MigrationRow(src(1),MigrationStatus.READY,dst(1),"T1")))
        store.prepared(data)
        store.writing(data)
        store.status(data,0,MigrationStatus.UNKNOWN)
        store.status(data,0,MigrationStatus.ADDED)
        RandomAccessFile(File(tmp.root,"likes-v1.bin"),"rw").use { it.setLength(it.length()-2) }
        assertEquals(0,open().read()!!.uncertain)
        assertEquals(0,open().read()!!.remaining)
    }

    @Test fun wrongAccountOrCorruptFrameFailsClosed() {
        val store=open()
        val data=store.start(route.copy(listId="qq-41",created=true))
        store.pause(data,true)
        val recovered=open().read()!!
        assertTrue(recovered.paused)
        assertEquals("qq-41",recovered.route.listId)
        assertFalse(recovered.route.current(mapOf(Platform.QQ to MigrationAccount(Platform.QQ,"other",""),
            Platform.KUGOU to MigrationAccount(Platform.KUGOU,"k",""))))
        RandomAccessFile(File(tmp.root,"likes-v1.bin"),"rw").use {
            it.seek(11); val first=it.read(); it.seek(11); it.write(first xor 1)
        }
        try { open().read(); fail() } catch (_: CheckpointFailure) {}
    }

    @Test fun staleResetCannotDiscardReplacement() {
        val store = open()
        val old = store.start(route)
        val current = store.start(route.copy(fromOwner = "next"))
        store.clearIf(old)
        assertEquals("next", open().read()!!.route.fromOwner)
        store.clearIf(current)
        assertNull(open().read())
    }
}
