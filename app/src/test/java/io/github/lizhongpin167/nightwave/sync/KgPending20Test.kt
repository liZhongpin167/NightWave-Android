package io.github.lizhongpin167.nightwave.sync

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class KgPending20Test {
    private val state = MutableStateFlow(mapOf("other" to LikeResult.PRESENT))
    private var owner: String? = "k"
    private var throwing = false
    private val pending = KgPending(state) { if (throwing) throw IOException() else owner }
    private val lane = Mutex()
    private val reports = mutableListOf<LikeResult>()

    private fun CoroutineScope.act(removing: Boolean = false, action: suspend (() -> Boolean) -> LikeResult) =
        pending.submit(this, lane, "key", "k", removing, action) { result, current ->
            if (current()) reports.add(result)
        }

    @Test fun ownerLossExceptionOrSwitchCannotLeakRunningOrPublish() = runBlocking {
        for (next in listOf(null, "other", "throws")) {
            owner = "k"
            throwing = false
            checkNotNull(act { allowed ->
                assertTrue(allowed())
                if (next == "throws") throwing = true else owner = next
                assertFalse(allowed())
                LikeResult.ADDED
            }).join()
            assertEquals(mapOf("other" to LikeResult.PRESENT), state.value)
            assertTrue(reports.isEmpty())
        }
        throwing = false
        owner = "k"
        checkNotNull(act { LikeResult.ADDED }).join()
        assertEquals(listOf(LikeResult.ADDED), reports)
        assertEquals(LikeResult.ADDED, state.value["key"])
    }

    @Test fun sameOwnerReloginReusesKeyButNotTheTicket() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val old = checkNotNull(act { allowed ->
            entered.complete(Unit)
            release.await()
            assertFalse(allowed())
            LikeResult.ADDED
        })
        entered.await()
        assertNull(act { error("duplicate tap") })
        pending.clear()
        val newer = checkNotNull(act { allowed ->
            assertTrue(allowed())
            assertEquals(LikeResult.RUNNING, state.value["key"])
            LikeResult.PRESENT
        })
        release.complete(Unit)
        joinAll(old, newer)
        assertEquals(listOf(LikeResult.PRESENT), reports)
        assertEquals(LikeResult.PRESENT, state.value["key"])
    }

    @Test fun lateRemovalCannotClearOrRelightAnotherAccountsState() = runBlocking {
        state.value = mapOf("key" to LikeResult.PRESENT)
        checkNotNull(act(removing = true) {
            owner = null
            throw IOException("expired during lookup")
        }).join()
        assertFalse(state.value.containsKey("key"))
        assertTrue(reports.isEmpty())
        assertNull(act { error("stale owner") })
    }

    @Test fun cancelledLaneWaitAndAlreadyCancelledScopeReleaseTheirTickets() = runBlocking {
        lane.lock()
        try {
            val job = checkNotNull(act { error("blocked lane") })
            yield()
            job.cancelAndJoin()
            assertNotEquals(LikeResult.RUNNING, state.value["key"])
            val cancelled = CoroutineScope(coroutineContext + Job().apply { cancel() })
            checkNotNull(cancelled.act { error("cannot start") }).join()
            assertNotEquals(LikeResult.RUNNING, state.value["key"])
            assertTrue(reports.isEmpty())
        } finally { lane.unlock() }
    }

    @Test fun exceptionDoesNotBlockRetryAndFailureToRemoveKeepsConfirmedHeart() = runBlocking {
        checkNotNull(act { throw IOException() }).join()
        assertEquals(LikeResult.FAILED, state.value["key"])
        checkNotNull(act { LikeResult.ADDED }).join()
        checkNotNull(act(removing = true) { throw IOException() }).join()
        assertEquals(LikeResult.ADDED, state.value["key"])
        assertEquals(listOf(LikeResult.FAILED, LikeResult.ADDED, LikeResult.FAILED), reports)
    }

    @Test fun accountChangeBeforeToastSuppressesOldUi() = runBlocking {
        checkNotNull(pending.submit(this, lane, "key", "k", false, { LikeResult.ADDED }) { _, current ->
            assertTrue(current())
            owner = "other"
            assertFalse(current())
        }).join()
        assertNotEquals(LikeResult.RUNNING, state.value["key"])
    }

    @Test fun anotherResultCannotBeOverwrittenByLateCompletion() = runBlocking {
        checkNotNull(act {
            state.value = state.value + ("key" to LikeResult.ABSENT)
            LikeResult.ADDED
        }).join()
        assertEquals(LikeResult.ABSENT, state.value["key"])
        assertTrue(reports.isEmpty())
    }
}
