package io.github.lizhongpin167.nightwave.sync

import io.github.lizhongpin167.nightwave.unified.UnifiedSearchError
import io.github.lizhongpin167.nightwave.unified.UnifiedSearchFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class LikeFallback15Test {
    private val source = Recording("木桥 (Remix)", "林北", "小岛", 193_000)
    private val exact = row("mix", source)
    private val original = row("original", source.copy(title = "木桥"))

    private fun row(key: String, song: Recording) = MatchRow(Pick(key, song)) {
        error("Search must never submit a like")
    }

    @Test fun firstStrictHitNeedsNoDelayOrExtraSearch() = runBlocking {
        val calls = mutableListOf<String>()
        val rows = searchLikeRows(source, { true }, { fail("Extra delay") }) { term ->
            calls += term
            listOf(exact)
        }
        assertEquals(listOf(source.term), calls)
        assertSame(exact, rows.single())
    }

    @Test fun weakerEditionDoesNotHideTheRightCutOnTheNextPage() = runBlocking {
        val events = mutableListOf<String>()
        val rows = searchLikeRows(source, { true }, { events += "wait:$it" }) { term ->
            events += term
            if (term == source.term) listOf(original) else listOf(exact)
        }
        assertEquals(listOf("木桥 (Remix) 林北", "wait:650", "木桥 林北"), events)
        assertEquals(listOf(original, exact), rows)
        assertEquals(exact.pick, selectRecording(source, rows.map { it.pick }).automatic)
    }

    @Test fun titleOnlyIsLastAndCannotPromoteAnUnlabelledVersion() = runBlocking {
        val calls = mutableListOf<String>()
        val waits = mutableListOf<Long>()
        val rows = searchLikeRows(source, { true }, { waits += it }) { term ->
            calls += term
            if (term == "木桥") listOf(original) else emptyList()
        }
        assertEquals(listOf("木桥 (Remix) 林北", "木桥 林北", "木桥"), calls)
        assertEquals(listOf(650L, 650L), waits)
        val picks = rows.map { it.pick }
        assertNull(selectRecording(source, picks).automatic)
        assertEquals(listOf(original.pick), relatedLikeChoices(source, picks))
    }

    @Test fun noRepeatedQueryForPlainOrTruncatedTitles() = runBlocking {
        for (title in listOf("木桥", "桥".repeat(120))) {
            val calls = mutableListOf<String>()
            val song = source.copy(title = title)
            searchLikeRows(song, { true }, {}) { term -> calls += term; emptyList() }
            assertEquals(listOf(song.term, title).distinct(), calls)
        }
    }

    @Test fun conflictsAcrossSearchesSurviveEvenBeyondTheChoiceCap() = runBlocking {
        val conflicting = row(exact.pick.key, original.pick.song)
        val earlier = List(10) { row("other$it", source.copy(artists = "江南")) } + conflicting
        val rows = searchLikeRows(source, { true }, {}) { term ->
            when (term) {
                source.term -> earlier
                "木桥 林北" -> listOf(exact)
                else -> emptyList()
            }
        }
        assertEquals(earlier + exact, rows)
        val picks = rows.map { it.pick }
        assertEquals(Selection(null, emptyList()), selectRecording(source, picks))
        assertTrue(relatedLikeChoices(source, picks).isEmpty())
    }

    @Test fun staleAccountDropsEarlierRowsAndLateResults() = runBlocking {
        for (changeDuringWait in listOf(true, false)) {
            var active = true
            var calls = 0
            val rows = searchLikeRows(source, { active }, { if (changeDuringWait) active = false }) {
                if (++calls == 1) listOf(original) else {
                    active = false
                    listOf(exact)
                }
            }
            assertTrue(rows.isEmpty())
            assertEquals(if (changeDuringWait) 1 else 2, calls)
        }
        assertTrue(searchLikeRows(source, { false }) { error("stale before lookup") }.isEmpty())
    }

    @Test fun noRetryOrPartialResultsAfterFailure() = runBlocking {
        for (failure in listOf(UnifiedSearchError(UnifiedSearchFailure.BUSY),
            NeedPermission(), IOException(), CancellationException())) {
            var calls = 0
            val caught = runCatching {
                searchLikeRows(source, { true }, {}) {
                    if (++calls == 1) listOf(original) else throw failure
                }
            }.exceptionOrNull()
            assertSame(failure, caught)
            assertEquals(2, calls)
        }
    }

    @Test fun cancelledLookupCannotPublishEvenIfTransportReturnsNormally() = runBlocking {
        var published = false
        val task = launch {
            searchLikeRows(source, { true }, {}) {
                currentCoroutineContext().cancel()
                listOf(exact)
            }
            published = true
        }
        task.join()
        assertTrue(task.isCancelled)
        assertFalse(published)
    }
}
