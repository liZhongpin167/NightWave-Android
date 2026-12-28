package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.ui.Block
import io.github.lizhongpin167.nightwave.ui.Slot
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class StartupCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private val now = 100_000_000L
    private val song = Row("Track", "Artist", "spotify:track:one")
    private fun cache(key:String = "one") = ShelfCache(folder.root) { key }

    @Test fun warmAccessIsBoundToLoginAndExpiry() {
        val memory = WarmAccess()
        val grant = Grant("example", "unused", "read", now + 120_000)
        memory.update("one", grant)
        assertEquals("example", memory.restore("one", "unused", "read", now).access)
        assertEquals("", memory.restore("two", "unused", "read", now).access)
        assertEquals("", memory.restore("one", "unused", "read", now + 30_000).access)
        assertEquals("", WarmAccess().restore("one", "unused", "read", now).access)
        memory.update(null, null)
        assertEquals("", memory.restore("one", "unused", "read", now).access)
    }

    @Test fun profileSurvivesReopeningButNotLogout() {
        val row=Row("Spotify", "Test", null, ownerId="owner")
        val profile=CachedShelf("one", now, Shelf(listOf(row),1,1))
        assertTrue(cache().put("profile",profile))
        assertEquals(profile,cache().read("profile","one",now+1))
        assertNull(cache("two").read("profile","one",now+1))
        assertFalse(cache().read("profile","one",now+FRESH_MS)!!.fresh(now+FRESH_MS))
        cache().clear()
        assertNull(cache().read("profile","one",now+2))
    }

    @Test fun recentPlaybackExpiresBeforeRankings() {
        val snapshot=CachedShelf("one", now, Shelf(listOf(song),1,1))
        val feeds=listOf(Block.ARTISTS,Block.TOP,Block.HALF,Block.YEAR,Block.HISTORY)
        fun due(elapsed:Long) = feeds.filterNot { snapshot.fresh(now+elapsed,it.freshFor()) }
        assertTrue(due(60_000).isEmpty())
        assertEquals(listOf(Block.HISTORY),due(30*60_000L))
        assertEquals(feeds,due(FRESH_MS))
    }

    @Test fun hiddenHomeSectionsAreDeferredUntilOpeningLibrary() {
        val home=listOf(Slot(Block.HISTORY,enabled=false), Slot(Block.TOP))
        assertEquals(setOf(Block.TOP),onlineFeeds(home,false))
        assertEquals(setOf(Block.TOP,Block.HISTORY,Block.ARTISTS),onlineFeeds(home,true))
    }

    @Test fun visibleLikesUseCompleteRecentShelfOnly() {
        val saved=SavedIndex(Shelf(listOf(song),1,1),now)
        assertEquals(true,saved.answer(song.uri!!,now))
        assertEquals(false,saved.answer("spotify:track:other",now))
        assertNull(saved.answer("spotify:artist:other",now))
        assertNull(saved.answer(requireNotNull(song.uri),now+RECENT_MS))
        assertNull(saved.answer(requireNotNull(song.uri),now-1))
        val partial=SavedIndex(Shelf(listOf(song),1,2),now)
        assertNull(partial.answer("spotify:track:other",now))
        val missing=SavedIndex(Shelf(listOf(song.copy(uri=null)),1,1),now)
        assertNull(missing.answer("spotify:track:other",now))
    }

    @Test fun albumEditsEvictOnlyCurrentAccountsAlbums() {
        val entry=CachedShelf("one",now,Shelf(listOf(song),1,1))
        for (key in listOf("albums","lists")) assertTrue(cache().put(key,entry))
        cache("two").invalidate("albums","one")
        assertNotNull(cache().read("albums","one",now))
        cache().invalidate("albums","one")
        assertNull(cache().read("albums","one",now))
        assertNotNull(cache().read("lists","one",now))
    }
}
