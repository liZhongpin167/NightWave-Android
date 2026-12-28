package io.github.lizhongpin167.nightwave.playback

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.SimpleCache
import java.util.TreeSet

// Media3 owns the index, open spans and eviction callbacks. Only remove the
// resources present at the start; do not keep chasing an active playback writer.
@OptIn(UnstableApi::class)
internal fun Cache.clearPlaybackResources(): Long {
    keys.toList().forEach { removeResource(it) }
    return cacheSpace
}

@OptIn(UnstableApi::class)
internal class PlaybackCacheEvictor(initialLimit: Long) : CacheEvictor {
    private val leastRecent = TreeSet(compareBy<CacheSpan> { it.lastTouchTimestamp }
        .thenBy { it.key }.thenBy { it.position })
    private var limit = initialLimit

    fun resize(cache: SimpleCache, bytes: Long) = synchronized(cache) {
        limit = bytes
        trim(cache)
    }

    override fun requiresCacheSpanTouches() = true
    override fun onCacheInitialized() = Unit
    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) {
        if (length >= 0) trim(cache, length)
    }
    override fun onSpanAdded(cache: Cache, span: CacheSpan) {
        leastRecent.add(span)
        trim(cache)
    }
    override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
        leastRecent.remove(span)
    }
    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) {
        leastRecent.remove(oldSpan)
        leastRecent.add(newSpan)
    }

    private fun trim(cache: Cache, incoming: Long = 0L) {
        val available = (limit - incoming).coerceAtLeast(0)
        while (leastRecent.isNotEmpty() && cache.cacheSpace > available) {
            val span = leastRecent.pollFirst() ?: break
            cache.removeSpan(span)
        }
    }
}
