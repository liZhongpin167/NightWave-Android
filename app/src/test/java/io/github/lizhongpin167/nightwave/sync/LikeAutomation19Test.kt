package io.github.lizhongpin167.nightwave.sync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class LikeAutomation19Test {
    private val song = Recording("Station", "A & B", "North", 185_000L)
    private val task = SyncTask(1, Platform.QQ, "q", song, Platform.KUGOU, "k", 1)
    private val one = Pick("a",song)
    private val two = Pick("b",song.copy(artists="B / A", ms=185_350L))

    @Test fun equivalentCopiesResolveWithoutPromptRegardlessOfSearchOrder() {
        for (candidates in listOf(listOf(one,two),listOf(two,one),listOf(one,two,one))) {
            val result = task.resolve(candidates)
            assertEquals(LikeResult.RUNNING, result.result)
            assertEquals(one,result.picked)
            assertTrue(result.options.isEmpty())
        }
        assertEquals(one,task.resolve(listOf(two.copy(song=song),one)).picked)
        assertNull(selectRecording(song,listOf(one,two)).automatic)
    }

    @Test fun noApproximateAutoSaveOnEditionDurationOrIdConflict() {
        for (other in listOf(song.copy(ms=0),song.copy(ms=187_000L),song.copy(title="Station (Live)"),
            song.copy(album="Remix"),song.copy(artists="B"))) {
            assertNull(sameReleaseCopy(song, listOf(one,two.copy(song=other))))
        }
        assertNull(sameReleaseCopy(song,listOf(one,one.copy(song=song.copy(title="Other")),two)))
        assertNull(sameReleaseCopy(song,listOf(one,two.copy(key=" "))))
        assertNull(sameReleaseCopy(song.copy(album=""),listOf(one,two)))
        assertNull(task.resolve(listOf(one.copy(song=song.copy(title="Station (Live)")))).picked)
    }

    @Test fun pacedCommitChargesNetworkTimeWithoutBursts() = runBlocking {
        var now=0L
        val waits=mutableListOf<Long>()
        val gate=MigrationPacer(650L, {now}, {waits += it; now += it})
        val starts=mutableListOf<Long>()
        for (work in listOf(480L,900L,0L,300L)) {
            gate.next()
            starts += now
            now += work
        }
        assertEquals(listOf(0L,650L,1550L,2200L),starts)
        assertEquals(listOf(170L,650L),waits)
    }

    @Test fun previewReusesCaseOnlySearchAndNeverKeepsAWriteClosure() = runBlocking {
        val lookup=MigrationLookup({0L},{fail()})
        var searches=0
        for (term in listOf("Station A","station a ")) {
            val hits=lookup.query(term,{true}) { searches++; listOf(MatchRow(one){LikeResult.ADDED}) }
            assertEquals(one,hits.single().pick)
            try { hits.single().add();fail() } catch (_: IllegalStateException) {}
        }
        assertEquals(1,searches)
    }
}
