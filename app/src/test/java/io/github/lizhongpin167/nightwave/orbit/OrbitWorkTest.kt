package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.JsonParser
import io.github.lizhongpin167.nightwave.ui.QueueOwner
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class OrbitWorkTest {
    @Test fun pauseWhileSavingAndRefreshing() = runBlocking {
        val work = OrbitWork()
        val pending = CompletableDeferred<Unit>()
        val task = launch(start = CoroutineStart.UNDISPATCHED) {
            assertTrue(work.acquire(Lane.SAVE))
            try { pending.await() } finally { work.finish(Lane.SAVE) }
        }
        assertTrue(work.acquire(Lane.FOLLOW))
        assertTrue(work.acquire(Lane.BROWSE))
        assertTrue(work.acquire(Lane.DEVICES))
        assertFalse(work.playing)
        assertTrue(work.acquire(Lane.PAUSE))
        assertFalse(work.acquire(Lane.PAUSE))
        assertTrue(task.isActive)
        work.finish(Lane.PAUSE)
        assertTrue(work.acquire(Lane.PLAYBACK))
        assertFalse(work.acquire(Lane.TRANSFER))
        pending.complete(Unit)
        task.join()
        assertFalse(Lane.SAVE in work)
        assertTrue(work.playing)
    }

    @Test fun deviceTransferDoesNotOverlapASecondTransferOrStart() {
        val work = OrbitWork()
        assertTrue(work.acquire(Lane.TRANSFER))
        assertFalse(work.acquire(Lane.TRANSFER))
        assertFalse(work.acquire(Lane.PLAYBACK))
        assertFalse(work.acquire(Lane.DEVICES))
        assertTrue(work.acquire(Lane.PAUSE))
        work.finish(Lane.TRANSFER)
        assertTrue(work.playing)
        work.finish(Lane.PAUSE)
        assertFalse(work.any)
    }

    private val n = Now("desk", Row("song", "", "spotify:track:1234567890123456789012", duration = 90000), true, 5000)
    private fun live() = JsonParser.parseString("""{"device":{"id":"desk","is_active":true,
        "is_private_session":false,"is_restricted":false},"progress_ms":5000,
        "actions":{"disallows":{"skipping_next":true,"seeking":true}}}""").asJsonObject

    @Test fun sameRemotePermissionsApplyToEveryPlayer() {
        val data = live()
        val remote = previewState(n,"Desktop",data)
        assertEquals(QueueOwner.REMOTE_DEVICE, remote.queueOwner)
        assertEquals("desk",remote.device?.id)
        assertTrue(remote.capabilities.canToggle)
        assertFalse(remote.capabilities.canSeek)
        assertFalse(remote.capabilities.canNext)
        assertFalse(remote.capabilities.canChangeMode)
        data.obj("device")!!.addProperty("is_restricted",true)
        assertFalse(previewState(n,"Desktop",data).capabilities.canToggle)
    }

    @Test fun modeRequiresLiveRendererAndPermissions() {
        val data=live()
        data.addProperty("shuffle_state",false)
        data.addProperty("repeat_state","off")
        assertTrue(previewState(n,"Desk",data).capabilities.canChangeMode)
        assertFalse(remoteAllowed(data,"elsewhere","mode"))
        data.obj("actions")!!.obj("disallows")!!.addProperty("toggling_repeat_track",true)
        assertFalse(previewState(n,"Desk",data).capabilities.canChangeMode)
    }

    @Test fun quotaCooldownSurvivesReopeningAndDoesNotSilenceConnect() {
        val store=mutableMapOf<String,Long>()
        fun open()=SpotifyCooldown({store[it] ?: 0L},{key,time->store[key]=time})
        assertTrue(quotaExceeded("""{"error":{"reason":"QUOTA_EXCEEDED"}}"""))
        assertFalse(quotaExceeded("invalid"))
        val limited=HttpError(429,61542,true)
        open().record("/me/tracks?offset=50",limited,0)
        open().check("/me/player/devices",100)
        open().check("/me/player",100)
        val denied=runCatching {open().check("/me/tracks?limit=10",1000)}.exceptionOrNull() as HttpError
        assertEquals(61541,denied.retry)
        assertNull(verificationDelay(0,Result.failure(HttpError(429,1,true))))
        open().record("/me/player/queue",HttpError(429,30),1000)
        assertTrue(runCatching {open().check("/me/player/devices",30999)}.isFailure)
        open().check("/me/player/devices",31000)
        assertTrue(runCatching {open().check("/me/tracks",31000)}.isFailure)
        open().check("/me/tracks",61542000)
        assertEquals(setOf("library","all"),store.keys)
    }

    @Test fun uncertainWindowCannotOverwriteAnotherContext() {
        val data = live()
        assertTrue(validWindow(data,n,5900))
        assertFalse(validWindow(data,n,40000))
        assertFalse(validWindow(data,n.copy(phone="other"),5000))
        data.add("context",JsonParser.parseString("""{"uri":"spotify:playlist:another"}"""))
        assertFalse(validWindow(data,n,5000))
        data.remove("context")
        data.remove("progress_ms")
        assertFalse(validWindow(data,n,0))
    }
}
