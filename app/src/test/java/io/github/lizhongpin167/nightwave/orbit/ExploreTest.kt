package io.github.lizhongpin167.nightwave.orbit

import org.junit.Assert.*
import org.junit.Test

class ExploreTest {
    @Test fun savedSongsHaveTheirOwnHeading() {
        assertEquals("我的收藏", searchHeading(catalog = false))
        assertEquals("搜索", searchHeading(catalog = true))
    }

    @Test fun artistReadSharesOneRetryBudgetWithHttpErrors() {
        val path="/artists/$id/albums"
        for (e in listOf(java.net.SocketTimeoutException(), java.net.SocketException(),
            java.io.EOFException(), HttpError(503,null))) {
            assertTrue(shouldRetryRead("GET",path,false,e))
            assertFalse(shouldRetryRead("GET",path,true,e))
            assertFalse(shouldRetryRead("PUT",path,false,e))
        }
        assertFalse(shouldRetryRead("GET","/me/player",false,java.net.SocketTimeoutException()))
        assertTrue(shouldRetryRead("GET","/me/player",false,HttpError(502,null)))
    }
    @Test fun rejectedReadsDoNotTriggerTransientRetries() {
        for (e in listOf(HttpError(429,30),HttpError(403,null),Expired(),java.net.UnknownHostException())) {
            assertFalse(shouldRetryRead("GET","/artists/$id",false,e))
        }
    }

    private val id="X".repeat(22)
    private val artist="""{"name":"波","uri":"spotify:artist:$id"}"""
    private val song="""{"name":"灯塔","artists":[$artist],"duration_ms":61000,"uri":"spotify:track:$id"}"""
    private val album=Row("岛","波","spotify:album:$id")
    private val current=Now("one",Row("灯塔","波","spotify:track:$id"),true,1234)

    @Test fun manualWrapDoesNotChangeRepeat() {
        val q=OrbitQueue(listOf(current.row,current.row.copy(uri=null),current.row.copy(uri="last")))
        val end=current.copy(row=q.rows.last())
        assertEquals(0,q.at(1).stepIndex(end,true))
        assertEquals("off",end.repeat)
        assertEquals(1,q.stepIndex(current,true))
        assertNull(q.stepIndex(current,false))
        assertNull(q.at(1).stepIndex(end.copy(shuffle=true),true))
        assertNull(q.stepIndex(current.copy(row=album),true))
        assertEquals(0,OrbitQueue(listOf(current.row)).stepIndex(current,true))
    }
    @Test fun searchUsesOfficialBounds() {
        val url=searchPath("a & b",SearchGroup.ALL,990)
        assertTrue(url.contains("q=a%20%26%20b"))
        assertTrue(url.contains("best_match=true"))
        assertTrue(url.contains("limit=10"))
        assertFalse(searchPath("a",SearchGroup.SONG,0).contains("best_match"))
        assertTrue(runCatching{searchPath("abc",SearchGroup.ALL,1000)}.isFailure)
    }
    @Test fun resultsSkipNullAndNeverInventABestMatch() {
        val data=decodeResponse("""{"artists":{"items":[null,$artist],"next":"more"},"tracks":{"items":[$song,$song]},"playlists":{"items":[null]}}""")
        val page=parseHits(data,SearchGroup.ALL,0)
        assertNull(page.best)
        assertTrue(page.more)
        assertFalse(parseHits(data,SearchGroup.ALL,990).more)
        assertEquals(1,page.append(page).groups.getValue(SearchGroup.SONG).size)
        assertEquals("波",page.groups.getValue(SearchGroup.ARTIST).single().title)
        assertTrue(page.groups.getValue(SearchGroup.LIST).isEmpty())
        assertEquals("灯塔",parseHits(decodeResponse("""{"best_match":{"items":[$song]}}"""),SearchGroup.ALL,0).best?.title)
    }
    @Test fun mergingFirstResultsKeepsBestMatch() {
        val first=parseHits(decodeResponse("""{"best_match":{"items":[$artist]}}"""),SearchGroup.ALL,0)
        val empty=Hits(null,emptyMap(),false)
        assertEquals("波",empty.append(first).append(empty).best?.title)
    }
    @Test fun historyIsBoundedAndCaseInsensitive(){
        var items=emptyList<String>()
        repeat(20){items=rememberTerm(items,"Song $it")}
        assertEquals(12,items.size)
        val second=rememberTerm(items," song 15 ")
        assertEquals("song 15",second.first())
        assertFalse("Song 15" in second)
        assertEquals(second,rememberTerm(second,"  "))
    }
    @Test fun releaseUsesEmbeddedFirstPageAndCountsUnavailableTracks(){
        val paths=mutableListOf<String>()
        val result=readRelease(album){path->
            paths+=path
            if(paths.size==1)decodeResponse("""{"artists":[$artist],"release_date":"2026-02","tracks":{"offset":0,"total":2,"next":"https://invalid","items":[$song]}}""")
            else decodeResponse("""{"offset":1,"total":2,"items":[{"disc_number":2,"duration_ms":30000,"is_playable":false}]}""")
        }
        assertEquals(2,paths.size)
        assertTrue(paths.last().startsWith("/albums/$id/tracks?"))
        assertEquals("2026-02",result.date)
        assertEquals(listOf(1,2),result.discs)
        assertEquals(91000L,result.duration)
        assertNull(result.rows.last().uri)
        assertEquals(2,result.total)
    }
    @Test fun discographyPagingAndDistinction(){
        val page=worksPage(decodeResponse("""{"items":[{"album_group":"single","name":"A","uri":"spotify:album:$id"},{"album_type":"album","name":"B","uri":"spotify:album:$id"}],"next":"more"}"""),10)
        assertEquals("A",page.singles.single().title)
        assertEquals("B",page.albums.single().title)
        assertEquals(12,page.next)
    }
    @Test fun artistMatchesWholeCreditsOnly(){
        val songs=listOf("abc","ABC / B","ABCD","D / AB").map{Row("",it,null)}
        assertEquals(songs.take(2),savedBy(songs,"abc"))
        val sameName=songs.first().copy(artistUris=listOf("other"))
        assertTrue(savedBy(listOf(sameName),"abc","original").isEmpty())
        assertTrue(libraryPath("spotify:artist:$id",true).contains("artist%3A"))
        assertTrue(libraryPath("spotify:playlist:$id",true).contains("playlist%3A"))
    }
}