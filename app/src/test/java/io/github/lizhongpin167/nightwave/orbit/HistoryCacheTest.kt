package io.github.lizhongpin167.nightwave.orbit

import java.time.Instant
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HistoryCacheTest {
    @get:Rule val folder=TemporaryFolder()
    private val row=Row("Song","Artist","spotify:track:example",image="cover")
    private fun listen(n:Long)=Listen(row,Instant.ofEpochMilli(n),"source")
    private fun page(vararg times:Long)=HistoryPage(times.map(::listen), times.last())
    @Test fun cachePreservesRepeatedPlaysAndSource() {
        val history=page(90,80,70)
        val disk=ShelfCache(folder.root){"a"}
        assertTrue(disk.put("feed_HISTORY",CachedShelf("a",5,Shelf(history.cacheRows(),1,3),cursor="70")))
        val loaded=ShelfCache(folder.root){"a"}.read("feed_HISTORY","a",10)!!
        assertEquals(history,loaded.timeline())
        assertEquals(listOf(row),loaded.timeline()!!.homeRows())
        assertNull(disk.read("feed_HISTORY","b",10))
        assertNull(disk.read("feed_HISTORY","a",MAX_AGE_MS+5))
    }
    @Test fun legacyTracksAreNotDated() {
        assertNull(CachedShelf("a",5,Shelf(listOf(row),1,1)).timeline())
    }
    @Test fun headRefreshKeepsOnlyContiguousTail() {
        val old=page(90,80,70,60)
        assertEquals(page(100,90,80,70,60),mergeHistory(old,page(100,90,80),null))
        assertEquals(page(100,90,75),mergeHistory(old,page(100,90,75),null))
        assertEquals(page(140,130),mergeHistory(old,page(140,130),null))
    }
    @Test fun paginationMustContinueTheOriginalCursor() {
        val old=page(90,80)
        assertEquals(page(90,80,70,60),mergeHistory(old,page(70,60),80))
        assertTrue(runCatching { mergeHistory(old,page(70,60),85) }.exceptionOrNull() is Incomplete)
    }
}
