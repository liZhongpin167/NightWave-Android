package io.github.lizhongpin167.nightwave.orbit

import org.junit.Assert.*
import org.junit.Test

class ExplorationTest {
    private val id="0123456789abcdefghijkl"
    private val playlist="spotify:playlist:$id"
    private val album="spotify:album:$id"
    private val track="spotify:track:$id"
    private val artist="spotify:artist:$id"
    private val item=Row("Title","Artist",track,duration=240000,album="Record",albumUri=album)
    private val current=Now("device",item,true,1200)

    @Test fun offsetIsInTheOriginalListIncludingUnavailableAndDuplicateRows() {
        for(size in listOf(249,746)){
            val rows=List(size){if(it%13==0)item.copy(uri=null) else item}
            for(i in rows.indices){
                val plan=sourceStart(playlist,rows,i,false)
                if(rows[i].uri==null){assertNull(plan);continue}
                val body=decodeResponse(requireNotNull(plan).body())
                assertEquals(i,body.obj("offset")!!.get("position").asInt)
                assertEquals(playlist,body.str("context_uri"))
                assertFalse(body.has("uris"))
            }
        }
    }

    @Test fun customAndRandomPlayDoNotSendAContext(){
        val rows=listOf(item)
        assertNull(sourceStart(null,rows,0,false))
        assertNull(sourceStart(playlist,rows,0,true))
        assertNull(sourceStart(artist,rows,0,false))
        assertNull(sourceStart(album,rows,1,false))
        assertEquals(album,sourceStart(album,rows,0,false)?.uri)
    }

    @Test fun changedPlaylistIsRejectedBeforePlay(){
        val plan=SourceStart(playlist,57,track)
        val json="""{"offset":57,"items":[{"item":{"uri":"$track"}}]}"""
        plan.verify(decodeResponse(json))
        for(invalid in listOf(json.replace("57","56"),json.replace(track,"another"),
            json.replace(""""uri":""",""""is_playable":false,"uri":"""))){
            assertTrue(runCatching{plan.verify(decodeResponse(invalid))}.exceptionOrNull() is Moved)
        }
    }

    @Test fun latePlaybackIsNotTheSameThingAsQueueOwnership() {
        val old=current.copy(context=playlist)
        val receipt=StartReceipt("device",track,SourceStart(playlist,0,track),old)
        assertFalse(receipt.accepts(old))
        assertFalse(receipt.accepts(null))
        assertFalse(receipt.heard(old.copy(phone="another")))
        assertFalse(receipt.heard(old.copy(playing=false)))
        assertTrue(receipt.heard(current))
        assertFalse(receipt.accepts(current))
        assertFalse(receipt.accepts(old.copy(context=album)))
        assertTrue(receipt.accepts(old.copy(pos=4200)))
    }

    @Test fun sameTrackIsNotEnoughToConfirmSourceOrDevice(){
        val n=current.copy(context=album)
        val plan=SourceStart(album,0,track)
        assertTrue(startMatches(n,"device",track,plan))
        assertFalse(startMatches(n,"other",track,plan))
        assertFalse(startMatches(n,"device",track,null))
        assertFalse(startMatches(n.copy(context=playlist),"device",track,plan))
        assertFalse(startMatches(n.copy(playing=false),"device",track,plan))
    }

    @Test fun providerTakesOwnershipEvenOnTheSameSongAndDevice(){
        val custom=OrbitQueue(List(249){item}).observe(null,current)
        val provider=current.copy(context=playlist)
        assertFalse(custom.cursor(provider).valid)
        assertFalse(custom.needsRefill(provider))
        assertNull(custom.stepIndex(provider,true))
        assertTrue(custom.observe(current,provider).rows.isEmpty())
        assertTrue(custom.observe(current,current.copy(phone="second")).rows.isEmpty())
        assertTrue(runCatching{queueBody(current,provider,listOf(item),false,0)}.exceptionOrNull() is Moved)
    }

    @Test fun remotePlaybackAndSdkBothRetainSource(){
        val data=decodeResponse("""{"context":{"uri":"$playlist"},"device":{"id":"other"},"item":{"uri":"$track","album":{"uri":"$album"}}}""")
        val remote=now(data)!!
        assertEquals(playlist,remote.context)
        assertEquals(album,remote.row.albumUri)
        val sdk=localState("local","""{"uri":"$track","albumUri":"$album","context":"$playlist","paused":false,"duration":12345,"position":100}""")
        assertEquals(remote.context,sdk?.context)
        assertEquals(album,sdk?.row?.albumUri)
        assertNull(sourceRow(null,item,emptyList()))
        assertNull(sourceRow("spotify:ad:test",item,emptyList()))
        assertEquals("List",sourceRow(playlist,item,listOf(Row("List","",playlist)))?.title)
    }

