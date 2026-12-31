package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.kugou.Kg19Directory
import com.musicone.source.kugou.NightWaveAccount
import com.musicone.source.sdk.*
import io.github.lizhongpin167.nightwave.sync.kgInventory
import io.github.lizhongpin167.nightwave.sync.kgWriteIdentity
import java.util.WeakHashMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

// Display only. Never consult this index to decide whether to add or remove a track.
// Unlike isTrackFavorite(), neither of these SDK reads announces a library change.
private val displayIndexes = WeakHashMap<NightWaveAccount, KgDisplayLikes>()

internal fun NightWaveAccount.invalidateDisplayLikes() {
    synchronized(displayIndexes) { displayIndexes[this] }?.invalidate()
}

internal suspend fun NightWaveAccount.likedForDisplay(song: SourceTrackDetails): Boolean {
    check(!Kg19Directory.diagnostics) { "Directory-only diagnostic" }
    val index = synchronized(displayIndexes) { displayIndexes.getOrPut(this) { KgDisplayLikes() } }
    return index.contains(song, this::current, {
        // Reuse the SDK's 30 s validated directory window and its in-flight request.
        shelfSnapshot(false).getValue(SourceLibrarySection.FAVORITE_TRACKS).getOrThrow().single()
    }, this::tracks)
}

internal class KgDisplayLikes {
    private data class Key(val owner: String, val revision: Long, val playlist: String,
                           val version: Long, val count: Int)
    private data class Index(val key: Key, val members: Set<String>)
    private val build = Mutex()
    private var index: Index? = null
    @Volatile private var generation = 0L

    @Synchronized fun invalidate() {
        generation++
        index = null
    }

    suspend fun contains(song: SourceTrackDetails, session: () -> SourceAccountState,
                         directory: suspend () -> SourceCollection,
                         tracks: suspend (SourceCollection, String?) -> SourcePage<SourceTrackDetails>): Boolean {
        val owner = requireNotNull(song.track.identity.accountId)
        require(owner.isNotBlank() && song.track.identity.sourceId == "com.musicone.source.kugou")
        val aliases = requireNotNull(song.kgWriteIdentity()).aliases
        val request = generation
        val revision = session().also { check(checkKgSession(owner, it) == KgSessionCheck.CURRENT) }.revision
        fun valid(): Boolean {
            val active = session()
            return request == generation && active.revision == revision &&
                checkKgSession(owner, active) == KgSessionCheck.CURRENT
        }
        val item = directory()
        check(valid() && item.accountFavorites && item.identity.accountId == owner &&
            item.identity.sourceId == song.track.identity.sourceId && item.stableId.startsWith("kugou-cloudlist:"))
        val count = requireNotNull(item.count).also { require(it >= 0) }
        val raw = JSONObject(item.payload.encoded)
        // A missing list_ver must never turn a same-count edit into a cache hit.
        val version = raw.optString("list_ver").toLongOrNull() ?: 0L
        val key = Key(owner, revision, item.stableId, version, count)
        val reusable = version > 0 && raw.optString("count").toLongOrNull() == count.toLong()
        return build.withLock {
            check(valid())
            val existing = synchronized(this) { index?.takeIf { reusable && it.key == key } }
            val members = existing?.members ?: checkNotNull(kgInventory(owner, count, ::valid) { cursor ->
                tracks(item, cursor)
            })
            currentCoroutineContext().ensureActive()
            check(valid())
            synchronized(this) {
                check(generation == request)
                if (existing == null) index = if (reusable) Index(key, members) else null
                aliases.any { it in members }
            }
        }
    }
}
