package io.github.lizhongpin167.nightwave.sync

import com.musicone.source.sdk.SourceLibrarySection
import com.musicone.source.sdk.SourceSearchKind
import com.musicone.source.sdk.SourceTrackDetails
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.orbit.*
import io.github.lizhongpin167.nightwave.provider.qq.*
import io.github.lizhongpin167.nightwave.unified.UnifiedSearchError
import io.github.lizhongpin167.nightwave.unified.UnifiedSearchFailure
import io.github.lizhongpin167.nightwave.unified.searchFailure
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import java.lang.ref.WeakReference

internal fun Track.recording() = Recording(title, artist, album, duration)
internal fun Row.recording() = Recording(title, subtitle, album.orEmpty(), duration.toLong())
internal fun SourceTrackDetails.recording() = Recording(track.title, artistsText, album, durationMs)

private class LikeWriteCancelled : Exception()

// One per add, never shared with a cached search result. A provider can still fail
// while preparing the request (e.g. KG refreshes its directory inside addFavorite).
internal class LikeDispatch(
    private val onFirstSend: () -> Unit = {},
    private val beforeWrite: () -> Boolean = { true }
) {
    var started = false
        private set

    fun begin(allowed: () -> Boolean = { true }) {
        // Spotify can reconnect after a 401. Recheck the task, but record one intent.
        if (!allowed() || !beforeWrite()) throw LikeWriteCancelled()
        if (!started) {
            onFirstSend()
            started = true
        }
    }

    fun failed(error: Exception) {
        // addOnce must not turn a failed preflight or journal write into a lost receipt.
        if (!started || error is LikeWriteCancelled || error is MigrationChanged) throw error
        checkLikeService(error)
    }
}

internal class MatchRow private constructor(
    val pick: Pick, val writeKey: String, private val submit: suspend (LikeDispatch) -> LikeResult
) {
    // A bare write has no known read-only phase: entering it may already send a request.
    constructor(pick: Pick, writeKey: String = pick.key, add: suspend () -> LikeResult) :
        this(pick, writeKey, { dispatch -> dispatch.begin(); add() })

    companion object {
        fun checked(pick: Pick, writeKey: String = pick.key, add: suspend (LikeDispatch) -> LikeResult) =
            MatchRow(pick, writeKey, add)
    }

    suspend fun add(dispatch: LikeDispatch = LikeDispatch()): LikeResult =
        try { submit(dispatch) } catch (_: LikeWriteCancelled) { LikeResult.CHANGED }
}
internal class NeedPermission : Exception()

// Migration already paces the first lookup of each song. Space only the extra
// requests here; a failed search is not an empty page and must stop the lookup.
internal suspend fun searchLikeRows(
    seed: Recording,
    allowed: () -> Boolean,
    pause: suspend (Long) -> Unit = { delay(it) },
    search: suspend (String) -> List<MatchRow>
): List<MatchRow> {
    val context = currentCoroutineContext()
    context.ensureActive()
    if (!Signature(seed).valid || !allowed()) return emptyList()
    val terms = sequence {
        yield(seed.term)
        yieldAll(seed.fallbackTerms())
    }.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(3)
    val rows = mutableListOf<MatchRow>()
    for ((index, term) in terms.withIndex()) {
        if (index > 0) {
            pause(650L)
            context.ensureActive()
            if (!allowed()) return emptyList()
        }
        rows += search(term)
        context.ensureActive()
        if (!allowed()) return emptyList()
        // Preserve every row, including conflicting versions of the same ID.
        // Only the existing strict selector can end the search early.
        if (selectRecording(seed, rows.map { it.pick }).automatic != null) break
    }
    return rows
}

// A lost acknowledgement can be checked once. Explicit denials and rate limits must
// stop a batch instead of generating another request for each following track.
internal fun checkLikeService(error: Exception) {
    // Preserve the provider's non-retriable result across the migration boundary.
    // A rejected KuGou change is not a reason to sign out or advance to the next row.
    if (error is com.musicone.source.sdk.SourceOperationException &&
        (error.code == com.musicone.source.kugou.Kg20Session.PENDING ||
         error.code == com.musicone.source.kugou.Kg20Session.CHANGE)) throw error
    when (val reason = searchFailure(error)) {
        UnifiedSearchFailure.NETWORK, UnifiedSearchFailure.FAILED -> Unit
        else -> throw UnifiedSearchError(reason)
    }
}

