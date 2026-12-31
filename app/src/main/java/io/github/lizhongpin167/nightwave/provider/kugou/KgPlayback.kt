package io.github.lizhongpin167.nightwave.provider.kugou

import android.content.Context
import com.musicone.source.kugou.NightWaveAccount
import com.musicone.source.sdk.*
import io.github.lizhongpin167.nightwave.data.Track
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient

private const val SOURCE = "com.musicone.source.kugou"
private val hashPattern = Regex("[a-fA-F0-9]{32}")

internal fun KgItem.details(owner: String): SourceTrackDetails? {
    val key = hash?.takeIf(hashPattern::matches) ?: return null
    val fields = mapOf("catalogId" to catalogId, "mediaId" to albumId,
        "qualityIds" to """{"STANDARD":"$key"}""")
    return SourceTrackDetails(SourceTrack(TrackIdentity(SOURCE, owner, key), title,
        listOf(artist), artwork, fields), "kugou-$key", album, duration * 1000L,
        access = TrackAccessInfo(if (vip) TrackAccessBadge.MEMBERSHIP else null))
}

internal val SourceTrackDetails.albumId: String
    get() = albumRef?.kgId() ?: track.opaqueData["mediaId"].orEmpty().takeIf { it.toLongOrNull()?.let { n -> n > 0 } == true }.orEmpty()
internal val SourceTrackDetails.coverUrl: String
    get() = kgCover(artwork.url).ifBlank { kgCover(track.artworkUrl) }

internal data class KgQueue(val owner: String, val rows: List<Track>,
    val items: Map<String, SourceTrackDetails>, val start: Int)

internal fun kgRecent(owner: String, local: List<SourceTrackDetails>, cloud: List<SourceTrackDetails>) =
    (local.asSequence() + cloud.asSequence()).filter { it.track.identity.accountId == owner }
        .distinctBy { it.track.identity.remoteId }.toList()

internal fun kgQueue(owner: String, songs: List<SourceTrackDetails?>, index: Int): KgQueue? {
    if (owner.isBlank() || index !in songs.indices) return null
    // A new opaque namespace prevents stale player callbacks from referring to a new account.
    val source = "kugou:" + UUID.randomUUID()
    val items = mutableMapOf<String, SourceTrackDetails>()
    var start = -1
    val rows = songs.mapIndexedNotNull { i, song ->
        val identity = song?.track?.identity ?: return@mapIndexedNotNull null
        if (identity.sourceId != SOURCE || identity.accountId != owner || !song.access.playable ||
            !hashPattern.matches(identity.remoteId)) return@mapIndexedNotNull null
        if (i == index) start = items.size
        val id = "$source:$i"
        items[id] = song
        Track(id = id, sourceId = source, path = "", title = song.track.title,
            artist = song.artistsText, album = song.album, duration = song.durationMs, cover = song.coverUrl)
    }
    if (start < 0) return null // Never silently substitute the next song.
    return KgQueue(owner, rows, items, start)
}

internal fun kgResourceProblem(resource: SourcePlaybackResource, owner: String): KgProblem? {
    if (owner.isBlank() || resource.accountId != owner) return KgProblem.OWNER
    if (resource.verificationPending) return KgProblem.PENDING
    if (resource.inlineManifest != null || resource.segments.isNotEmpty()) return KgProblem.FORMAT
    return kgAddressProblem(resource.address.url)
}

internal fun kgStreamAllowed(resource: SourcePlaybackResource, owner: String) =
    kgResourceProblem(resource, owner) == null

internal class KgPlayback(context: Context) {
    val account by lazy { NightWaveAccount(context.applicationContext) }
    val shelves by lazy {
        val home = context.applicationContext.noBackupFilesDir
        KgShelfCache(home.resolve("kg-shelves-v1"), home.resolve("nw_kg05/collection-directory-v1"))
    }
    val client by lazy { OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build() }
    private val queue = MutableStateFlow<KgQueue?>(null)
    private val store by lazy { KgQueueStore(context.applicationContext.noBackupFilesDir.resolve("kg-queue-v1.json")) }
    private var write: Job? = null
    var selectionRevision = 0L
        private set
    val rows = queue.map { it?.rows.orEmpty() }
    @Volatile var lastError: Pair<String, String>? = null
    val previews = MutableStateFlow<Set<String>>(emptySet())
    private val texts = android.util.LruCache<String, KgText>(48)
    fun details(id: String) = queue.value?.items?.get(id)

