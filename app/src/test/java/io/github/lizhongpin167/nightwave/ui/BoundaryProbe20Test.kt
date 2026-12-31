package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.sync.*
import io.github.lizhongpin167.nightwave.unified.QQPlaylist
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.coroutines.ContinuationInterceptor
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

// R2 audit A-F with KG20 pre-dispatch / identity / confirmed absence contracts.
// No Android services, device, accounts, provider HTTP clients, playback or credentials.
class BoundaryProbe20Test {
    @get:Rule val tmp = TemporaryFolder()
    private val source = Pick("s1",Recording("Test one","Composer","Test edition",120000))
    private val target = source.copy(key="t1")
    private val route = MigrationRouteKey(Platform.QQ,"q",Platform.KUGOU,"k")
    private inner class Fixture:MigrationBackend {
        var readCount=0
        var writes=0
        var failBeforeDispatch=false
        override fun accounts() = mapOf(Platform.QQ to MigrationAccount(Platform.QQ,"q",""), Platform.KUGOU to MigrationAccount(Platform.KUGOU,"k",""))
        override fun stillCurrent(account: MigrationAccount)=accounts()[account.platform]==account
        override suspend fun playlists(source:MigrationAccount,partial:()->Unit)=emptyList<QQPlaylist>()
        fun lane() = MigrationSession({true}, {listOf(source)}, {readCount++;emptyList()}, {_,_->
            listOf(MatchRow.checked(target) { dispatch ->
                if(failBeforeDispatch) throw IOException("fixture: membership GET failed before any POST")
                dispatch.begin()
                writes++
                LikeResult.ADDED
            })
        },Mutex(),intervalMs=0)
        override fun session(source:MigrationAccount,playlist:QQPlaylist?,target:MigrationAccount,unavailable:(Int)->Unit)=lane()
    }
    private suspend fun MigrationState.idle(){while(busy) yield()}
    @Test fun pauseWhileCreatingCheckpoint() = runBlocking {
        withTimeout(8000){
            val disk=MigrationJournal(tmp.root)
            val main=coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
            val pool=Executors.newSingleThreadExecutor()
            try {
                val state=MigrationState(this,Fixture(),ui=main,io=pool.asCoroutineDispatcher(),journal=disk)
                state.attach();state.idle();assertTrue(state.canRead)
                state.preview()
                // Join the IO write without letting the Main continuation consume its return yet.
                pool.submit {}.get(4, TimeUnit.SECONDS)
                assertNotNull(disk.inspect())
                state.cancel();state.idle()
                val paused=disk.inspect()!!.paused
                println("A: cancelled after start() fsync and before Main received it; paused="+paused)
                assertTrue("A: a user pause must survive a restart even during journal creation",paused)
            } finally {pool.shutdownNow()}
        }
    }
    @Test fun pausedWriteShouldNotReadCloudOnBoot() = runBlocking {
        withTimeout(8000) {
            val disk=MigrationJournal(tmp.root)
            val data=disk.start(route)
            disk.scanned(data,true,listOf(source),0); disk.scanned(data,false,emptyList(),0)
            disk.matched(data,listOf(MigrationRow(source,MigrationStatus.READY,target,target.key)))
            disk.prepared(data);disk.writing(data);disk.status(data,0,MigrationStatus.UNKNOWN);disk.pause(data,true)
            val api=Fixture()
            val main=coroutineContext[ContinuationInterceptor] as CoroutineDispatcher
            val state=MigrationState(this,api,ui=main,io=main,journal=disk)
            state.restoreOnce();state.idle()
            println("B: restore paused write; paused="+disk.inspect()!!.paused+" targetReads="+api.readCount+" writes="+api.writes)
            assertEquals(0,api.writes)
            assertEquals("B: no cloud reads until explicit resume",0,api.readCount)
        }
    }
    @Test fun noIntentForPreflightFailure()=runBlocking {
        val disk=MigrationJournal(tmp.root)
        val data=disk.start(route)
        val api=Fixture()
        val job=api.lane();job.checkpoint(disk,data)
        val plan=job.preview()
        assertEquals(1,plan.ready)
        api.failBeforeDispatch=true
        try{job.commitConfirmed(plan)} catch(_:MigrationUnconfirmed){} catch(_:IOException){}
        val after=checkNotNull(disk.inspect())
        val second=api.lane();second.checkpoint(disk,after)
        val restored=second.restorePlan()
        println("C: fixture GET failed before POST; status="+after.rows[0].status+" remaining="+restored.ready+" writes="+api.writes)
        assertEquals(0,api.writes)
        assertEquals("C: a known pre-dispatch failure should be eligible for review, not silently dropped",1,restored.ready)
    }
    @Test fun sameMidDifferentWriteKey() {
        val task=SyncTask(1,Platform.KUGOU,"k",source.song,Platform.QQ,"q",1)
        val rows=listOf("101:0","202:0").map{ MatchRow(target,it){error("not invoked")} }
        val out=task.resolveRows(rows)
        println("D: same MID, two numeric IDs; selected="+out.picked?.key+" state="+out.result+" writableAliases="+rows.map{it.writeKey}.distinct().size)
        assertNull("D: a conflicting write key should prevent automatic selection",out.picked)
    }
    @Test fun alreadyAbsentMustNotRestoreRedHeart()=runBlocking {
        val state=MutableStateFlow(mapOf("id" to LikeResult.PRESENT))
        val prior=checkNotNull(state.claimKgRemoval("id"))
        val result=removeChecked<String>({true},{null},{error("should not write")},{true},missing=LikeResult.ABSENT)
        state.finishKgRemoval("id",prior,result)
        println("E: negative lookup; result="+result+" heart="+state.value["id"])
        assertFalse("E: a confirmed negative lookup should not leave a red heart",kgIsLiked(state.value["id"]))
    }
    @Test fun ordinaryConfirmedMigrationDoesNotRepeat() = runBlocking {
        val disk=MigrationJournal(tmp.root)
        val data=disk.start(route)
        val api=Fixture()
        val task=api.lane()
        task.checkpoint(disk,data)
        task.commitConfirmed(task.preview())
        val second=api.lane()
        second.checkpoint(disk,disk.read()!!)
        assertEquals(0,second.restorePlan().ready)
        assertEquals(1,api.writes)
        println("F: control with a confirmed receipt; writes="+api.writes+" remaining=0")
    }
}