// A fresh lookup supplies the exact object to remove. A failed lookup is not absence.
// Never replay a deletion, including after a timeout or a lost receipt.
internal suspend fun <T : Any> removeChecked(
    allowed: () -> Boolean, locate: suspend () -> T?, write: suspend (T) -> Unit,
    absent: suspend (T) -> Boolean, missing: LikeResult = LikeResult.REMOVED
): LikeResult {
    if (!allowed()) return LikeResult.CHANGED
    val item = locate()
    currentCoroutineContext().ensureActive()
    if (!allowed()) return LikeResult.CHANGED
    if (item == null) return missing
    try { write(item) }
    catch (cancel: CancellationException) { throw cancel }
    catch (_: Exception) { /* read back once below */ }
    if (!allowed()) return LikeResult.CHANGED
    val verified = try { absent(item) }
    catch (cancel: CancellationException) { throw cancel }
    catch (_: Exception) { false }
    return when {
        !allowed() -> LikeResult.CHANGED
        verified -> LikeResult.REMOVED
        else -> LikeResult.UNKNOWN
    }
}

private const val KG_PROVIDER = "com.musicone.source.kugou"
private val kgFileId = Regex("[0-9a-fA-F]{32}")
internal fun exactKgId(id: String) = id.matches(kgFileId) && id.any { it != '0' }

internal fun SourceTrackDetails.exactKgFavorite(): SourceTrackDetails? {
    val id = track.identity.remoteId
    if (track.identity.sourceId != KG_PROVIDER || track.identity.accountId.isNullOrBlank()) return null
    if (!exactKgId(id) || !stableId.removePrefix("kugou-").equals(id, true)) return null
    // Limit the underlying SDK's quality matching to the file explicitly selected.
    val fields = track.opaqueData + ("qualityIds" to """{"STANDARD":"$id"}""")
    return copy(track = track.copy(opaqueData = fields), qualities = emptyList())
}

internal fun exactQqFavorite(rows: List<Track>, account: String, mid: String): Track? {
    require(mid.isNotBlank() && rows.all { it.sourceId == account })
    val matches = rows.filter { it.remoteId == mid }
    if (matches.isEmpty()) return null
    val song = matches.single()
    val id = requireNotNull(QqSongKey(song).numeric)
    // The write uses this numeric ID, not the readable MID. Reject ambiguous aliases.
    require(rows.count { QqSongKey(it).numeric == id } == 1)
    return song
}

internal class LikeGateways(private val app: NightWaveApp) {
    private val changes = Platform.entries.associateWith { java.util.concurrent.atomic.AtomicLong() }
    fun changed(platform: Platform) { changes.getValue(platform).incrementAndGet() }
    fun inventory(platform: Platform) = MigrationInventory(revision = { changes.getValue(platform).get() })
    val qqCache by lazy { QqPlaylistCache(app.cacheDir.resolve("qq-shelves")) }
    val qqChanged = MutableSharedFlow<Pair<String, String>>(extraBufferCapacity = 8)
    val spotifyChanged = MutableSharedFlow<Triple<String, Row, Boolean?>>(extraBufferCapacity = 8)
    val kgChanged = MutableSharedFlow<Triple<String, SourceTrackDetails, LikeResult>>(extraBufferCapacity = 8)
    @Volatile private var attached: Pair<String, WeakReference<Session>>? = null
    fun attach(owner: String, session: Session) { attached = owner to WeakReference(session) }

    private val vault by lazy { Vault(app) }
    fun owner(platform: Platform): String? = when (platform) {
        Platform.QQ -> app.qqMusic.restore()
        Platform.SPOTIFY -> vault.libraryKey?.takeIf { vault.enabled }
        Platform.KUGOU -> app.kugou.owner()
        Platform.LOCAL -> "local"
    }

