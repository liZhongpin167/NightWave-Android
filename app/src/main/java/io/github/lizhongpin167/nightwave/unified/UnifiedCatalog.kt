package io.github.lizhongpin167.nightwave.unified

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.provider.qqmusic.QQPlaylistPage
import com.musicone.source.sdk.SourceLibrarySection
import com.musicone.source.sdk.SourcePage
import com.musicone.source.sdk.SourceTrackDetails
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.orbit.Catalog
import io.github.lizhongpin167.nightwave.orbit.Incomplete
import io.github.lizhongpin167.nightwave.orbit.LIMIT
import io.github.lizhongpin167.nightwave.orbit.Library
import io.github.lizhongpin167.nightwave.orbit.Page
import io.github.lizhongpin167.nightwave.orbit.ReadBudget
import io.github.lizhongpin167.nightwave.orbit.collectPages
import io.github.lizhongpin167.nightwave.orbit.parsePage
import io.github.lizhongpin167.nightwave.provider.qq.*
import io.github.lizhongpin167.nightwave.sync.NeedPermission
import io.github.lizhongpin167.nightwave.sync.Platform
import io.github.lizhongpin167.nightwave.sync.exactKgId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException

internal data class QQPlaylist(
    val owner: String,
    val summary: MusicPlaylistSummary,
    val created: Boolean
) {
    val liked get() = summary.dirId == 201
    val id get() = summary.id.value
    val name get() = if (liked) "我喜欢" else summary.title
    val count get() = summary.trackCount ?: -1
    val cover get() = if (liked) "" else summary.artworkUrl.orEmpty()
}

internal fun QqShelf.importLists(owner: String): List<QQPlaylist> {
    check(lists.count { it.dirId == 201 } <= 1)
    return buildList {
        lists.singleOrNull { it.dirId == 201 }?.let { add(QQPlaylist(owner, it, false)) }
        lists.filterNot { it.dirId == 201 }.forEach { add(QQPlaylist(owner, it, true)) }
        saved.forEach { add(QQPlaylist(owner, it.copy(dirId = 0), false)) }
    }.distinctBy { it.id }
}

/** A complete traversal can include unavailable slots. A failed traversal never publishes its prefix. */
internal data class CatalogRows(val songs: List<UnifiedTrack>, val unavailable: Int = 0)

internal class UnifiedCatalog(private val app: NightWaveApp) {
    private suspend fun guard(platform: Platform, owner: String) {
        currentCoroutineContext().ensureActive()
        val active = app.likeSync.api.owner(platform)
        if (active.isNullOrBlank() || owner.isBlank()) throw UnifiedSearchError(UnifiedSearchFailure.LOGIN)
        if (owner != active) throw UnifiedSearchError(UnifiedSearchFailure.CHANGED)
    }

    suspend fun likes(platform: Platform, owner: String): List<UnifiedTrack> =
        likes(platform, owner) {}

