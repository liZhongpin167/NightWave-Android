package io.github.lizhongpin167.nightwave.orbit

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder

class SyncPolicyTest {
    @get:Rule val folder=TemporaryFolder()
    private fun row(i:Int)=Row("row"+i,"","spotify:track:"+i,addedAt="date"+i)
    private fun page(rows:List<Row>,offset:Int):Page {
        val end=minOf(rows.size,offset+LIMIT)
        return Page(rows.subList(offset,end),offset,rows.size,end.takeIf{ it<rows.size })
    }
    @Test fun playlistReopenAndRevalidate() { runBlocking {
        val dir=folder.newFolder()
        val key="playlist_"+"a1".repeat(11)
        var now=100L
        var revision="v1"
        var checks=0
        var calls=0
        var limited=false
        val rows=List(249,::row).toMutableList()
        rows[18]=rows[1]
        rows[30]=rows[30].copy(uri=null)
        suspend fun open():PlaylistRead {
            val disk=ShelfCache(dir){"user"}
            return syncPlaylist(disk.read(key,"user",now),now,null,{
                checks++
                if(limited) throw HttpError(429,123)
                revision
            },{collectPages { calls++;page(rows,it) }},{s,v->
                assertTrue(disk.put(key,CachedShelf("user",now,s,snapshot=v)))
            })
        }
        repeat(10){assertEquals(rows,open().shelf.rows)}
        assertEquals(5,calls);assertEquals(2,checks)
        now+=RECENT_MS
        open()
        assertEquals(5,calls);assertEquals(3,checks)
        revision="v2"
        rows.reverse()
        now+=RECENT_MS
        assertEquals(rows,open().shelf.rows)
        assertEquals(10,calls)
        now+=RECENT_MS
        limited=true
        assertTrue(open().fallback)
        assertNull(ShelfCache(dir){"user"}.read(key,"other",now))
        assertFalse(HttpError(403,null).canUseSnapshot())
        assertFalse(Expired().canUseSnapshot())
        now+=MAX_AGE_MS
        assertTrue(runCatching { open() }.exceptionOrNull() is HttpError)
    } }
    @Test fun noMixedRevision() { runBlocking {
        var written=false
        val result=runCatching {
            var version=0
            syncPlaylist(null,10,null,{"v"+(++version)},{Shelf(List(100,::row),2,100)},{_,_->written=true})
        }
        assertTrue(result.exceptionOrNull() is Incomplete)
        assertFalse(written)
    } }
    @Test fun librarySnapshotCanSkipOrInvalidateRecentDetail() { runBlocking {
        val data=Shelf(listOf(row(1)),1,1)
        val old=CachedShelf("u",1,data,snapshot="A")
        var saved:String?=null
        syncPlaylist(old,RECENT_MS+10,"A",{error("already checked")},{error("no pages")},{_,v->saved=v})
        assertEquals("A",saved)
        syncPlaylist(old,2,"B",{"C"},{data},{_,v->saved=v})
        assertEquals("C",saved)
    } }
    @Test fun favouriteCountsAndFullDeadline() {
        val rows=List(746,::row).toMutableList()
        var previous:CachedShelf?=null
        fun sync(now:Long,expected:Int){
            var calls=0
            val (s,at)=syncFavourites(previous,now){calls++;page(rows,it)}
            assertEquals(expected,calls)
            assertEquals(rows,s.rows)
            previous=CachedShelf("user",now,s,lastFull=at)
        }
        sync(100,15)
        sync(100+FRESH_MS,1)
        rows.addAll(0,listOf(row(900),row(901)))
        sync(100+2*FRESH_MS,1)
        sync(100+FULL_SYNC_MS,15)
        rows.removeAt(670)
        sync(200+FULL_SYNC_MS,15)
        rows[13]=row(777)
        sync(300+FULL_SYNC_MS,15)
        rows[12]=rows[12].copy(addedAt=null)
        sync(400+FULL_SYNC_MS,15)
    }
    @Test fun oneReadTwoWaiters() { runBlocking {
        val reads=SharedReads<Int>()
        val gate=CompletableDeferred<Unit>()
        var calls=0
        suspend fun read()=reads.get("key"){ calls++;gate.await();42 }
        val first=async(start=CoroutineStart.UNDISPATCHED){read()}
        val second=async(start=CoroutineStart.UNDISPATCHED){read()}
        first.cancelAndJoin()
        gate.complete(Unit)
        assertEquals(42,second.await())
        assertEquals(1,calls)
        read()
        assertEquals(2,calls)
    } }
    @Test fun halfHourNoTrackChanges(){
        fun count(view:PollView):Int {
            var t=1L
            var polls=0
            while(t<1800001) { polls++; t+=nextPoll(view,t,t,null).also { assertTrue(it>0) } }
            return polls
        }
        assertEquals(150,count(PollView.PLAYER))
        assertEquals(60,count(PollView.HOME))
        assertEquals(40,count(PollView.BROWSE))
        assertEquals(30,count(PollView.PAUSED))
        assertEquals(15,count(PollView.EMPTY))
        assertEquals(0L,nextPoll(PollView.PLAYER,1,40001,null))
        assertEquals(4200L,nextPoll(PollView.HOME,1,1,1000))
        assertEquals(10800L,nextPoll(PollView.HOME,1,1,10001))
    }
    @Test fun retryHeaderFormats() {
        assertEquals(65,retrySeconds(" 65 "))
        assertEquals(60,retrySeconds("Thu, 1 Jan 1970 00:01:00 GMT",1))
        assertEquals(1,retrySeconds("0"))
        assertNull(retrySeconds(null))
        assertNull(retrySeconds("bad header"))
    }
    @Test fun cooldownSurvivesRestart(){
        val deadlines=mutableMapOf<String,Long>()
        fun fresh()=SpotifyCooldown({deadlines[it]?:0L},{key,value->deadlines[key]=value})
        fresh().record("/me/tracks",HttpError(429,60,true),1)
        fresh().check("/me/player",1000)
        val e=runCatching {fresh().check("/me/tracks",1001)}.exceptionOrNull() as HttpError
        assertTrue(e.quota)
        assertEquals(59,e.retry)
        fresh().check("/me/tracks",60001)
        fresh().record("/search",HttpError(429,120),60001)
        assertTrue(runCatching {fresh().check("/me/player",180000)}.exceptionOrNull() is HttpError)
        fresh().check("/me/player",180001)
    }
}
