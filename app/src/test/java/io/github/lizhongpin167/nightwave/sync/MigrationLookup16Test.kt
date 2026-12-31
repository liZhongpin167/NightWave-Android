package io.github.lizhongpin167.nightwave.sync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MigrationLookup16Test {
    @Test fun requestTimeIsPartOfTheIntervalAndRepeatedTermsUseMetadataOnly() = runBlocking {
        var now = 0L
        val starts = mutableListOf<Long>()
        val cache = MigrationLookup({ now }, { now += it })
        var writes = 0
        suspend fun search(term: String): List<MatchRow> {
            starts.add(now)
            now += if (term == "third") 920L else 480L
            return listOf(MatchRow(Pick(term, Recording(term, "Artist","Album",123000))) {
                writes++; LikeResult.ADDED
            })
        }
        for (q in listOf("first", "second", "second", "third", "fourth"))
            cache.query(q, {true}, ::search)
        assertEquals(listOf(0L,650L,1300L,2220L),starts)
        assertEquals(2700L,now)
        val hit=cache.query("first",{true},::search)
        try { hit.single().add(); fail() } catch (_: IllegalStateException) {}
        assertEquals(0,writes)
    }

    @Test fun failedReadNotCachedAndSessionCheckedBeforeHit() = runBlocking {
        var t=0L
        val lookup=MigrationLookup({t},{t+=it})
        try { lookup.query("query",{true}) { throw java.io.IOException() }; fail() }
        catch (_: java.io.IOException) {}
        var called=0
        lookup.query("query",{true}) { called++; emptyList() }
        assertEquals(1,called)
        assertEquals(650L,t)
        try { lookup.query("query",{false}) { error("no fetch") }; fail() }
        catch (_: MigrationChanged) {}
    }

    @Test fun oneHundredQueriesStartAtMostOncePer650ms() = runBlocking {
        var time=0L
        val cache=MigrationLookup({time},{time+=it})
        repeat(100) { i ->
            cache.query("song "+i,{true}) {
                assertEquals(i*650L,time)
                time+=480L
                emptyList()
            }
        }
        assertEquals(64830L,time)
    }
}
