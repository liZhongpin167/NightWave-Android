package io.github.lizhongpin167.nightwave.sync

import com.musicone.source.kugou.Kg20Session
import com.musicone.source.sdk.SourceOperationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test

class KgBatch21Test {
    @Test fun rejectionPausesBeforeSecondRowAndReleasesGate() = runBlocking {
        val rows = listOf(Pick("a", Recording("Paper boat","North","Map",202000)),
            Pick("b", Recording("Bird","East","Sky",187000)))
        var requests = 0
        var busy = false
        var ended = 0
        val session = MigrationSession({true}, {rows}, {emptyList()}, {song, _ ->
            listOf(MatchRow(Pick("kg-" + song.title, song)) {
                check(busy)
                requests++
                throw SourceOperationException(Kg20Session.PENDING, "synthetic", false)
            })
        }, Mutex(), intervalMs = 0, beginBatch = { busy = true }, finish = { busy = false; ended++ })
        val plan = session.preview()
        assertFalse(busy)
        assertEquals(2, plan.ready)
        val problem = runCatching { session.commitConfirmed(plan) }.exceptionOrNull()
        assertTrue(problem is SourceOperationException || problem is MigrationUnconfirmed)
        assertEquals(1, requests)
        assertEquals(1, ended)
        assertFalse(busy)
    }
}