    suspend fun find(platform: Platform, account: String, seed: Recording,
                     guard: () -> Boolean, batch: MigrationInventory? = null,
                     preview: MigrationLookup? = null, commitPace: MigrationPacer? = null): List<MatchRow> {
        if (account.isBlank() || platform == Platform.LOCAL) return emptyList()
        val allowed = { guard() && owner(platform) == account }
        suspend fun query(term: String): List<MatchRow> =
            when (platform) {
                Platform.SPOTIFY -> spotify(account, term, allowed)
                Platform.QQ -> qq(account, term, allowed, batch)
                Platform.KUGOU -> {
                    val tracks = app.kugou.account.search(term, SourceSearchKind.TRACK, null).tracks
                    if (tracks.any { it.track.identity.accountId != account })
                        throw UnifiedSearchError(UnifiedSearchFailure.CHANGED)
                    tracks.mapNotNull { song ->
                        val id = song.track.identity
                        if (id.sourceId != KG_PROVIDER || !exactKgId(id.remoteId)) return@mapNotNull null
                        val identity = song.kgWriteIdentity() ?: return@mapNotNull null
                        MatchRow.checked(Pick(id.remoteId, song.recording()), identity.standard) { dispatch ->
                            if (batch == null) kugou(song, dispatch, allowed)
                            else migrateKg(account, song, identity, allowed, batch, dispatch)
                        }
                    }
                }
                Platform.LOCAL -> emptyList()
            }
        // Share the same start-to-start gap across fallback terms and song boundaries.
        // Commit always rechecks live results, never reuses a preview's add closure.
        if (commitPace != null) return searchLikeRows(seed, allowed, pause = {}) { term ->
            commitPace.next()
            if (!allowed()) throw MigrationChanged()
            query(term)
        }
        return if (preview == null) searchLikeRows(seed, allowed, search = ::query)
        else searchLikeRows(seed, allowed, pause = {}) { term ->
            preview.query(term, allowed, ::query)
        }
    }

    suspend fun remove(platform: Platform, account: String, pick: Pick, guard: () -> Boolean): LikeResult {
        changed(platform)
        if (pick.key.isBlank() || account.isBlank()) return LikeResult.MISSING
        val allowed = { guard() && owner(platform) == account }
        if (!allowed()) return LikeResult.CHANGED
        return when (platform) {
            Platform.QQ -> removeQq(account, pick.key, allowed)
            Platform.SPOTIFY -> removeSpotify(account, pick, allowed)
            Platform.KUGOU -> removeKgId(account, pick.key, allowed)
            Platform.LOCAL -> LikeResult.MISSING
        }
    }

    suspend fun kugou(song: SourceTrackDetails, dispatch: LikeDispatch? = null, guard: () -> Boolean): LikeResult {
        changed(Platform.KUGOU)
        val account = song.track.identity.accountId ?: return LikeResult.CHANGED
        val allowed = { guard() && owner(Platform.KUGOU) == account }
        val kg = app.kugou.account
        val result = addOnce(allowed, { kg.liked(song) }, {
            kg.addFavorite(song) {
                if (dispatch == null) allowed() else { dispatch.begin(allowed); true }
            }
        }, requireReceipt = true, onFailure = {
            if (dispatch == null) checkLikeService(it) else dispatch.failed(it)
        })
        if (!allowed()) return LikeResult.CHANGED
        kgChanged.emit(Triple(account, song, result))
        return result
    }

    private suspend fun migrateKg(account: String, song: SourceTrackDetails, identity: KgWriteIdentity,
                                  allowed: () -> Boolean, batch: MigrationInventory, dispatch: LikeDispatch): LikeResult {
        if (!allowed()) return LikeResult.CHANGED
        val kg = app.kugou.account
        val list = kg.library(SourceLibrarySection.FAVORITE_TRACKS, true).single()
        if (!list.accountFavorites || list.identity.accountId != account ||
            list.identity.sourceId != KG_PROVIDER || !allowed()) return LikeResult.CHANGED
        val result = batch.add(list.identity.remoteId, list.count, identity.aliases, allowed,
            read = { kgInventory(account, list.count, allowed) { cursor -> kg.tracks(list, cursor) } },
            live = { kg.liked(song) }, dispatch = dispatch, write = {
                kg.addFavorite(song) { dispatch.begin(allowed); true }
            })
        if (!allowed()) return LikeResult.CHANGED
        kgChanged.emit(Triple(account, song, result))
        return result
    }

    suspend fun removeKugou(song: SourceTrackDetails, guard: () -> Boolean): LikeResult {
        changed(Platform.KUGOU)
        val account = song.track.identity.accountId ?: return LikeResult.CHANGED
        val exact = song.exactKgFavorite() ?: return LikeResult.MISSING
        val allowed = { guard() && owner(Platform.KUGOU) == account }
        val kg = app.kugou.account
        val result = removeChecked(allowed, { exact.takeIf { kg.liked(it) } },
            { kg.removeFavorite(it, allowed) }, { !kg.liked(it) }, missing = LikeResult.ABSENT)
        if (result == LikeResult.REMOVED || result == LikeResult.ABSENT) kgChanged.emit(Triple(account, song, result))
        return result
    }

