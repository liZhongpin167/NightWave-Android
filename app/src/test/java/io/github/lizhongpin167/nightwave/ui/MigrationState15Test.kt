package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.sync.*
import io.github.lizhongpin167.nightwave.unified.QQPlaylist
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test
import kotlin.coroutines.ContinuationInterceptor

/** Run the actual screen controller without an Android account, device or HTTP client. */
class MigrationState15Test {
    private class Fake : MigrationBackend {
        val source = MigrationAccount(Platform.QQ, "q", "Q")
        var destination = MigrationAccount(Platform.KUGOU, "k", "K")
        var reads = 0
        var targetReads = 0
        var writes = 0
        var starts = 0
        val inSearch = CompletableDeferred<Unit>()
        val inWrite = CompletableDeferred<Unit>()
        val search = CompletableDeferred<Unit>()
        val save = CompletableDeferred<Unit>()
        override fun accounts() = mapOf(Platform.QQ to source, Platform.KUGOU to destination)
        override fun stillCurrent(account: MigrationAccount) = accounts()[account.platform]?.owner == account.owner
        override suspend fun playlists(source: MigrationAccount, partial: () -> Unit) = emptyList<QQPlaylist>()
        override fun session(source: MigrationAccount, playlist: QQPlaylist?, target: MigrationAccount,
                             unavailable: (Int) -> Unit): MigrationSession {
            val song = Recording("Test", "Artist", "Demo", 100000)
            return MigrationSession(
                current = { stillCurrent(source) && stillCurrent(target) },
                readSource = { reads++; listOf(Pick("s", song)) },
                readTarget = { targetReads++; emptyList() },
                find = { _, _ ->
                    inSearch.complete(Unit)
                    search.await()
                    listOf(MatchRow(Pick("t", song)) {
                        writes++
                        inWrite.complete(Unit)
                        save.await()
                        LikeResult.ADDED
                    })
                }, lane = Mutex(), intervalMs = 0L
            )
        }
    }

    private fun scenario(block: suspend (MigrationState, Fake) -> Unit) = runBlocking {
        withTimeout(6000) {
            val fake = Fake()
            val dispatcher = coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
            val state = MigrationState(this, fake, foreground = { fake.starts++ }, ui = dispatcher, io = dispatcher)
            state.attach()
            state.awaitIdle()
            assertTrue(state.canRead)
            state.preview()
            fake.inSearch.await()
            block(state, fake)
        }
    }
    private suspend fun MigrationState.awaitIdle() { while (busy) yield() }

    @Test fun navigationCannotRestartAReadOrReplayAWrite() = scenario { state, api ->
        assertEquals(R.string.migration_matching, state.operation)
        assertEquals(1, state.sourceCount)
        assertEquals(0, state.targetCount)
        repeat(4) { state.attach(); state.preview(); state.refresh(); state.submit() }
        assertEquals(1, api.reads)
        assertEquals(1, api.targetReads)
        assertEquals(0, api.writes)
        api.search.complete(Unit)
        state.awaitIdle()
        state.attach()
        yield()
        assertEquals(1, state.ready)
        assertEquals(0, api.writes)
        state.submit()
        api.inWrite.await()
        repeat(4) { state.attach(); state.submit(); state.clearPreview() }
        assertEquals(1, api.writes)
        assertEquals(R.string.migration_writing, state.operation)
        api.save.complete(Unit)
        state.awaitIdle()
        state.attach()
        yield()
        assertEquals(1, state.processed)
        assertEquals(MigrationStatus.ADDED, state.rows.single().status)
        assertEquals(2, api.starts)
        assertEquals(2, api.reads)
        assertEquals(1, api.writes)
    }

    @Test fun explicitCancellationStopsPendingReadsAndAllowsNewPreview() = scenario { state, api ->
        state.cancel()
        state.awaitIdle()
        assertEquals(R.string.migration_cancelled, state.notice)
        assertTrue(state.canRead)
        assertEquals(0, api.writes)
        api.search.complete(Unit)
        state.preview()
        state.awaitIdle()
        assertEquals(2, api.reads)
        assertEquals(1, state.ready)
    }

    @Test fun logoutInvalidatesPrivateResultsAndCommitAuthorization() = scenario { state, api ->
        api.search.complete(Unit)
        state.awaitIdle()
        assertEquals(1, state.ready)
        state.signedOut(Platform.SPOTIFY)
        assertTrue(state.reviewed)
        state.signedOut(Platform.KUGOU)
        state.submit()
        assertTrue(state.rows.isEmpty())
        assertTrue(state.accounts.isEmpty())
        assertEquals(0, api.writes)
    }

    @Test fun accountChangeDuringPreviewIsNotPublished() = scenario { state, api ->
        api.destination = api.destination.copy(owner = "different")
        api.search.complete(Unit)
        state.awaitIdle()
        assertEquals(R.string.sync_changed, state.notice)
        assertFalse(state.reviewed)
        assertTrue(state.rows.isEmpty())
    }

    @Test fun cancellationDuringWriteRemainsUncertainAndCannotBeReplayed() = scenario { state, api ->
        api.search.complete(Unit)
        state.awaitIdle()
        state.submit()
        api.inWrite.await()
        state.cancel()
        state.awaitIdle()
        state.attach()
        state.submit()
        assertEquals(1, api.writes)
        assertEquals(MigrationStatus.UNKNOWN, state.rows.single().status)
        assertEquals(R.string.migration_stopped, state.notice)
    }
}
