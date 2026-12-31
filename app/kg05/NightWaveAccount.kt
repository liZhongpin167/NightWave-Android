package com.musicone.source.kugou

import android.content.Context
import android.content.ContextWrapper
import com.musicone.source.sdk.*

// Discovery's section builder normally imports this title from MusicOne's UI.
// NightWave renders its own localized heading and only requests the tracks.
internal fun kugouSimilarShelfTitle(baseTrack: SourceTrackDetails) = baseTrack.track.title

/** Safe categories only. Never pass source exception messages or URLs across the player boundary. */
enum class KgSourceFault {
    AUTH, OWNER, VERIFY, BLOCKED, MISSING, NO_URL, QUALITY, PROBE, ADDRESS, LIMIT, DENIED, RESPONSE
}
class KgSourceFailure(val fault: KgSourceFault) : Exception(fault.name)

fun kgPlaybackRequest(track: SourceTrackDetails, quality: String? = null): SourcePlaybackRequest {
    if (quality != null) {
        require(quality in setOf("STANDARD", "EXHIGH", "LOSSLESS", "HI_RES"))
        return SourcePlaybackRequest(track, qualityId = quality, automatic = false)
    }
    // Only select qualities listed by the source. The provider still checks all access rights.
    val offered = track.qualities.filter { it.available }.map { it.id }
    val preferred = when {
        "EXHIGH" in offered -> "EXHIGH"
        "STANDARD" in offered -> "STANDARD"
        "LOSSLESS" in offered -> "LOSSLESS"
        else -> "STANDARD"
    }
    return SourcePlaybackRequest(track, qualityId = preferred, automatic = true)
}

/** Private trial. Keep KG05 storage; no plugin UI, listening reporter or dynamic loader. */
class NightWaveAccount(context: Context) : AutoCloseable {
    private val isolated = object : ContextWrapper(context.applicationContext) {
        override fun getSharedPreferences(name: String, mode: Int) =
            baseContext.getSharedPreferences("nw_kg05_" + name, Context.MODE_PRIVATE)
    }
    private val host = object : SourceHost {
        override fun play(tracks: List<SourceTrack>, startIndex: Int): Unit = error("No automatic playback")
        override fun importTracks(tracks: List<SourceTrack>, destinationId: String): Unit = error("No imports")
        override fun exitSource() = Unit
        override fun reportError(message: String): Unit = error("Source error")
    }
    private val catalog = KugouSourceCatalog { state }
    private val collectionClient = KugouCollectionClient(DirectoryTransport { state.revision.get() })
    private val lists = KugouCollectionService({ state }, catalog, collectionClient)
    private val state: KugouPackageState = KugouPackageState(SourceEnvironment(
        isolated, context.noBackupFilesDir.resolve("nw_kg05").apply { mkdirs() },
        context.cacheDir.resolve("nw_kg05").apply { mkdirs() }, host, false
    )) { catalog.clearMemory(); lists.clearMemory() }
    private val auth = KugouSourceAuthentication { state }
    private val membership = KugouMembershipDeclaration { state }
    private val playback = KugouSourcePlayback { state }
    private val entities = KugouSourceEntities({ state })
    private val discovery = KugouSourceDiscovery({ state }, catalog::remember)
    private val search = KugouSourceSearch({ state })
    private val radio = KugouSourceRadio({ state })
    suspend fun lyrics(track: SourceTrackDetails): SourceLyrics? = playback.lyrics(track)
    suspend fun daily() = discovery.dailyRecommendations(SourceFetchPolicy.CACHE_FIRST)
    suspend fun recommendations() = discovery.home(SourceCursorRequest()).items
    suspend fun recent() = discovery.recentSnapshot().tracks
    suspend fun radio(previous: SourcePayload?) = radio.next(previous)
    suspend fun similar(track: SourceTrackDetails) = discovery.similar(track, SourceCursorRequest(limit = 30)).items
    suspend fun search(term: String, kind: SourceSearchKind, cursor: String?) =
        search.search(term, kind, SourceCursorRequest(cursor, 30))
    suspend fun entity(ref: SourceEntityRef) = entities.entity(ref)
    suspend fun entityTracks(ref: SourceEntityRef, cursor: String?) =
        entities.tracks(ref, SourceCursorRequest(cursor, 50))
    suspend fun albums(ref: SourceEntityRef, cursor: String?) =
        entities.collections(ref, SourceCursorRequest(cursor, 30))
    suspend fun albumCover(id: String): String? =
        entities.entity(SourceEntityRef(id, "", "album")).artwork.url
    val libraryChanges get() = lists.libraryChanges
    suspend fun liked(song: SourceTrackDetails): Boolean {
        check(!Kg19Directory.diagnostics) { "Directory-only diagnostic" }
        Kg19Directory.note("directory caller=heart")
        val owner = requireNotNull(song.track.identity.accountId)
        check(owner == current().account?.id)
        val result = lists.isTrackFavorite(song)
        check(owner == current().account?.id)
        return result
    }