    private suspend fun removeKgId(account: String, id: String, guard: () -> Boolean): LikeResult {
        if (!exactKgId(id)) return LikeResult.MISSING
        val kg = app.kugou.account
        val list = kg.library(SourceLibrarySection.FAVORITE_TRACKS, true).singleOrNull()
            ?: return LikeResult.UNKNOWN
        if (!list.accountFavorites || list.identity.accountId != account ||
            list.identity.sourceId != KG_PROVIDER) return LikeResult.CHANGED
        var match: SourceTrackDetails? = null
        val visited = hashSetOf<String>()
        val ids = hashSetOf<String>()
        var loaded = 0
        var cursor: String? = null
        do {
            if (!guard()) return LikeResult.CHANGED
            val page = kg.tracks(list, cursor)
            for (song in page.items) {
                val identity = song.track.identity
                if (identity.accountId != account || identity.sourceId != KG_PROVIDER) return LikeResult.CHANGED
                if (exactKgId(identity.remoteId) && !ids.add(identity.remoteId.lowercase())) return LikeResult.UNKNOWN
                if (!identity.remoteId.equals(id, ignoreCase = true)) continue
                match = song
            }
            loaded += page.items.size
            cursor = page.nextCursor
            if (cursor != null && (cursor.isBlank() || page.items.isEmpty() || !visited.add(cursor)))
                return LikeResult.UNKNOWN
        } while (cursor != null)
        val expected = list.count
        if (expected != null && expected >= 0 && expected != loaded) return LikeResult.UNKNOWN
        if (!guard()) return LikeResult.CHANGED
        return removeKugou(match ?: return LikeResult.MISSING, guard)
    }

    private suspend fun invalidateQq(account: String, listId: String) {
        withContext(NonCancellable + Dispatchers.Main.immediate) {
            qqCache.evict(account, listId)
            qqChanged.emit(account to listId)
        }
    }

    private suspend fun removeQq(account: String, mid: String, guard: () -> Boolean): LikeResult {
        val user = app.qqMusic
        val gateway = user.gateway(account)
        val list = gateway.api.directory().single { it.dirId == 201 }.copy(trackCount = null)
        suspend fun locate(): Track? {
            var latest: List<Track>? = null
            // Do not turn a truncated page into absence, nor search by title to obtain a numeric ID.
            user.likedRows(account, list, QqLikedReader()) { rows ->
                check(guard())
                latest = rows
            }
            return exactQqFavorite(checkNotNull(latest), account, mid)
        }
        var attempted = false
        try {
            return removeChecked(guard, ::locate, { track ->
                check(guard())
                attempted = true
                QqEdits(gateway).song(list, track, false)
            }, { track ->
                val reader = QqLikedReader()
                QqLikeChange(QqSongKey(track), false).verifyFresh(reader) { publish ->
                    user.likedRows(account, list, reader) { publish(it) }
                }
            }).also { if (!attempted && it == LikeResult.REMOVED) invalidateQq(account, list.id.value) }
        } finally {
            if (attempted) invalidateQq(account, list.id.value)
        }
    }

    suspend fun finishMigration(account: String, batch: MigrationInventory) {
        batch.changedQqList?.let { invalidateQq(account, it) }
    }

    private suspend fun qq(account: String, term: String, guard: () -> Boolean,
                           batch: MigrationInventory?): List<MatchRow> {
        val user = app.qqMusic
        val gateway = user.gateway(account)
        val tracks = gateway.catalog.load(QqKind.SONG, term).tracks
        if (tracks.any { it.sourceId != account }) throw UnifiedSearchError(UnifiedSearchFailure.CHANGED)
        return tracks.filter { QqSongKey(it).numeric != null }
            .map { track ->
                val key = QqSongKey(track)
                MatchRow.checked(Pick(track.remoteId, track.recording()), "${key.numeric}:${track.qqRefs().type}") { dispatch ->
                    if (!guard()) return@checked LikeResult.CHANGED
                    val list = gateway.api.directory().single { it.dirId == 201 }
                    var attempted = false
                    suspend fun save() {
                        // Let QqEdits validate the directory, owner, ID and song type first.
                        QqEdits(gateway.owner, gateway::call, { module, method, body ->
                            dispatch.begin(guard)
                            attempted = true
                            batch?.changedQqList = list.id.value
                            gateway.mutate(module, method, body)
                        }, gateway::encryptedId).song(list, track, true)
                    }
                    suspend fun present(): Boolean {
                        val reader = QqLikedReader()
                        var found = false
                        try {
                            user.likedRows(account, list, reader) { rows ->
                                if (rows.any { key.matches(QqSongKey(it)) }) found = true
                            }
                        } catch (e: QqLikedReadFailure) {
                            val ids = reader.checkedSongIds
                            if (!found && (ids == null || key.numeric == null)) throw e
                        }
                        return found || key.numeric?.let { reader.checkedSongIds?.contains(it) } == true
                    }
                    if (batch != null) {
                        return@checked batch.add(list.id.value, list.trackCount, key.membershipIds(), guard,
                            read = {
                                val reader = QqLikedReader()
                                var last = emptyList<Track>()
                                try {
                                    user.likedRows(account, list, reader) { rows ->
                                        if (!guard()) throw MigrationChanged()
                                        last = rows
                                    }
                                } catch (e: QqLikedReadFailure) {
                                    if (e.reason != QqLikedFault.GAPS || reader.checkedSongIds == null) throw e
                                }
                                if (last.any { it.sourceId != account }) throw MigrationChanged()
                                val checked = reader.checkedSongIds
                                if (last.size != list.trackCount && checked?.size != list.trackCount) null
                                else buildSet {
                                    last.forEach { addAll(QqSongKey(it).membershipIds()) }
                                    checked?.forEach { add("n:" + it) }
                                }
                            }, live = ::present, dispatch = dispatch, write = ::save)
                    }
                    changed(Platform.QQ)
                    try {
                        addOnce(guard, ::present, ::save, verify = false,
                            requireReceipt = true, onFailure = dispatch::failed)
                    } finally {
                        if (attempted) invalidateQq(account, list.id.value)
                    }
                }
            }
    }

