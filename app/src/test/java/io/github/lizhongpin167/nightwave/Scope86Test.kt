package io.github.lizhongpin167.nightwave

import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.source.sonicStreamParams
import org.junit.Assert.*
import org.junit.Test

class Scope86Test {
    private fun song(id:String,src:String)=Track(id,src,path=id,title="Same",cover="cover-$id")
    @Test fun indexChangesKeepTheSameHero() {
        val chosen=song("stable","a")
        val items=mutableListOf(chosen)
        repeat(575) {
            items.add(0,song(it.toString(),"b"))
            assertEquals("stable",stableHero(items,chosen.id)?.id)
        }
        assertEquals("new",stableHero(listOf(chosen.copy(cover="new")),chosen.id)?.cover)
        assertNull(stableHero(emptyList(),chosen.id))
        assertEquals("other",stableHero(listOf(song("other","b")),chosen.id)?.id)
    }
    @Test fun filterByIdNotNameAndKeepAggregate() {
        val a=Source("a","Server","NAVIDROME")
        val b=a.copy(id="b")
        assertNotEquals(sourceTitle(listOf(a,b),a),sourceTitle(listOf(a,b),b))
        val items=listOf(song("1","a"),song("2","b"))
        assertEquals(listOf(items.first()),scopedSongs(items,"a"))
        assertEquals(items,scopedSongs(items,""))
        assertTrue(scopedSongs(items,"c").isEmpty())
    }
    @Test fun deckMatchesLibraryGrouping() {
        val a=song("1","a").copy(artist="A",album="Live",favorite=true)
        val b=a.copy(id="2",sourceId="b",recent=1,favorite=false)
        val songs=listOf(a,b,a.copy(id="3",artist="B"),song("4","a").copy(album=""))
        assertEquals(DeckStats(4,3,3,2,1),deckStats(songs))
        assertEquals(DeckStats(3,3,2,2,0),deckStats(scopedSongs(songs,"a")))
        assertEquals(DeckStats(1,1,1,0,1),deckStats(scopedSongs(songs,"b")))
        assertEquals(DeckStats(0,0,0,0,0),deckStats(emptyList()))
    }
    @Test fun rawAndTranscodingAreExclusive() {
        assertEquals(mapOf("id" to "x","format" to "raw"),sonicStreamParams("x",0))
        for (n in listOf(64,128,192,320)){
            assertEquals(mapOf("id" to "x","format" to "mp3","maxBitRate" to n.toString()),sonicStreamParams("x",n))
        }
    }
}
