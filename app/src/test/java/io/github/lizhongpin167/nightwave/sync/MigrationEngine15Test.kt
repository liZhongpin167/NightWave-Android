package io.github.lizhongpin167.nightwave.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class MigrationEngine15Test {
    private val source = Pick("qq-1", Recording("Paper boat", "North", "Map", 202000))
    private val hit = Pick("kg-1", source.song.copy(ms = 202400))
    private val other = Pick("qq-2", Recording("Bird", "East", "Sky", 187000))

    private class Fixture {
        var active = true
        var from: suspend () -> List<Pick> = { emptyList() }
        var to: suspend () -> List<Pick> = { emptyList() }
        var matches: (Recording) -> List<Pick> = { emptyList() }
        val searches = mutableListOf<Recording>()
        val writes = mutableListOf<Pick>()
        val session = MigrationSession(
            current = { active },
            readSource = { from() },
            readTarget = { to() },
            find = { song, allowed ->
                searches += song
                matches(song).map { pick ->
                    MatchRow(pick) {
                        check(allowed())
                        writes += pick
                        LikeResult.ADDED
                    }
                }
            },
            lane = Mutex(),
            intervalMs = 0,
            targetKey = { it.lowercase() }
        )
    }

    @Test fun eitherLibraryCanFinishFirstAndMatchingWaitsForBoth() = runBlocking {
        for (sourceFirst in listOf(true, false)) {
            val f = Fixture()
            // Neither reader can finish until the other has started. No timing assumptions.
            val slowStarted = CompletableDeferred<Unit>()
            val fastReported = CompletableDeferred<Unit>()
            suspend fun rendezvous(fast: Boolean) {
                if (fast) slowStarted.await()
                else {
                    slowStarted.complete(Unit)
                    fastReported.await()
                }
            }
            f.from = { rendezvous(sourceFirst); listOf(source) }
            f.to = { rendezvous(!sourceFirst); listOf(hit, other) }
            val scans = mutableListOf<Pair<Boolean, Int>>()
            val progress = mutableListOf<Pair<Int, Int>>()
            val plan = withTimeout(3000) {
                f.session.preview(scanned = { from, count ->
                    scans += from to count
                    fastReported.complete(Unit)
                }) { done, total ->
                    assertEquals(2, scans.size)
                    progress += done to total
                }
            }
            val sourceThenTarget = listOf(true to 1, false to 2)
            assertEquals(if (sourceFirst) sourceThenTarget else sourceThenTarget.reversed(), scans)
            assertEquals(listOf(0 to 1, 1 to 1), progress)
            assertEquals(MigrationRow(source, MigrationStatus.PRESENT, hit), plan.rows.single())
            assertTrue(f.searches.isEmpty())
            assertTrue(f.writes.isEmpty())
        }
    }

    @Test fun targetCancellationStopsTheSourceAndInvalidatesThePreviousPlan() = runBlocking {
        val f = Fixture()
        f.from = { listOf(source) }
        f.matches = { listOf(hit) }
        val old = f.session.preview()
        assertEquals(1, old.ready)
        val started = CompletableDeferred<Unit>()
        var stopped = false
        f.from = {
            started.complete(Unit)
            try { awaitCancellation() } finally { stopped = true }
        }
        f.to = { started.await(); throw CancellationException("target stopped") }
        val error = runCatching { withTimeout(3000) { f.session.preview() } }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertEquals("target stopped", error?.message)
        assertTrue(stopped)
        f.from = { listOf(source) }
        assertTrue(runCatching { f.session.commitConfirmed(old) }.isFailure)
        assertEquals(listOf(source.song), f.searches)
        assertTrue(f.writes.isEmpty())
    }

    @Test fun changingAccountInScanCallbackCancelsTheOtherReaderBeforeMatching() = runBlocking {
        val f = Fixture()
        val started = CompletableDeferred<Unit>()
        var stopped = false
        f.from = { started.await(); listOf(source) }
        f.to = {
            started.complete(Unit)
            try { awaitCancellation() } finally { stopped = true }
        }
        val error = runCatching {
            withTimeout(3000) {
                f.session.preview(scanned = { _, _ -> f.active = false })
            }
        }.exceptionOrNull()
        assertTrue(error is MigrationChanged)
        assertTrue(stopped)
        assertTrue(f.searches.isEmpty())
        assertTrue(f.writes.isEmpty())
    }

    @Test fun duplicateSourcesAndQueuedRecordingsSkipSearchButConfirmationStillRematchesOnce() = runBlocking {
        val f = Fixture()
        val variant = source.copy(key = "qq-3", song = source.song.copy(ms = 203000))
        val songs = listOf(
            source, source.copy(key = "alias"), source.copy(key = "same-as-target", song = hit.song),
            variant, other, other.copy(key = "missing-alias")
        )
        f.from = { songs }
        // Identical text IDs from different providers do not establish membership.
        f.to = { listOf(Pick(source.key, Recording("Daylight", "West", "Lake", 184000))) }
        f.matches = {
            when (it) {
                source.song -> listOf(hit)
                variant.song -> listOf(Pick(hit.key.uppercase(), variant.song))
                else -> emptyList()
            }
        }
        val plan = f.session.preview()
        assertEquals(songs, plan.rows.map { it.source })
        assertEquals(listOf(
            MigrationStatus.READY, MigrationStatus.DUPLICATE, MigrationStatus.DUPLICATE,
            MigrationStatus.DUPLICATE, MigrationStatus.MISSING, MigrationStatus.DUPLICATE
        ), plan.rows.map { it.status })
        assertEquals(listOf(source.song, variant.song, other.song), f.searches)
        assertTrue(f.writes.isEmpty())
        f.session.commitConfirmed(plan)
        assertTrue(runCatching { f.session.commitConfirmed(plan) }.isFailure)
        assertEquals(listOf(source.song, variant.song, other.song, source.song), f.searches)
        assertEquals(listOf(hit), f.writes)
    }

    @Test fun normalizedTargetIdStillPreventsAddingWhenLibraryMetadataIsStale() = runBlocking {
        val f = Fixture()
        f.from = { listOf(source) }
        f.to = { listOf(Pick(hit.key.uppercase(), other.song)) }
        f.matches = { listOf(hit) }
        val plan = f.session.preview()
        assertEquals(listOf(source.song), f.searches)
        assertEquals(MigrationStatus.PRESENT, plan.rows.single().status)
        assertEquals(0, plan.ready)
        assertTrue(f.writes.isEmpty())
    }
}