    fun spotifySession(owner: String): Session {
        // The renderer may have been released when switching platforms. Reuse its live
        // session if present, otherwise use the existing grant without opening the player.
        val store = Vault(app)
        check(store.libraryKey == owner && store.enabled)
        val client = attached?.takeIf { it.first == owner }?.second?.get()
            ?: Session(store.id, store, store.restore(), clearOnExpiry = false)
        check(store.libraryKey == owner && store.enabled)
        return client
    }

    private fun spotifyLibrary(account: String): Session {
        val client = spotifySession(account)
        val scopes = client.auth.scopes.split(' ')
        if (SAVE_SCOPE !in scopes || "user-library-read" !in scopes) throw NeedPermission()
        return client
    }

    private suspend fun spotifyChange(account: String, row: Row, client: Session, keep: Boolean,
                                      guard: () -> Boolean, dispatch: LikeDispatch = LikeDispatch()): LikeResult {
        val uri = row.uri?.takeIf { it.kind() == "track" } ?: return LikeResult.MISSING
        suspend fun contains(): Boolean = checkMembership(client.call(libraryPath(uri, true)))
        var attempted = false
        var verified: Boolean? = null
        try {
            val result = if (keep) addOnce(guard, ::contains, {
                // onConnect runs after cooldown / token refresh, before the PUT connects.
                client.call(libraryPath(uri, false), "PUT", onConnect = {
                    dispatch.begin(guard)
                    attempted = true
                })
            }, requireReceipt = true, onFailure = dispatch::failed) else removeChecked(guard, { uri.takeIf { contains() } }, {
                attempted = true
                client.call(libraryPath(uri, false), "DELETE")
            }, { !contains() })
            if (result == LikeResult.ADDED || result == LikeResult.REMOVED ||
                (attempted && result == LikeResult.PRESENT)) verified = keep
            return result
        } finally {
            if (attempted || verified != null) withContext(NonCancellable + Dispatchers.IO) {
                vault.cache.invalidate("saved", account)
                spotifyChanged.emit(Triple(account, row, verified))
            }
        }
    }

    private suspend fun removeSpotify(account: String, pick: Pick, guard: () -> Boolean): LikeResult {
        if (pick.key.kind() != "track") return LikeResult.MISSING
        val row = Row(pick.song.title, pick.song.artists, pick.key)
        return spotifyChange(account, row, spotifyLibrary(account), false, guard)
    }

    private suspend fun spotify(account: String, term: String, guard: () -> Boolean): List<MatchRow> {
        val client = spotifyLibrary(account)
        check(guard())
        val group = SearchGroup.SONG
        val data = Catalog { client }.get(searchPath(term, group, 0), fresh = true)
        val tracks = requireNotNull(data.obj("tracks"))
        check(tracks.get("items")?.isJsonArray == true)
        check(!tracks.has("offset") || tracks.str("offset")?.toIntOrNull() == 0)
        return parseHits(data, group, 0).groups[group].orEmpty().mapNotNull { row ->
            val uri = row.uri ?: return@mapNotNull null
            MatchRow.checked(Pick(uri, row.recording())) { dispatch ->
                spotifyChange(account, row, client, true, guard, dispatch)
            }
        }
    }
}