    suspend fun likes(platform: Platform, owner: String, onUnavailable: (Int) -> Unit): List<UnifiedTrack> {
        val result = try {
            fetchLikes(platform, owner)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (permission: NeedPermission) {
            throw permission
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            throw UnifiedSearchError(searchFailure(error))
        }
        onUnavailable(result.unavailable)
        return result.songs
    }

    private suspend fun fetchLikes(platform: Platform, owner: String): CatalogRows =
        withContext(Dispatchers.IO) {
            guard(platform, owner)
            val rows = when (platform) {
                Platform.QQ -> {
                    val list = app.qqMusic.gateway(owner).api.directory().single { it.dirId == 201 }
                    qqLikes(owner, list)
                }
                Platform.KUGOU -> {
                    val kg = app.kugou.account
                    val list = kg.library(SourceLibrarySection.FAVORITE_TRACKS, true).single()
                    check(list.accountFavorites && list.identity.accountId == owner)
                    readKgLikes(owner, list.count) { cursor ->
                        guard(platform, owner)
                        kg.tracks(list, cursor)
                    }
                }
                Platform.SPOTIFY -> {
                    val session = app.likeSync.api.spotifySession(owner)
                    if ("user-library-read" !in session.auth.scopes.split(' ')) throw NeedPermission()
                    val catalog = Catalog { session }
                    val budget = ReadBudget()
                    readSpotifyLikes(owner) { offset ->
                        if (offset > 0) delay(280)
                        budget.read({ delay(it) }) {
                            guard(platform, owner)
                            val path = "/me/tracks?limit=$LIMIT&offset=$offset"
                            parsePage(Library.SAVED, catalog.get(path, fresh = true))
                        }
                    }
                }
                Platform.LOCAL -> error("本地收藏由本地曲库读取")
            }
            guard(platform, owner)
            rows
        }

    suspend fun qqPlaylists(owner: String, onPartial: (String) -> Unit = {}): List<QQPlaylist> {
        val shelf = withContext(Dispatchers.IO) {
            guard(Platform.QQ, owner)
            val gateway = app.qqMusic.gateway(owner)
            val plan = QqReadPlan(setOf(QqGroup.SAVED), directory = true)
            // library() merges concurrent panels on the calling dispatcher.
            var snapshot = QqShelf()
            withContext(Dispatchers.Main.immediate) {
                gateway.library(snapshot, plan) { snapshot = it }
            }
            guard(Platform.QQ, owner)
            snapshot
        }
        val savedFailed = QqGroup.SAVED in shelf.issues
        when {
            shelf.directoryIssue != null && savedFailed -> throw IOException("QQ 音乐歌单读取失败")
            shelf.directoryIssue != null -> onPartial("我喜欢和自建歌单读取失败，仅显示收藏歌单")
            savedFailed -> onPartial("收藏歌单未完整读取，请刷新重试")
        }
        return shelf.importLists(owner)
    }

    suspend fun qqTracks(owner: String, playlist: QQPlaylist): List<UnifiedTrack> =
        qqTracks(owner, playlist) { if (it > 0) throw IOException("歌单含不可用歌曲") }

    suspend fun qqTracks(owner: String, playlist: QQPlaylist, onUnavailable: (Int) -> Unit): List<UnifiedTrack> {
        require(playlist.owner == owner)
        val result = withContext(Dispatchers.IO) {
            guard(Platform.QQ, owner)
            val rows = if (playlist.liked) qqLikes(owner, playlist.summary) else {
                val gateway = app.qqMusic.gateway(owner)
                readQqPlaylist(owner, playlist.count) { offset ->
                    guard(Platform.QQ, owner)
                    gateway.playlistPage(playlist.summary, offset)
                }
            }
            guard(Platform.QQ, owner)
            rows
        }
        onUnavailable(result.unavailable)
        return result.songs
    }

    private suspend fun qqLikes(owner: String, list: MusicPlaylistSummary): CatalogRows {
        guard(Platform.QQ, owner)
        val reader = QqLikedReader()
        var rows = emptyList<Track>()
        var missing = 0
        try {
            app.qqMusic.likedRows(owner, list, reader) { rows = it }
        } catch (failure: QqLikedReadFailure) {
            // Only the second, independent pass in readVerified can certify missing MIDs.
            val inventory = reader.checkedSongIds ?: throw failure
            if (failure.reason != QqLikedFault.GAPS || inventory.size <= rows.size) throw failure
            missing = inventory.size - rows.size
        }
        check(rows.all { it.sourceId == owner })
        return CatalogRows(rows.map { it.unified(owner) }, missing)
    }
}

// Playlists (unlike likes) contain ordered occurrences. Advance by raw slots, not unique MIDs.
internal suspend fun readQqPlaylist(owner: String, hint: Int, fetch: suspend (Int) -> QQPlaylistPage): CatalogRows {
    val rows = mutableListOf<UnifiedTrack>()
    val pages = hashSetOf<List<String>>()
    var offset = 0
    var total: Long? = null
    var promised = false
    while (true) {
        currentCoroutineContext().ensureActive()
        val page = fetch(offset)
        currentCoroutineContext().ensureActive()
        if (page.rawCount !in page.tracks.size..SONG_PAGE ||
            page.total != null && total != null && total != page.total ||
            page.rawCount == 0 && promised) throw Incomplete()
        total = page.total ?: total
        if (page.rawCount > 0 && !pages.add(page.tracks.map { it.id.value })) throw Incomplete()
        offset += page.rawCount
        val count = offset.toLong()
        val more = total?.let { count < it } ?: page.hasMore ?: (page.rawCount == SONG_PAGE)
        if (count > (total ?: Long.MAX_VALUE) || page.hasMore != null && page.hasMore != more ||
            more && page.rawCount == 0) throw Incomplete()
        rows.addAll(page.tracks.map { it.nightTrack(owner).unified(owner) })
        if (!more) {
            if (total == null && page.hasMore == null && hint != offset) throw Incomplete()
            return CatalogRows(rows, offset - rows.size)
        }
        promised = page.hasMore == true
    }
}

internal suspend fun readSpotifyLikes(owner: String, fetch: suspend (Int) -> Page): CatalogRows {
    val seen = hashSetOf<String>()
    val shelf = collectPages { offset ->
        currentCoroutineContext().ensureActive()
        val page = fetch(offset)
        if (page.rows.any { row -> row.uri?.let { !seen.add(it) } == true }) throw Incomplete()
        page
    }
    val rows = shelf.rows.mapNotNull { if (it.uri == null) null else it.unified(owner) }
    return CatalogRows(rows, shelf.total - rows.size)
}

internal suspend fun readKgLikes(
    owner: String, count: Int?, fetch: suspend (String?) -> SourcePage<SourceTrackDetails>
): CatalogRows {
    val cursors = hashSetOf<String>()
    val ids = hashSetOf<String>()
    val rows = mutableListOf<UnifiedTrack>()
    var cursor: String? = null
    var loaded = 0
    do {
        currentCoroutineContext().ensureActive()
        val page = fetch(cursor)
        currentCoroutineContext().ensureActive()
        for (song in page.items) {
            val identity = song.track.identity
            check(identity.accountId == owner && identity.sourceId == "com.musicone.source.kugou")
            if (!exactKgId(identity.remoteId) || !song.access.playable) continue
            if (!ids.add(identity.remoteId.lowercase())) throw Incomplete()
            rows.add(song.unified(owner))
        }
        loaded += page.items.size
        cursor = page.nextCursor
        if (cursor != null && (cursor.isBlank() || !cursors.add(cursor) || page.items.isEmpty())) throw Incomplete()
    } while (cursor != null)
    if (count != null && count >= 0 && loaded != count) throw Incomplete()
    return CatalogRows(rows, loaded - rows.size)
}
