package io.github.lizhongpin167.nightwave.unified

import com.google.gson.JsonObject
import com.lladlam.melox.core.provider.qqmusic.QQServiceError
import com.musicone.source.kugou.KgSourceFailure
import com.musicone.source.sdk.SourceOperationException
import com.musicone.source.sdk.SourceSearchKind
import com.musicone.source.sdk.SourceTrackDetails
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.orbit.Catalog
import io.github.lizhongpin167.nightwave.orbit.Expired
import io.github.lizhongpin167.nightwave.orbit.HttpError
import io.github.lizhongpin167.nightwave.orbit.Incomplete
import io.github.lizhongpin167.nightwave.orbit.SearchGroup
import io.github.lizhongpin167.nightwave.orbit.obj
import io.github.lizhongpin167.nightwave.orbit.parseHits
import io.github.lizhongpin167.nightwave.orbit.searchPath
import io.github.lizhongpin167.nightwave.orbit.str
import io.github.lizhongpin167.nightwave.provider.qq.QqKind
import io.github.lizhongpin167.nightwave.provider.qq.QqLikedReadFailure
import io.github.lizhongpin167.nightwave.provider.qq.QqPanelFailure
import io.github.lizhongpin167.nightwave.provider.qq.QqProblem
import io.github.lizhongpin167.nightwave.provider.qq.QqResult
import io.github.lizhongpin167.nightwave.provider.qq.qqIssue
import io.github.lizhongpin167.nightwave.sync.NeedPermission
import io.github.lizhongpin167.nightwave.sync.Platform
import io.github.lizhongpin167.nightwave.sync.exactKgId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException

internal data class UnifiedSearchPage(val songs: List<UnifiedTrack>, val next: String?)
internal val UnifiedTrack.searchId get() = if (platform == Platform.KUGOU) key.lowercase() else key
internal enum class UnifiedSearchFailure { LOGIN, CHANGED, DENIED, VERIFY, BUSY, NETWORK, FAILED }

// Never surface a provider exception's URL, credentials, response body or search term.
internal class UnifiedSearchError(val reason: UnifiedSearchFailure) : IOException(reason.name)

internal fun searchFailure(error: Exception): UnifiedSearchFailure = when (error) {
    is CancellationException -> throw error
    is UnifiedSearchError -> error.reason
    is NeedPermission -> UnifiedSearchFailure.DENIED
    is Expired, is java.security.GeneralSecurityException -> UnifiedSearchFailure.LOGIN
    is HttpError -> when (error.status) {
        401 -> UnifiedSearchFailure.LOGIN
        403 -> UnifiedSearchFailure.DENIED
        429 -> UnifiedSearchFailure.BUSY
        else -> UnifiedSearchFailure.FAILED
    }
    is KgSourceFailure -> when (error.fault.name) {
        "AUTH" -> UnifiedSearchFailure.LOGIN
        "OWNER" -> UnifiedSearchFailure.CHANGED
        "VERIFY" -> UnifiedSearchFailure.VERIFY
        "LIMIT" -> UnifiedSearchFailure.BUSY
        "DENIED", "BLOCKED" -> UnifiedSearchFailure.DENIED
        "NETWORK", "TIMEOUT", "DNS", "TLS" -> UnifiedSearchFailure.NETWORK
        else -> UnifiedSearchFailure.FAILED
    }
    is SourceOperationException -> if (error.code == "AUTH_REQUIRED") UnifiedSearchFailure.LOGIN
        else UnifiedSearchFailure.FAILED
    is QQServiceError, is QqPanelFailure -> error.qqIssue().let { issue ->
        when {
            issue.problem == QqProblem.ACCOUNT -> UnifiedSearchFailure.LOGIN
            issue.http == 403 -> UnifiedSearchFailure.DENIED
            issue.problem == QqProblem.BUSY -> UnifiedSearchFailure.BUSY
            issue.problem == QqProblem.NETWORK -> UnifiedSearchFailure.NETWORK
            else -> UnifiedSearchFailure.FAILED
        }
    }
    is Incomplete, is QqLikedReadFailure -> UnifiedSearchFailure.FAILED
    is IOException -> UnifiedSearchFailure.NETWORK
    else -> UnifiedSearchFailure.FAILED
}

