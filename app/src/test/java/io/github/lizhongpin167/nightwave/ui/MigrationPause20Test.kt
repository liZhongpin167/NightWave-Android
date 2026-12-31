package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.sync.*
import io.github.lizhongpin167.nightwave.unified.QQPlaylist
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext

class MigrationPause20Test {
    @get:Rule val tmp = TemporaryFolder()
    private val disk by lazy { MigrationJournal(tmp.root) }
    private val route = MigrationRouteKey(Platform.QQ, "q", Platform.KUGOU, "k")
    private val songs = (1..2).map { Pick("s$it", Recording("Track $it", "Singer", "Album", 120000)) }
    private val targets = songs.mapIndexed { i, song -> song.copy(key = "t$i") }

    private inner class Backend : MigrationBackend {
        var owner = "k"
        var starts = 0
        var sessions = 0
        var playlistReads = 0
        var targetReads = 0
        val writes = mutableListOf<String>()
        var preflight: suspend () -> Unit = {}
        var receipt: suspend () -> Unit = {}
        override fun accounts() = mapOf(Platform.QQ to MigrationAccount(Platform.QQ, "q", ""),
            Platform.KUGOU to MigrationAccount(Platform.KUGOU, owner, ""))
        override fun stillCurrent(account: MigrationAccount) = accounts()[account.platform] == account
        override suspend fun playlists(source: MigrationAccount, partial: () -> Unit): List<QQPlaylist> {
            playlistReads++
            return emptyList()
        }
        override fun session(source: MigrationAccount, playlist: QQPlaylist?, target: MigrationAccount,
                             unavailable: (Int) -> Unit): MigrationSession {
            sessions++
            return MigrationSession({ stillCurrent(source) && stillCurrent(target) },
                { songs }, { targetReads++; listOf(targets.first()) }, { song, _ ->
                    val pick = targets.single { it.song == song }
                    listOf(MatchRow.checked(pick) { dispatch ->
                        preflight()
                        dispatch.begin()
                        writes += pick.key
                        receipt()
                        LikeResult.ADDED
                    })
                }, Mutex(), intervalMs = 0)
        }
    }

