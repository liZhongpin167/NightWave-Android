package io.github.lizhongpin167.nightwave.data

import java.io.InterruptedIOException
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Owned by the playback service, not the composable. Only the current item and the
 * fading-out renderer can own a draft. A seek/skip, error or release is not an EOF.
 * All events and offers arrive on the main thread.
 */
internal class TagPlayback<T : Any>(private val dispatch: (T) -> Unit) {
    private var current: String? = null
    private var played = false
    private var acceptLate = false
    private var waiting: T? = null
    private var fading: T? = null
    private var fadeId: String? = null
    @Volatile private var activeId: String? = null
    private val change = MutableStateFlow(0L)
    val session = change.asStateFlow()

    fun owns(id: String) = activeId == id
    fun accepts(id: String) = current == id && (owns(id) || acceptLate)

    fun select(id: String?, natural: Boolean, playing: Boolean, crossfade: Boolean = false) {
        val same = current != null && current == id
        val old = current
        val completed = waiting.takeIf { natural && !same && played }
        // Never edit a repeated recording between two passes.
        if (!same || !natural) waiting = null
        current = id
        activeId = id
        acceptLate = false
        played = playing
        change.value++
        if (crossfade) {
            fading = completed
            fadeId = old
        } else if (completed != null) dispatch(completed)
    }

    fun started(id: String?) {
        if (id == null) return
        if (id != current || !owns(id)) select(id, false, true)
        activeId = id
        played = true
        acceptLate = false
    }

    fun offer(id: String, draft: T) {
        if (!accepts(id)) return
        if (acceptLate) {
            acceptLate = false
            dispatch(draft)
        } else waiting = draft
    }

    fun seekToEnd(id: String?) {
        if (id == current) played = false
    }

    fun ended(id: String?) {
        if (id == null || id != current || activeId != id) return
        val completed = waiting.takeIf { played }
        acceptLate = played && completed == null
        activeId = null
        waiting = null
        played = false
        if (completed != null) dispatch(completed)
    }

    fun releaseFade(finished: Boolean) {
        val ready = fading.takeIf { finished && fadeId != current }
        fading = null
        fadeId = null
        if (ready != null) dispatch(ready)
    }

    fun clear() {
        releaseFade(false)
        select(null, false, false)
    }
}

// Media3 can still be closing a decoder, preloading, or opening a second handle.
// A lease may be released on a different loader thread. Only the final mutation
// and verification exclude new readers; copying and staging never block playback.
internal class TagFileGate {
    private val readers = mutableMapOf<String, Int>()
    private val writers = mutableMapOf<String, CountDownLatch>()

    fun read(key: String): AutoCloseable {
        while (true) {
            val latch = synchronized(this) {
                writers[key] ?: run {
                    readers[key] = (readers[key] ?: 0) + 1
                    return AutoCloseable {
                        synchronized(this) {
                            val count = readers.getValue(key)
                            if (count == 1) readers.remove(key) else readers[key] = count - 1
                        }
                    }
                }
            }
            try { latch.await() } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                throw InterruptedIOException("Playback interrupted")
            }
        }
    }

    @Synchronized fun reading(key: String) = key in readers

    @Synchronized fun tryWrite(key: String): AutoCloseable? {
        if (key in readers || key in writers) return null
        val latch = CountDownLatch(1)
        writers[key] = latch
        return AutoCloseable {
            synchronized(this) { writers.remove(key, latch) }
            latch.countDown()
        }
    }
}