    suspend fun lyrics(id: String): KgText = withContext(Dispatchers.IO) {
        val current = requireNotNull(queue.value)
        val song = current.items.getValue(id)
        check(owner() == current.owner)
        val value = lyricsFor(song, current.owner)
        check(contains(id) && owner() == current.owner)
        value
    }

    // Lookup by an authenticated catalog hit without selecting, queuing, or resolving its audio.
    suspend fun lyricsFor(song: SourceTrackDetails, expectedOwner: String): KgText = withContext(Dispatchers.IO) {
        val identity = song.track.identity
        check(identity.sourceId == SOURCE && identity.accountId == expectedOwner && owner() == expectedOwner)
        val key = kgSongKey(song)
        val value = texts.get(key) ?: kgLyrics(song.lyrics).takeIf {
            it.lines.isNotEmpty() || it.plain.isNotBlank()
        } ?: kgLyrics(account.lyrics(song))
        ensureActive()
        check(owner() == expectedOwner)
        if (value.lines.isNotEmpty() || value.plain.isNotBlank()) texts.put(key, value)
        value
    }

    private val art = android.util.LruCache<String, String>(256)
    private val slots = Semaphore(2)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pending: Job? = null

    // Only the service knows the real Media3 order (including insertions, moves
    // and removals). The cursor is stored separately, so skipping is O(1).
    fun checkpoint(token: String, timeline: List<String>) {
        write?.cancel()
        val snapshot = queue.value ?: return
        write = scope.launch { store.save(token, snapshot, timeline) { isActive } }
    }

    fun forgetCheckpoint() {
        write?.cancel()
        write = scope.launch { store.forget { isActive } }
    }

    fun readCheckpoint(token: String, index: Int, key: String?): KgQueue? =
        owner()?.let { store.load(token, it, index, key) }

    // Main thread: a logout, replacement or even select-then-clear while the
    // snapshot was being parsed must win over an in-flight cold start.
    fun restore(snapshot: KgQueue, revision: Long): KgQueue? {
        if (revision != selectionRevision || owner() != snapshot.owner) return null
        return install(snapshot)
    }

    fun owner() = account.current().takeIf { it.status == SourceSessionStatus.AUTHENTICATED }?.account?.id
    private val preferences = android.util.LruCache<String, String>(96)
    private val tickets = android.util.LruCache<Pair<String, String?>, KgTicket>(96)
    val reports = MutableStateFlow<Map<String, KgReport>>(emptyMap())
    val selected = MutableStateFlow<Map<String, String>>(emptyMap())

    fun choose(id: String, tier: String?): Boolean {
        val song = queue.value?.items?.get(id) ?: return false
        if (tier != null && tier !in kgTiers) return false
        val key = kgSongKey(song)
        if (tier == null) preferences.remove(key) else preferences.put(key, tier)
        selected.update { if (tier == null) it - id else it + (id to tier) }
        reports.update { it - id }
        lastError = null
        return true
    }

    suspend fun available(id: String): List<String> = withContext(Dispatchers.IO) {
        val current = requireNotNull(queue.value)
        val found = account.available(current.items.getValue(id))
        check(contains(id) && current.owner == owner())
        kgTiers.filter { it in found }
    }

    // Queue preparation and failed starts do not count as a listen.
    val displayLikes = KgDisplayWindow()
    val played = MutableStateFlow<List<SourceTrackDetails>>(emptyList())
    fun heard(id: String) {
        val song = details(id) ?: return
        val account = song.track.identity.accountId ?: return
        if (owner() != account || played.value.firstOrNull()?.track?.identity == song.track.identity) return
        played.update { kgRecent(account, listOf(song), it).take(50) }
    }

    fun clear() {
        selectionRevision++
        forgetCheckpoint()
        displayLikes.forget()
        played.value = emptyList()
        preferences.evictAll()
        tickets.evictAll()
        reports.value = emptyMap()
        selected.value = emptyMap()
        pending?.cancel()
        queue.value = null
        texts.evictAll()
        lastError = null
        previews.value = emptySet()
        art.evictAll()
    }
    fun contains(id: String) = queue.value?.items?.containsKey(id) == true
    fun select(songs: List<SourceTrackDetails?>, index: Int): KgQueue? {
        val next = kgQueue(owner() ?: return null, songs, index) ?: return null
        return install(next)
    }