    private fun CoroutineScope.controller(api: Backend): MigrationState {
        val main = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
        // A distinct dispatcher queues start() on the same event loop, behind the test's cancel().
        val queued = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) = main.dispatch(context, block)
        }
        return MigrationState(this, api, { api.starts++ }, main, queued, disk)
    }
    private suspend fun MigrationState.idle() { while (busy) yield() }

    @Test fun pauseBeforeFirstDiskTurnSurvivesRestartWithoutScanning() = runBlocking {
        withTimeout(5000) {
            val api = Backend()
            val state = controller(api)
            state.attach(); state.idle()
            state.preview()
            assertNull(disk.inspect())
            state.cancel(); state.idle()
            assertTrue(state.paused)
            assertTrue(disk.inspect()!!.paused)
            val next = controller(api)
            next.restoreOnce(); next.idle()
            assertTrue(next.paused)
            assertEquals(0, api.sessions)
        }
    }

    @Test fun logoutDuringCreationDoesNotLeaveAResumableCheckpoint() = runBlocking {
        withTimeout(5000) {
            val api = Backend()
            val state = controller(api)
            state.attach(); state.idle()
            state.preview()
            state.signedOut(Platform.QQ); state.idle()
            assertNull(disk.inspect())
            assertFalse(state.paused)
            assertTrue(state.accounts.isEmpty())
            assertEquals(0, api.sessions)
        }
    }

    private fun preparePaused(key: MigrationRouteKey = route, writing: Boolean = true) {
        val data = disk.start(key)
        disk.scanned(data, true, songs, 0)
        disk.scanned(data, false, emptyList(), 0)
        disk.matched(data, songs.mapIndexed { i, source ->
            MigrationRow(source, MigrationStatus.READY, targets[i], targets[i].key)
        })
        disk.prepared(data)
        if (writing) {
            disk.writing(data)
            disk.status(data, 0, MigrationStatus.UNKNOWN)
        }
        disk.pause(data, true)
    }

    @Test fun onlyManualResumeMayReconcileAndOnlySubmitMayWriteRemainingRows() = runBlocking {
        withTimeout(5000) {
            preparePaused()
            val api = Backend()
            val state = controller(api)
            state.restoreOnce(); state.idle()
            state.attach(); state.submit(); state.idle()
            assertTrue(state.paused && state.uncertain && disk.inspect()!!.paused)
            assertEquals(disk.inspect()!!.rows, state.rows.toList())
            assertEquals(0, state.processed)
            assertEquals(2, state.total)
            assertEquals(0, state.ready)
            assertEquals(0, api.starts)
            assertEquals(0, api.sessions)
            assertEquals(0, api.targetReads)
            state.resumeSaved(); state.idle()
            assertEquals(1, api.targetReads)
            assertFalse(state.paused || state.uncertain || disk.inspect()!!.paused)
            assertEquals(MigrationStatus.PRESENT, state.rows.first().status)
            assertEquals(1, state.ready)
            assertTrue(api.writes.isEmpty())
            state.submit(); state.submit(); state.idle()
            assertEquals(listOf(targets.last().key), api.writes)
        }
    }

    @Test fun pausedPreparedPlaylistStaysLocalAndHidesRowsOnAccountChange() = runBlocking {
        withTimeout(5000) {
            preparePaused(route.copy(listId = "list"), writing = false)
            val api = Backend()
            val state = controller(api)
            state.restoreOnce(); state.idle()
            assertTrue(state.paused)
            assertEquals(2, state.rows.size)
            api.owner = "other"
            state.resumeSaved(); state.idle()
            assertTrue(state.paused && disk.inspect()!!.paused)
            assertTrue(state.rows.isEmpty())
            assertEquals(0, api.playlistReads)
            assertEquals(0, api.sessions)
            assertEquals(0, api.starts)
        }
    }

    private fun interruptWrite(sent: Boolean) = runBlocking {
        withTimeout(5000) {
            preparePaused(writing = false)
            val api = Backend()
            val entered = CompletableDeferred<Unit>()
            val hold: suspend () -> Unit = { entered.complete(Unit); awaitCancellation() }
            if (sent) api.receipt = hold else api.preflight = hold
            val state = controller(api)
            state.restoreOnce(); state.idle()
            state.resumeSaved(); state.idle()
            state.submit(); entered.await()
            state.cancel(); state.idle()
            assertTrue(state.paused && disk.inspect()!!.paused)
            assertEquals(disk.inspect()!!.rows, state.rows.toList())
            assertEquals(if (sent) MigrationStatus.UNKNOWN else MigrationStatus.READY, state.rows.first().status)
            assertEquals(sent, state.uncertain)
            assertEquals(if (sent) 1 else 0, api.writes.size)
        }
    }

    @Test fun preflightPauseRestoresReadyInTheUi() = interruptWrite(sent = false)
    @Test fun dispatchedPauseKeepsUnknownInTheUi() = interruptWrite(sent = true)

    private fun kgSessionFailure(sent: Boolean) = runBlocking {
        withTimeout(5000) {
            preparePaused(writing = false)
            val api = Backend()
            if (sent) api.receipt = {
                com.musicone.source.kugou.Kg20Session.checkChange("/cloudlist.service/v6/add_song", 401)
            } else api.preflight = {
                throw com.musicone.source.sdk.SourceOperationException(
                    com.musicone.source.kugou.Kg20Session.PENDING, "temporary", true)
            }
            val state = controller(api)
            state.restoreOnce(); state.idle()
            state.resumeSaved(); state.idle()
            state.submit(); state.idle()
            assertEquals(if (sent) io.github.lizhongpin167.nightwave.R.string.kg20_change_unconfirmed
                else io.github.lizhongpin167.nightwave.R.string.kg_library_session, state.notice)
            assertTrue(state.paused && disk.inspect()!!.paused)
            assertEquals(if (sent) 1 else 0, api.writes.size)
            assertEquals(if (sent) MigrationStatus.UNKNOWN else MigrationStatus.READY, state.rows.first().status)
            val reopened = controller(api)
            reopened.restoreOnce(); reopened.idle()
            assertTrue(reopened.paused)
            assertEquals(0, api.targetReads)
            assertEquals(2, reopened.rows.size)
            reopened.resumeSaved(); reopened.idle()
            assertEquals(if (sent) 1 else 0, api.targetReads)
            assertEquals(if (sent) 1 else 2, reopened.ready)
            assertEquals(if (sent) 1 else 0, api.writes.size)
        }
    }

    @Test fun transientRenewalPausesWithoutLosingFirstSong() = kgSessionFailure(false)
    @Test fun rejectedSaveStopsAtFirstAndReconcilesWithoutWriting() = kgSessionFailure(true)
}