    // Bind the transaction to the account captured by the service, not a stale UI profile.
    suspend fun addFavorite(song: SourceTrackDetails, stillAllowed: () -> Boolean) =
        changeFavorite(song, true, stillAllowed)

    suspend fun removeFavorite(song: SourceTrackDetails, stillAllowed: () -> Boolean) =
        changeFavorite(song, false, stillAllowed)

    private suspend fun changeFavorite(song: SourceTrackDetails, add: Boolean, stillAllowed: () -> Boolean): Unit =
        state.request { captured ->
            check(song.track.identity.accountId == captured.cookie.requiredKugouSession().userId)
            val target = lists.freshDirectory(captured).single { it.playlist.isPlatformFavorites }
            val native = KugouSourceMapping.track(song)
            lists.writing(captured, setOf(target.listId)) { guard ->
                collectionClient.changeTracks(captured.cookie, target, listOf(native), add) {
                    guard()
                    check(stillAllowed())
                }
            }
        }
    suspend fun home() = catalog.home(SourceCursorRequest()).items
    suspend fun available(track: SourceTrackDetails): List<String> {
        val session = current()
        if (session.status != SourceSessionStatus.AUTHENTICATED ||
            track.track.identity.accountId != session.account?.id) throw KgSourceFailure(KgSourceFault.OWNER)
        return playback.qualities(track).filter { it.available }.map { it.id }
    }
    suspend fun resolve(track: SourceTrackDetails, quality: String? = null): SourcePlaybackResource {
        val session = current()
        val owner = session.account?.id
        if (session.status != SourceSessionStatus.AUTHENTICATED || owner.isNullOrBlank())
            throw KgSourceFailure(KgSourceFault.AUTH)
        if (track.track.identity.accountId != owner) throw KgSourceFailure(KgSourceFault.OWNER)
        if (!track.access.playable) throw KgSourceFailure(KgSourceFault.MISSING)
        val result = try {
            playback.resolve(kgPlaybackRequest(track, quality))
        } catch (e: PlatformSecurityVerificationRequired) {
            throw KgSourceFailure(KgSourceFault.VERIFY)
        } catch (e: KugouPlaybackFailure) {
            throw KgSourceFailure(when (e.reason) {
                KugouPlaybackFailureReason.RESOURCE_MISSING -> KgSourceFault.MISSING
                KugouPlaybackFailureReason.SERVER_NO_URL -> KgSourceFault.NO_URL
                KugouPlaybackFailureReason.URL_REJECTED -> KgSourceFault.ADDRESS
                KugouPlaybackFailureReason.MEDIA_PROBE -> KgSourceFault.PROBE
                KugouPlaybackFailureReason.QUALITY_MISMATCH -> KgSourceFault.QUALITY
            })
        } catch (e: TrackUnavailableException) {
            throw KgSourceFailure(KgSourceFault.MISSING)
        } catch (e: PlatformApiException) {
            throw KgSourceFailure(when (e.apiCode) {
                429 -> KgSourceFault.LIMIT
                403 -> KgSourceFault.DENIED
                else -> KgSourceFault.RESPONSE
            })
        }
        val after = current()
        if (after.status != SourceSessionStatus.AUTHENTICATED) throw KgSourceFailure(KgSourceFault.AUTH)
        if (result.accountId != owner || after.account?.id != owner) throw KgSourceFailure(KgSourceFault.OWNER)
        return result
    }

    val checkRequired get() = state.sessionGate.required
    fun current() = auth.currentAccount()
    suspend fun begin(method: String, input: Map<String, String>) = auth.begin(method, input)
    suspend fun advance(pending: SourceAuthChallenge, input: Map<String, String>) =
        auth.continueAuthentication(pending, input)
    fun cancel() = auth.cancel()
    suspend fun refresh() = auth.refreshAccount()
    suspend fun signOut() = auth.logout()
    suspend fun member() = membership.detectMembership()
    suspend fun shelfSnapshot(force: Boolean) = lists.shelfSnapshot(force)
    suspend fun cachedLikes(item: SourceCollection, vip: Boolean) = lists.cachedLikes(item, vip)
    suspend fun library(part: SourceLibrarySection, force: Boolean): List<SourceCollection> {
        Kg19Directory.note("directory caller=" + part.name + " refresh=" + force)
        return lists.library(part, SourceCursorRequest(policy = if (force) SourceFetchPolicy.REFRESH else SourceFetchPolicy.CACHE_FIRST)).items
    }
    suspend fun tracks(item: SourceCollection, cursor: String?) =
        lists.tracks(item, SourceCursorRequest(cursor = cursor, limit = 50))

    override fun close() {
        auth.cancel()
        state.close()
    }
}