/** One request per platform and page. No account, result cache or player lives in this adapter. */
internal class UnifiedSearch(
    private val active: (Platform) -> String?,
    private val qq: suspend (owner: String, term: String, page: Int) -> QqResult,
    private val kugou: suspend (term: String, cursor: String?) -> Pair<List<SourceTrackDetails>, String?>,
    private val spotify: suspend (owner: String, path: String) -> JsonObject
) {
    constructor(app: NightWaveApp) : this(
        active = { app.likeSync.api.owner(it) },
        qq = { owner, term, page ->
            app.qqMusic.gateway(owner).catalog.load(QqKind.SONG, term, page = page)
        },
        kugou = { term, cursor ->
            app.kugou.account.search(term, SourceSearchKind.TRACK, cursor).let { it.tracks to it.nextCursor }
        },
        spotify = { owner, path ->
            // Use Catalog's cancellable transport, without starting playback or asking for save scopes.
            val session = app.likeSync.api.spotifySession(owner)
            Catalog { session }.get(path, fresh = true)
        }
    )

    suspend fun songs(platform: Platform, owner: String, query: String): List<UnifiedTrack> =
        page(platform, owner, query).songs

    suspend fun page(
        platform: Platform, owner: String, query: String, cursor: String? = null
    ): UnifiedSearchPage = withContext(Dispatchers.IO) {
        val term = query.trim().take(120).dropLastWhile { it.isHighSurrogate() }
        if (term.isBlank() || platform == Platform.LOCAL)
            return@withContext UnifiedSearchPage(emptyList(), null)

        fun checkOwner() {
            ensureActive()
            val current = active(platform)
            if (owner.isBlank() || current.isNullOrBlank()) throw UnifiedSearchError(UnifiedSearchFailure.LOGIN)
            if (owner != current) throw UnifiedSearchError(UnifiedSearchFailure.CHANGED)
        }
        try {
            checkOwner()
            val result = when (platform) {
                Platform.QQ -> {
                    val number = if (cursor == null) 1 else cursor.toInt().also { require(it in 2 until Int.MAX_VALUE) }
                    val data = qq(owner, term, number)
                    if (data.tracks.any { it.sourceId != owner }) throw UnifiedSearchError(UnifiedSearchFailure.CHANGED)
                    val songs = data.tracks.filter { it.remoteId.isNotBlank() }.map { it.unified(owner) }
                    UnifiedSearchPage(songs, if (data.more) (number + 1).toString() else null)
                }
                Platform.KUGOU -> {
                    val (items, next) = kugou(term, cursor)
                    if (items.any { it.track.identity.accountId != owner })
                        throw UnifiedSearchError(UnifiedSearchFailure.CHANGED)
                    val songs = items.filter {
                        it.track.identity.sourceId == "com.musicone.source.kugou" &&
                            it.access.playable && exactKgId(it.track.identity.remoteId)
                    }.map { it.unified(owner) }
                    // The SDK may filter out an entire page. A new cursor still points to more results.
                    UnifiedSearchPage(songs, next?.takeIf { it.isNotBlank() && it != cursor })
                }
                Platform.SPOTIFY -> {
                    val offset = if (cursor == null) 0 else cursor.toInt().also { require(it in 10..990 && it % 10 == 0) }
                    val group = SearchGroup.SONG
                    val data = spotify(owner, searchPath(term, group, offset))
                    val tracks = requireNotNull(data.obj("tracks"))
                    check(tracks.get("items")?.isJsonArray == true)
                    check(!tracks.has("offset") || tracks.str("offset")?.toIntOrNull() == offset)
                    val hits = parseHits(data, group, offset)
                    val songs = hits.groups[group].orEmpty().map { it.unified(owner) }
                    // Advance by the requested window, not by the count after removing duplicates/unavailable rows.
                    UnifiedSearchPage(songs, if (hits.more) (offset + 10).toString() else null)
                }
                Platform.LOCAL -> error("Local search does not use a provider")
            }
            checkOwner()
            result.copy(songs = result.songs.distinctBy { it.searchId })
        } catch (error: Exception) {
            ensureActive()
            throw UnifiedSearchError(searchFailure(error))
        }
    }
}
