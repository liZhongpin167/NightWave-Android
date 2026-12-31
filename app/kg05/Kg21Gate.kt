package com.musicone.source.kugou

import com.musicone.source.sdk.SourceOperationException

/** Local to a single source instance. Never retries or marks an account signed out.
 * A successful explicit profile check or a new login starts a new request epoch. */
class Kg21Gate {
    private var epoch = 0L
    private val state = kotlinx.coroutines.flow.MutableStateFlow(false)
    val required: kotlinx.coroutines.flow.StateFlow<Boolean> get() = state
    private var blocked: Boolean
        get() = state.value
        set(value) { state.value = value }

    @Synchronized fun enter(): Long {
        if (blocked) throw SourceOperationException(Kg20Session.PENDING, "Check account first", false)
        return epoch
    }

    @Synchronized fun refuse(ticket: Long): Boolean {
        if (ticket != epoch || blocked) return false
        blocked = true
        return true
    }

    @Synchronized fun confirmed() {
        epoch++
        blocked = false
    }

    @Synchronized fun paused(): Boolean = blocked
}