    private fun install(next: KgQueue): KgQueue {
        selectionRevision++
        pending?.cancel()
        lastError = null
        previews.value = emptySet()
        val ready = next.copy(rows = next.rows.map { row ->
            if (row.cover.isNotBlank()) row else row.copy(cover = art.get(next.items.getValue(row.id).albumId).orEmpty())
        })
        selected.value = ready.items.mapNotNull { (id, song) ->
            preferences.get(kgSongKey(song))?.let { id to it }
        }.toMap()
        queue.value = ready
        reports.value = emptyMap()
        return ready
    }

    // Register metadata in this queue namespace only. The live Media3 timeline, not
    // the order of this lookup table, decides which item plays next.
    fun registerNext(anchor: String, song: SourceTrackDetails): Track? {
        val current = queue.value ?: return null
        if (current.owner != owner() || !current.items.containsKey(anchor)) return null
        val one = kgQueue(current.owner, listOf(song), 0) ?: return null
        val base = current.rows.first().sourceId
        val id = base + ":" + UUID.randomUUID()
        val row = one.rows.single().copy(id = id, sourceId = base)
        if (!queue.compareAndSet(current, current.copy(rows = current.rows + row, items = current.items + (id to song)))) return null
        preferences.get(kgSongKey(song))?.let { tier -> selected.update { it + (id to tier) } }
        return row
    }

    suspend fun cover(album: String): String {
        if ((album.toLongOrNull() ?: 0) <= 0) return ""
        art.get(album)?.let { return it }
        val user = owner() ?: return ""
        return slots.withPermit {
            art.get(album)?.let { return@withPermit it }
            if (user != owner()) return@withPermit ""
            try {
                val value = withContext(Dispatchers.IO) { kgCover(account.albumCover(album)) }
                if (user != owner()) return@withPermit ""
                if (value.isNotBlank()) art.put(album, value)
                value
            } catch (e: CancellationException) { throw e } catch (_: Exception) { "" }
        }
    }

    // Only look up a missing album image for a visible row or the current song.
    fun nowPlaying(id: String) {
        pending?.cancel()
        val current = queue.value ?: return
        val song = current.items[id] ?: return
        if (current.rows.firstOrNull { it.id == id }?.cover?.isNotBlank() == true) return
        pending = scope.launch {
            val value = cover(song.albumId)
            if (value.isNotBlank()) queue.compareAndSet(current, current.copy(rows = current.rows.map {
                if (it.id == id) it.copy(cover = value) else it
            }))
        }
    }

    private val resolving = Array(16) { Mutex() }
    suspend fun resolve(id: String): KgTicket =
        resolving[id.hashCode() and 15].withLock { resolveCurrent(id) }

    private suspend fun resolveCurrent(id: String): KgTicket {
        val request = queue.value ?: throw KgLoadFailure(KgProblem.QUEUE.tag())
        val song = request.items[id] ?: throw KgLoadFailure(KgProblem.QUEUE.tag())
        if (owner() == null) throw KgLoadFailure(KgProblem.AUTH.tag())
        if (request.owner != owner()) throw KgLoadFailure(KgProblem.OWNER.tag())
        val tier = selected.value[id]
        val key = kgSongKey(song) to tier
        tickets.get(key)?.takeIf { it.reusable(System.currentTimeMillis()) }?.let {
            previews.update { ids -> ids - id }
            return it
        }
        val result = account.resolve(song, tier)
        val address = kgMediaAddress(result, request.owner)
        if (!contains(id) || request.owner != owner() || selected.value[id] != tier) throw KgLoadFailure(KgProblem.OWNER.tag())
        previews.update { if (result.trial) it + id else it - id }
        val ticket = kgTicket(song, result, address)
        if (ticket.reusable(System.currentTimeMillis())) tickets.put(key, ticket)
        return ticket
    }

    fun opened(id: String, ticket: KgTicket, hit: KgHit) {
        if (contains(id)) reports.update { it + (id to ticket.report.copy(hit = hit)) }
    }

    fun invalidate(id: String) {
        val song = queue.value?.items?.get(id) ?: return
        tickets.remove(kgSongKey(song) to selected.value[id])
    }
}