    @Test fun timelineKeepsRepeatsAndDoesNotFollowNextUrl(){
        fun event(s:Int)="""{"track":{"uri":"$track","name":"A"},"played_at":"2025-01-01T12:00:$s.000Z","context":{"uri":"$album"}}"""
        val raw=decodeResponse("""{"items":[${event(11)},${event(42)}],"next":"https://invalid.example/"}""")
        val page=historyPage(raw,null)
        assertEquals(2,page.events.size)
        assertEquals(album,page.events.first().source)
        assertTrue(page.events.first().at>page.events.last().at)
        assertEquals(page.events.last().at.toEpochMilli(),page.before)
        assertTrue(historyPage(raw,page.before).events.isEmpty())
        assertNull(historyPage(raw,page.before).before)
        assertEquals(1,parseFeed(io.github.lizhongpin167.nightwave.ui.Block.HISTORY,raw).size)
    }

    @Test fun shareLinkIsParsedLocallyWithoutRetainingTrackingParameters(){
        for(type in listOf("track","album","artist","playlist")){
            val uri="spotify:$type:$id"
            assertEquals(uri,sharedMusic(uri))
            assertEquals(uri,sharedMusic("分享 https://open.spotify.com/intl-zh/$type/$id?si=discard"))
        }
        listOf("http://open.spotify.com/track/$id","https://open.spotify.com.example/track/$id",
            "https://open.spotify.com/track/"+id+"XYZ","https://open.spotify.com@other/track/$id",
            "spotify:episode:$id","https://example.com/?https://open.spotify.com/album/$id").forEach{assertNull(sharedMusic(it))}
    }

    @Test fun creditIdsSeparateNamesAndAlbums(){
        val a=item.copy(artistUris=listOf(artist))
        val b=item.copy(artistUris=listOf(artist.reversed()),albumUri=album.replace("0","1"))
        val c=b.copy(artistUris=listOf(artist.replace("0","1")))
        assertEquals(2,groupsOf(listOf(a,c),true).size)
        assertEquals(2,groupsOf(listOf(a,b)).size)
        assertEquals(artist,groupsOf(listOf(a),true).first().face.uri)
    }

    @Test fun appearancesAreNotStudioAlbums(){
        fun work(kind:String)=worksPage(decodeResponse("""{"items":[{"album_group":"$kind","album_type":"album","name":"A","uri":"$album"}]}"""),0)
        val merged=work("appears_on").append(work("compilation")).append(work("appears_on"))
        assertTrue(merged.albums.isEmpty())
        assertEquals(1,merged.features.size)
        assertEquals(1,merged.compilations.size)
    }

    @Test fun batchAndContainsRejectMixedOrAmbiguousResults(){
        assertTrue(batchPath("artist",listOf(artist)).contains("/artists?ids="))
        assertTrue(batchPath("track",listOf(track)).contains("/tracks?ids="))
        assertTrue(runCatching{batchPath("album",List(21){album})}.isFailure)
        assertTrue(runCatching{batchPath("artist",listOf(album))}.isFailure)
        assertTrue(runCatching{containsPath(List(41){track})}.isFailure)
        val ids=listOf(track,album)
        assertEquals(mapOf(track to true,album to false),memberships(ids,decodeResponse("[true,false]")))
        assertTrue(runCatching{memberships(ids,decodeResponse("[true]"))}.isFailure)
        assertTrue(runCatching{memberships(ids,decodeResponse("[true,null]"))}.isFailure)
    }

    @Test fun saveAndRemovePlaylistAreVerifiedNotPlaylistEdits(){
        for(want in listOf(true,false)){
            val methods=mutableListOf<String>()
            var current = !want
            val result=syncSaved(playlist,want){url,verb->
                assertTrue(url.startsWith("/me/library"))
                methods.add(verb)
                if(verb!="GET")current=want
                decodeResponse("[$current]")
            }
            assertEquals(want,result)
            assertEquals(listOf("GET",if(want)"PUT" else "DELETE","GET"),methods)
        }
    }
}
