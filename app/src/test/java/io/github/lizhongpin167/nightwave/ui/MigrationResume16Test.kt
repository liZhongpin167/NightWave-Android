package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.sync.*
import io.github.lizhongpin167.nightwave.unified.QQPlaylist
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import kotlin.coroutines.ContinuationInterceptor

class MigrationResume16Test {
    @get:Rule val tmp = TemporaryFolder()
    private class Backend : MigrationBackend {
        val from = MigrationAccount(Platform.QQ,"q","")
        var to = MigrationAccount(Platform.KUGOU,"k","")
        var reads=0; var writes=0; var faults=0
        val queries=mutableListOf<String>()
        val hold=CompletableDeferred<Unit>()
        val searching=CompletableDeferred<Unit>()
        override fun accounts() = mapOf(from.platform to from, to.platform to to)
        override fun stillCurrent(account: MigrationAccount) = accounts()[account.platform]==account
        override suspend fun playlists(source: MigrationAccount, partial: () -> Unit) = emptyList<QQPlaylist>()
        override fun session(source: MigrationAccount, playlist: QQPlaylist?, target: MigrationAccount,
                             unavailable: (Int) -> Unit): MigrationSession =
            MigrationSession({ stillCurrent(source) && stillCurrent(target) },
                { reads++; (1..3).map { Pick("s$it",Recording("Test $it","Singer","Album",123000)) } },
                { emptyList() }, { song, _ ->
                    queries += song.title
                    if(song.title=="Test 2") {
                        searching.complete(Unit)
                        hold.await()
                        if(faults > 0) { faults--; throw IOException("offline") }
                    }
                    listOf(MatchRow(Pick("t"+song.title,song)) { writes++; LikeResult.ADDED })
                }, Mutex(), intervalMs=0)
    }
    private fun CoroutineScope.state(api: Backend, delay: suspend (Long)->Unit = {}) : MigrationState {
        val d = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        return MigrationState(this,api,ui=d,io=d,journal=MigrationJournal(tmp.root),retryDelay=delay)
    }
    private suspend fun MigrationState.idle() { while (busy) yield() }
    @Test fun pauseOnSeparateIoReleasesBusyAndRestoresWithoutAutoScan() = runBlocking {
        withTimeout(7000) {
            val api = Backend()
            val main = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
            val disk = MigrationJournal(tmp.root)
            val a = MigrationState(this, api, ui = main, io = Dispatchers.IO, journal = disk)
            a.attach(); a.idle(); a.preview(); api.searching.await()
            a.cancel()
            // Wait for the cancelled worker itself, not an in-memory flag set before journal IO.
            coroutineContext.job.children.toList().joinAll()
            val checkpoint = disk.inspect()!!
            assertTrue(checkpoint.paused)
            assertEquals(1, checkpoint.rows.size)
            val file = tmp.root.resolve("likes-v1.bin")
            file.appendBytes(byteArrayOf(0))
            val length = file.length()
            try { disk.inspect(); fail("Unexpected repair during a read-only check") } catch (_: CheckpointFailure) {}
            assertEquals(length, file.length())
            assertFalse("Cancelled but still marked as matching", a.busy)
            assertTrue(a.paused)
            assertEquals(io.github.lizhongpin167.nightwave.R.string.migration16_paused, a.notice)
            val after = state(api)
            after.restoreOnce(); after.idle()
            assertTrue(after.paused)
            assertEquals(1, after.processed)
            assertEquals(1, api.reads)
            assertEquals(2, api.queries.size)
            assertEquals(0, api.writes)
        }
    }
    @Test fun expiredSessionHidesResultsAndOnlyOriginalPairCanResume() = runBlocking {
        withTimeout(7000) {
            val api=Backend()
            val original=api.to
            val state=state(api)
            state.attach(); state.idle(); state.preview(); api.searching.await()
            state.signedOut(Platform.KUGOU,retainMigration=true)
            state.idle()
            assertTrue(state.paused)
            assertTrue(state.rows.isEmpty())
            api.to=api.to.copy(owner="another")
            state.resumeSaved(); state.idle()
            assertTrue(state.paused); assertEquals(0,state.ready)
            api.to=original
            api.hold.complete(Unit)
            state.resumeSaved(); state.idle()
            assertEquals(3,state.ready)
            assertEquals(1,api.reads)
            assertEquals(0,api.writes)
        }
    }
    @Test fun processDeathAndRestoredPlanNeverWriteByThemselves() = runBlocking {
        withTimeout(7000) {
            val api=Backend()
            val process=CoroutineScope(coroutineContext + SupervisorJob())
            val a=process.state(api)
            a.attach(); a.idle(); a.preview(); api.searching.await()
            process.coroutineContext.job.cancelAndJoin()
            api.hold.complete(Unit)
            val b=state(api)
            b.restoreOnce(); b.idle()
            assertEquals(3,b.ready); assertEquals(1,api.reads)
            assertEquals(1,api.queries.count{it=="Test 1"})
            val c=state(api)
            c.restoreOnce(); c.idle()
            assertEquals(0,api.writes)
            assertEquals(3,c.ready)
            c.submit(); c.submit(); c.idle()
            assertEquals(3,api.writes)
            val d=state(api)
            d.restoreOnce(); d.idle(); d.submit(); d.idle()
            assertEquals(3,api.writes)
            assertTrue(d.rows.all { it.status==MigrationStatus.ADDED })
        }
    }
    @Test fun outageAutomaticallyRetriesOnlyInterruptedSong() = runBlocking {
        withTimeout(7000) {
            val api=Backend(); api.hold.complete(Unit); api.faults=2
            val delays=mutableListOf<Long>()
            val a=state(api) { delays.add(it) }
            a.attach(); a.idle(); a.preview(); a.idle()
            assertEquals(listOf(2000L,4000L),delays)
            assertEquals(listOf("Test 1","Test 2","Test 2","Test 2","Test 3"),api.queries)
            assertEquals(3,a.ready)
            assertEquals(0,api.writes)
        }
    }
    @Test fun manualPauseSurvivesRestartAndIdentityMismatchHidesTitles() = runBlocking {
        withTimeout(7000) {
            val api=Backend()
            val a=state(api)
            a.attach(); a.idle(); a.preview(); api.searching.await(); a.cancel(); a.idle()
            val b=state(api)
            b.restoreOnce(); b.idle()
            assertTrue(b.paused); assertEquals(1,b.processed)
            api.hold.complete(Unit); b.resumeSaved(); b.idle()
            assertEquals(3,b.ready)
            api.to=api.to.copy(owner="unexpected")
            val c=state(api)
            c.restoreOnce(); c.idle()
            assertTrue(c.paused); assertTrue(c.rows.isEmpty())
            c.submit(); c.idle()
            assertEquals(0,api.writes)
        }
    }
}
