package io.github.lizhongpin167.nightwave.sync

import io.github.lizhongpin167.nightwave.unified.UnifiedSearchError
import io.github.lizhongpin167.nightwave.unified.UnifiedSearchFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test

class MigrationTest {
    private val one = Pick("qq-1", Recording("Paper boat", "North", "Map", 202000))
    private val two = Pick("qq-2", Recording("Bird", "East", "Sky", 187000))
    private val hit = Pick("kg-1", one.song)
    private val other = Pick("kg-2", two.song)

    private class Fixture {
        var active = true
        var source = listOf<Pick>()
        var liked = listOf<Pick>()
        var matches: (Recording) -> List<Pick> = { emptyList() }
        var respond: (Pick) -> LikeResult = { LikeResult.ADDED }
        var retire: (Pick) -> Unit = {}
        val retired = mutableListOf<Pick>()
        val writes = mutableListOf<Pick>()
        val results = mutableListOf<MigrationStatus>()
        private val lane = Mutex()
        val session = MigrationSession(
            current = { active },
            readSource = { source },
            readTarget = { liked },
            find = { song, guard ->
                matches(song).map { pick ->
                    MatchRow(pick) {
                        check(lane.isLocked)
                        check(pick in retired)
                        if (!guard()) LikeResult.CHANGED
                        else if (liked.any { it.key == pick.key }) LikeResult.PRESENT
                        else { writes += pick; respond(pick) }
                    }
                }
            },
            lane = lane,
            intervalMs = 0L,
            retire = { pick ->
                check(lane.isLocked)
                retire(pick)
                retired += pick
            }
        )
        suspend fun commit(plan: MigrationPlan) {
            session.commitConfirmed(plan) { _, row -> results += row.status }
        }
    }

    private fun fixture() = Fixture().apply {
        source = listOf(one, two)
        matches = { listOf(hit, other) }
    }

    @Test fun previewIsReadOnlyAndOnlyClearUniqueMatchesAreSent() = runBlocking {
        val f = fixture()
        f.source = listOf(one, one, one.copy(key = "alias"), two, two.copy(key = "no-time", song = two.song.copy(ms = 0)))
        f.liked = listOf(other)
        val plan = f.session.preview()
        assertTrue(f.writes.isEmpty())
        assertTrue(f.retired.isEmpty())
        assertEquals(1, plan.ready)
        assertEquals(listOf(MigrationStatus.READY, MigrationStatus.DUPLICATE, MigrationStatus.DUPLICATE,
            MigrationStatus.PRESENT, MigrationStatus.AMBIGUOUS), plan.rows.map { it.status })
        f.commit(plan)
        assertEquals(listOf(hit), f.writes)
        assertEquals(listOf(hit), f.retired)
        assertTrue(runCatching { f.commit(plan) }.isFailure)
        assertEquals(1, f.writes.size)
    }

    @Test fun competingEditionsAndMissingSongsStayOut() = runBlocking {
        val f = fixture()
        f.matches = { listOf(hit, hit.copy(key = "other"), other.copy(song = two.song.copy(title = "Bird (Live)"))) }
        val plan = f.session.preview()
        assertEquals(listOf(MigrationStatus.AMBIGUOUS, MigrationStatus.MISSING), plan.rows.map { it.status })
        assertEquals(0, plan.ready)
        assertTrue(runCatching { f.commit(plan) }.isFailure)
        assertTrue(f.writes.isEmpty())
    }

    @Test fun aNewPreviewInvalidatesThePreviousOneAndAnotherSessionCannotReplayIt() = runBlocking {
        val f = fixture()
        val old = f.session.preview()
        val fresh = f.session.preview()
        assertTrue(runCatching { f.commit(old) }.isFailure)
        assertTrue(runCatching { fixture().commit(fresh) }.isFailure)
        assertTrue(f.writes.isEmpty())
        f.commit(fresh)
        assertEquals(listOf(hit, other), f.writes)
    }

    @Test fun accountSwitchStopsBeforeSubmitting() = runBlocking {
        val f = fixture()
        val plan = f.session.preview()
        f.active = false
        assertTrue(runCatching { f.commit(plan) }.exceptionOrNull() is MigrationChanged)
        assertTrue(f.writes.isEmpty())
    }

    @Test fun switchingDuringSearchCannotWriteToAnotherAccount() = runBlocking {
        val f = fixture()
        val plan = f.session.preview()
        f.matches = { f.active = false; listOf(hit, other) }
        assertTrue(runCatching { f.commit(plan) }.exceptionOrNull() is MigrationChanged)
        assertTrue(f.writes.isEmpty())
    }

