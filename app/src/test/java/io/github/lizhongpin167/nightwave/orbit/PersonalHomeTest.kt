package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.JsonParser
import io.github.lizhongpin167.nightwave.ui.*
import org.junit.Assert.*
import org.junit.Test

class PersonalHomeTest {
    private val a="spotify:track:"+"A".repeat(22)
    private val b="spotify:track:"+"B".repeat(22)
    private fun json(source:String)=JsonParser.parseString(source).asJsonObject
    private val row=Row("A","artist",a,duration=123000)
    private val live=Now("here",row,true,8200)

    @Test fun editsRoundTripAndKeepDisabledSections() {
        val home=defaultHome(true).moved(0,3).map { if(it.block==Block.TOP) it.copy(count=3,enabled=false) else it }
        assertEquals(home,decodeHome(true,home.encodeHome()))
        assertEquals(10,home.size)
        assertEquals(4,home[3].count)
        assertFalse(home.first{it.block==Block.ALBUMS}.enabled)
    }

    @Test fun futureAndDamagedLayoutsRecover() {
        val home=decodeHome(true,"OLD:10:true;HISTORY:0:false;HISTORY:10:true;SHORTCUTS:55:foo;TOP")
        assertEquals(defaultHome(true).map{it.block}.toSet(),home.map{it.block}.toSet())
        assertEquals(10,home.size)
        assertEquals(Slot(Block.HISTORY,1,false),home.first())
        assertEquals(8,home[1].count)
        assertEquals(defaultHome(false),decodeHome(false,null))
        assertTrue(decodeHome(false,home.encodeHome()).none{it.block==Block.TOP})
    }

    @Test fun reorderingIsImmutableAndBounded() {
        val list=listOf(1,2,3,4)
        assertSame(list,list.moved(-1,2))
        assertEquals(listOf(3,1,2,4),list.moved(2,0))
        assertEquals(list,list.moved(0,3).moved(3,0))
    }

    @Test fun oldGrantsSkipUnavailableEndpoints() {
        val old=setOf("user-library-read")
        assertNull(Block.TOP.feed(old))
        assertNull(Block.HISTORY.feed(old))
        assertNotNull(Block.ALBUMS.feed(old))
        assertNotNull(Block.ARTISTS.feed(old+TASTE))
        assertTrue(Block.TOP.feed(old+TASTE)!!.contains("short_term"))
        assertNotNull(Block.HISTORY.feed(old+HISTORY_READ))
        assertNull(Block.LISTS.feed(old))
    }

    @Test fun historySkipsMissingAndRepeatedPlays() {
        val raw="""{"uri":"$a","name":"A","artists":[{"name":"Singer"}],"album":{"name":"Record"}}"""
        val recent=json("""{"items":[{"track":$raw},null,{"track":$raw},{"track":null},{}]}""")
        val song=parseFeed(Block.HISTORY,recent).single()
        assertEquals("Singer",song.subtitle)
        assertEquals("Record",song.album)
        assertEquals(song,parseFeed(Block.TOP,json("""{"items":[$raw]}""")).single())
        assertTrue(parseFeed(Block.TOP,json("""{"items":[]}""")).isEmpty())
    }

    @Test fun albumsAndArtistsAreNotPlayableTracks() {
        val album="""{"name":"One","uri":"${a.replace("track","album")}","artists":[{"name":"A"}]}"""
        val artist="""{"name":"Two","uri":"${b.replace("track","artist")}"}"""
        assertEquals("A",parseFeed(Block.ALBUMS,json("""{"items":[{"album":$album},{}]}""")).single().subtitle)
        assertEquals("Two",parseFeed(Block.ARTISTS,json("""{"items":[$album,$artist]}""")).single().title)
    }

    @Test fun queueWriteHonoursPositionAndCursor() {
        val rows=listOf(row.copy(uri=b),row,row.copy(uri=b.replace('B','C')))
        val body=json(queueBody(live,live,rows,false,1))
        assertEquals(8200,body.get("position_ms").asInt)
        assertEquals(2,body.getAsJsonArray("uris").size())
        assertEquals(a,body.getAsJsonArray("uris")[0].asString)
    }

    @Test fun refuseStaleQueueOrAccidentalResume() {
        for (n in listOf(null,live.copy(phone="other"),live.copy(row=row.copy(uri=b)),
            live.copy(playing=false),live.copy(shuffle=true),live.copy(pos=122999))) {
            assertTrue(runCatching{queueBody(live,n,listOf(row),false,0)}.exceptionOrNull() is Moved)
        }
        val paused=live.copy(playing=false)
        assertTrue(queueBody(paused,paused,listOf(row),true,0).contains(a))
    }

    @Test fun playNextBothInsertsAndPromotesWithoutDuplicates() {
        val next=row.copy(uri=b)
        val last=row.copy(uri=a.replace('A','C'))
        val list=listOf(row,last)
        assertEquals(listOf(row,next,last),list.playNext(0,next))
        assertEquals(listOf(row,next,last),listOf(row,last,next).playNext(0,next))
        assertEquals(list,list.playNext(0,row))
        assertEquals(listOf(next,row,next,last,next),listOf(next,row,last,next,next).playNext(1,next))
        assertEquals(listOf(next,row,next),listOf(next,row).playNext(1,next))
    }

    @Test fun parseConnectMode() {
        val data=json("""{"device":{"id":"x"},"item":{"uri":"$a","name":"A"},"shuffle_state":true,"repeat_state":"off"}""")
        assertEquals(Order.RANDOM,now(data)!!.mode())
        assertEquals("列表循环",live.copy(repeat="context").snapshot(QueueCursor(2,1)).modeName())
        assertEquals("单曲循环",live.copy(repeat="track").snapshot(QueueCursor(2,1)).modeName())
    }
}
