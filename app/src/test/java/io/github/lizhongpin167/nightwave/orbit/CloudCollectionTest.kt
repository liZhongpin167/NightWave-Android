package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.ui.*
import org.junit.Assert.*
import org.junit.Test

class CloudCollectionTest {
    private val track="spotify:track:"+"c".repeat(22)
    private val album=track.replace("track","album")
    private val row=Row("Cloud","Night",track,album="Sky")

    @Test fun allPeriodsRespectGrantAndRange(){
        val scopes=setOf(TASTE)
        listOf(Block.TOP,Block.HALF,Block.YEAR).zip(Period.entries).forEach { (block,range) ->
            assertNull(block.feed(emptySet()))
            assertEquals("/me/top/tracks?time_range="+range.code+"&limit=50",block.feed(scopes))
            assertEquals("/me/top/artists?time_range="+range.code+"&limit=50",Block.ARTISTS.feed(scopes,range))
            val data=decodeResponse("""{"items":[{"name":"Cloud","uri":"$track"}]}""")
            assertEquals(track,parseFeed(block,data).single().uri)
        }
    }
    @Test fun bodyVariants(){
        assertEquals("rev",decodeResponse("""{"snapshot_id":"rev"}""").str("snapshot_id"))
        assertEquals(0,decodeResponse("").size())
        assertFalse(checkMembership(decodeResponse("[false]")))
        for(bad in listOf("[]","[null]","[0]","[true,false]","{}")) {
            assertTrue(runCatching{checkMembership(decodeResponse(bad))}.exceptionOrNull() is Incomplete)
        }
    }
    @Test fun firstLoginIsReadOnlyForLibrary(){
        val read=Login("a".repeat(32),streamRequested=true).authorize()
        for(scope in EDIT_SCOPES)assertFalse(read.contains(scope))
        val write=Login("a".repeat(32),streamRequested=true,extra=setOf(SAVE_SCOPE,"other")).authorize()
        assertTrue(write.contains(SAVE_SCOPE))
        assertFalse(write.contains("other"))
        assertFalse(write.contains(IMAGE_SCOPE))
    }
    @Test fun verifyBothWriteDirections(){
        for(uri in listOf(track,album))for(target in listOf(true,false)){
            val calls=mutableListOf<String>()
            var state=!target
            val actual=syncSaved(uri,target){path,method->
                calls.add(method)
                assertTrue(path.startsWith(if(method=="GET")"/me/library/contains?uris=" else "/me/library?uris="))
                if(method!="GET") state=target
                decodeResponse("[$state]")
            }
            assertEquals(target,actual)
            assertEquals(listOf("GET",if(target)"PUT" else "DELETE","GET"),calls)
        }
    }
    @Test fun uncertainWritesReadBackNeverReplay(){
        var attempts=0
        val actual=syncSaved(track,true){_,method->
            if(method=="PUT"){attempts++;throw HttpError(502,null)}
            decodeResponse("[${attempts==1}]")
        }
        assertTrue(actual)
        assertEquals(1,attempts)
        assertTrue(syncSaved(track,true){_,verb->assertEquals("GET",verb);decodeResponse("[true]")})
        assertTrue(runCatching{libraryPath(track+"&foo=bar",false)}.isFailure)
    }
    @Test fun renderOnlySongsInTheCollection(){
        val rows=listOf(row,row.copy(title="B",uri=track.replace("ccc","aaa")),row.copy(uri=null))
        val groups=groupsOf(rows)
        assertEquals(2,groups.single().tracks.size)
        assertEquals("Night",groupsOf(rows,true).single().face.title)
        val before=Shelf(emptyList(),1,0)
        val added=before.withSaved(row,true)
        assertSame(added,added.withSaved(row,true))
        assertEquals(before,added.withSaved(row,false))
    }
}