    @Test fun rechecksSourceAndTargetVersionAfterPreview() = runBlocking {
        val f = fixture()
        val plan = f.session.preview()
        f.source = listOf(two)
        f.matches = { listOf(other.copy(song = two.song.copy(ms = 187500))) }
        f.commit(plan)
        assertEquals(listOf(MigrationStatus.CHANGED, MigrationStatus.CHANGED), f.results)
        assertTrue(f.writes.isEmpty())
    }

    @Test fun changedTargetIdsAndLateLikesDoNotWrite() = runBlocking {
        val f = fixture()
        val plan = f.session.preview()
        f.matches = { listOf(hit.copy(key = "replacement"), other) }
        f.liked = listOf(other)
        f.commit(plan)
        assertEquals(listOf(MigrationStatus.CHANGED, MigrationStatus.PRESENT), f.results)
        assertTrue(f.writes.isEmpty())
    }

    @Test fun lostReceiptStopsTheBatchWithoutResubmitting() = runBlocking {
        val f = fixture()
        val plan = f.session.preview()
        f.respond = { if (it == hit) throw java.io.IOException() else LikeResult.ADDED }
        assertTrue(runCatching { f.commit(plan) }.exceptionOrNull() is MigrationUnconfirmed)
        assertEquals(listOf(MigrationStatus.UNKNOWN), f.results)
        assertEquals(listOf(hit), f.writes)
        assertTrue(runCatching { f.commit(plan) }.isFailure)
    }

    @Test fun gatewayUnknownAlsoStopsFurtherWrites() = runBlocking {
        val f = fixture()
        val plan = f.session.preview()
        f.respond = { LikeResult.UNKNOWN }
        assertTrue(runCatching { f.commit(plan) }.exceptionOrNull() is MigrationUnconfirmed)
        assertEquals(listOf(MigrationStatus.UNKNOWN), f.results)
        assertEquals(listOf(hit), f.writes)
    }

    @Test fun failedLookupDoesNotWriteOrHideAnotherMatch() = runBlocking {
        val f = fixture()
        f.matches = { if (it == one.song) throw java.io.IOException() else listOf(other) }
        val plan = f.session.preview()
        assertEquals(listOf(MigrationStatus.FAILED, MigrationStatus.READY), plan.rows.map { it.status })
        f.commit(plan)
        assertEquals(listOf(other), f.writes)
    }

    @Test fun cancellingBetweenTracksStopsFurtherRequests() = runBlocking {
        val f = fixture()
        val plan = f.session.preview()
        val error = runCatching {
            f.session.commitConfirmed(plan) { _, _ -> throw CancellationException() }
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertEquals(listOf(hit), f.writes)
        assertTrue(runCatching { f.commit(plan) }.isFailure)
    }

    @Test fun failureToRetireAnOldLinkPreventsThatWrite() = runBlocking {
        val f = fixture()
        f.retire = { if (it == hit) throw java.io.IOException() }
        f.commit(f.session.preview())
        assertEquals(listOf(MigrationStatus.FAILED, MigrationStatus.ADDED), f.results)
        assertEquals(listOf(other), f.retired)
        assertEquals(listOf(other), f.writes)
    }

    @Test fun conflictingSourceKeyCannotSelectAnArbitrarySong() = runBlocking {
        val f = fixture()
        f.source = listOf(one, two.copy(key = one.key))
        val plan = f.session.preview()
        assertEquals(0, plan.ready)
        assertEquals(listOf(MigrationStatus.AMBIGUOUS, MigrationStatus.AMBIGUOUS), plan.rows.map { it.status })
    }

    @Test fun providerRateLimitStopsInsteadOfSendingMoreLookups() = runBlocking {
        val f = fixture()
        val plan = f.session.preview()
        var requests = 0
        f.matches = { requests++; throw UnifiedSearchError(UnifiedSearchFailure.BUSY) }
        val error = runCatching { f.commit(plan) }.exceptionOrNull()
        assertEquals(UnifiedSearchFailure.BUSY, (error as UnifiedSearchError).reason)
        assertEquals(1, requests)
        assertTrue(f.writes.isEmpty())
    }

    @Test fun ownerCheckAlsoRunsAfterTheWriteCallback() = runBlocking {
        val f = fixture()
        val plan = f.session.preview()
        val error = runCatching {
            f.session.commitConfirmed(plan, writing = { f.active = false })
        }.exceptionOrNull()
        assertTrue(error is MigrationChanged)
        assertTrue(f.writes.isEmpty())
    }
}
