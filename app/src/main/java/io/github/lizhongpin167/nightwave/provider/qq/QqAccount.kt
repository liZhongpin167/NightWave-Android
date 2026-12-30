package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.music.model.*
import com.lladlam.melox.core.network.MeloXHttpClient
import com.lladlam.melox.core.provider.qqmusic.*
import io.github.lizhongpin167.nightwave.data.Secrets
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.data.trackId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.IOException
import java.util.UUID

internal const val QQ_PREFIX = "qqmusic:"
private const val SLOT = "nightwave.provider.qqmusic"
private const val PROFILE_SLOT = "nightwave.provider.qqmusic.profile"
internal const val SONG_PAGE = 200

/** A fresh user-approved grant belongs only to this installation. No imported credentials. */
internal class QqAccount(private val secrets: Secrets) {
    val quality = QqQualityHistory()
    private class Account(val owner: String, val session: QQMusicSession)
    @Volatile private var active: Account? = null

    @Synchronized private fun load(): Account? {
        active?.let { return it }
        val saved = secrets.read(SLOT).optString("musicToken")
        if (saved.isEmpty()) return null
        val data = JSONObject(saved)
        val owner = data.getString("owner")
        val session = QQMusicSessionStore.parse(data.getString("grant"))
        if (!session.isLoggedIn || !owner.startsWith(QQ_PREFIX)) return null
        return Account(owner, session).also { active = it }
    }

    fun restore(): String? = load()?.owner
    fun owns(owner: String) = active?.owner == owner

    // A separate encrypted record: offline display must not rewrite a valid grant,
    // cache expiring membership information, or restore a previous account's identity.
    @Synchronized fun cachedIdentity(owner: String): QqShelf {
        if (!owns(owner)) return QqShelf()
        return try {
            readQqIdentity(owner, secrets.read(PROFILE_SLOT).optString("musicToken"))
        } catch (_: Exception) { QqShelf() }
    }

    @Synchronized fun cacheIdentity(owner: String, name: String, avatar: String?) {
        if (!owns(owner)) return
        try {
            val data = JSONObject().put("owner", owner).put("name", name.trim().take(160))
            avatar?.let(::offlineQqAvatar)?.let { data.put("avatar", it) }
            secrets.saveMusicToken(PROFILE_SLOT, data.toString())
        } catch (_: Exception) {
            // Profile storage is best effort and must not fail a successful library sync.
        }
    }

    @Synchronized fun accept(approvedGrant: String): String {
        val session = QQMusicSessionStore.parse(approvedGrant)
        check(session.isLoggedIn)
        val owner = QQ_PREFIX + UUID.randomUUID()
        val saved = JSONObject().put("owner", owner).put("grant", approvedGrant)
        secrets.saveMusicToken(SLOT, saved.toString())
        secrets.remove(PROFILE_SLOT)
        quality.clear()
        active = Account(owner, session)
        return owner
    }

    private val texts = LinkedHashMap<String, String>(16, .75f, true)

    suspend fun lyrics(track: Track): String {
        val owner = track.sourceId
        if (!owns(owner) || track.remoteId.isBlank()) return ""
        synchronized(this) { texts[track.id]?.let { return it } }
        val result = QQMusicApiClient({ requireOwner(owner) }).lyricText(track.remoteId)
        currentCoroutineContext().ensureActive()
        synchronized(this) {
            if (!owns(owner)) return ""
            if (result.isNotBlank()) {
                texts[track.id] = result
                if (texts.size > 24) texts.remove(texts.keys.first())
            }
        }
        return result
    }

    @Synchronized fun clear() {
        texts.clear()
        quality.clear()
        active = null
        secrets.remove(SLOT)
        secrets.remove(PROFILE_SLOT)
    }

    private fun requireOwner(owner: String): QQMusicSession =
        load()?.takeIf { it.owner == owner }?.session ?: throw IOException("Sign in to QQ Music")

    fun gateway(owner: String): QqGateway = QqGateway(owner) { requireOwner(owner) }

    suspend fun likedRows(owner: String, list: MusicPlaylistSummary, reader: QqLikedReader,
                          update: suspend (List<Track>) -> Unit) {
        require(list.dirId == 201)
        val api = QQMusicPlaylistClient({ requireOwner(owner) })
        reader.readVerified({ offset, size ->
            val page = api.pageAt(list, offset, size)
            val rows = withContext(Dispatchers.Default) { page.tracks.map { it.nightTrack(owner) } }
            if (!owns(owner)) throw IOException("QQ Music session changed")
            LikedPage(rows, page.rawCount, page.total, page.hasMore, page.songIds)
        }, update)
    }

    suspend fun songs(owner: String, list: MusicPlaylistSummary, update: (List<Track>) -> Unit) {
        val api = QQMusicPlaylistClient({ requireOwner(owner) })
        var loaded = 0
        val reported = api.readPlaylistSongs(owner, list) { rows ->
            if (!owns(owner)) throw IOException("QQ Music session changed")
            loaded = rows.size
            update(rows)
        }
        if (loaded != list.trackCount || reported != loaded.toLong()) {
            // Counts only. Do not log identifiers, content, user names or server response bodies.
            android.util.Log.i("NightWaveQQ", "Playlist counts: catalog=" + list.trackCount +
                " detail=" + reported + " loaded=" + loaded)
        }
    }

    // Called on Media3's loader thread, never while browsing or pre-syncing a library.
    suspend fun playable(track: Track, requested: AudioQualityTier): PlaybackResolution.Playable {
        val owner = track.sourceId
        try {
            val client = QQMusicPlaybackVkeyClient({ requireOwner(owner) })
            val media = client.resolve(track.providerTrack(), requested)
            if (media is PlaybackResolution.Playable && owns(owner) &&
                media.url.toHttpUrlOrNull()?.let(MeloXHttpClient::trusted) == true) return media
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Do not propagate account or URL details to the Android media session.
        }
        throw IOException("QQ Music: unavailable for this account")
    }
}

internal data class QqShelf(val name: String = "", val lists: List<MusicPlaylistSummary> = emptyList(),
                            val avatar: String? = null, val benefits: MusicBenefits? = null,
                            val saved: List<MusicPlaylistSummary> = emptyList(),
                            val albums: List<QqCard> = emptyList(), val artists: List<QqCard> = emptyList(),
                            val issues: Map<QqGroup, QqReadIssue> = emptyMap(),
                            val directoryIssue: QqReadIssue? = null) {
    val missing get() = issues.keys
}

internal fun readQqIdentity(owner: String, raw: String): QqShelf {
    if (!owner.startsWith(QQ_PREFIX) || raw.isBlank()) return QqShelf()
    val record = try { JSONObject(raw) } catch (_: Exception) { return QqShelf() }
    if (record.opt("owner") != owner) return QqShelf()
    return QqShelf(name = (record.opt("name") as? String).orEmpty().trim().take(160),
        avatar = (record.opt("avatar") as? String)?.let(::offlineQqAvatar))
}

private fun offlineQqAvatar(raw: String): String? {
    if (raw.length > 2048) return null
    val url = qqAvatar(raw)?.toHttpUrlOrNull() ?: return null
    if (url.queryParameterNames.any { key ->
            listOf("token", "cookie", "ticket", "skey", "auth", "session").any { key.contains(it, true) }
        }) return null
    return url.newBuilder().fragment(null).build().toString()
}

internal fun qqAvatar(value: String): String? {
    val url = (if (value.startsWith("//")) "https:$value" else value).toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    return url.toString().takeIf {
        listOf("qq.com", "qlogo.cn", "qpic.cn", "gtimg.cn", "qqmusic.cn").any {
            url.host == it || url.host.endsWith(".$it")
        }
    }
}
internal data class Slice<T>(val items: List<T>, val total: Long?, val more: Boolean? = null)

internal suspend fun QQMusicPlaylistClient.readPlaylistSongs(
    owner: String, list: MusicPlaylistSummary, publish: (List<Track>) -> Unit
): Long? {
    val strict = list.dirId == 201
    // detail() falls back to trackCount when total_song_num is absent. A stale directory
    // estimate must not stop a full page early or invalidate a genuine new end of likes.
    val request = if (strict) list.copy(trackCount = null) else list
    var reported: Long? = null
    collectPages(SONG_PAGE, { page ->
        val data = detail(request, page, SONG_PAGE)
        reported = data.total ?: reported
        val songs = withContext(Dispatchers.Default) { data.tracks.map { it.nightTrack(owner) } }
        Slice(songs, data.total, data.hasMore)
    }, { it.id }, keepRepeats = true, strict = strict, publish = publish)
    return reported
}

// Slice by upstream offsets, not accepted row count (duplicates and unavailable items exist).
internal suspend fun <T> collectPages(
    limit: Int, fetch: suspend (Int) -> Slice<T>, id: (T) -> String,
    keepRepeats: Boolean = false, strict: Boolean = false, publish: (List<T>) -> Unit
) {
    val rows = mutableListOf<T>()
    val ids = hashSetOf<String>()
    val pages = hashSetOf<List<String>>()
    var knownTotal: Long? = null
    var page = 1
    while (true) {
        currentCoroutineContext().ensureActive()
        val slice = fetch(page)
        currentCoroutineContext().ensureActive()
        val before = rows.size
        val total = slice.total ?: knownTotal
        val more = slice.more ?: (total?.let { page.toLong() * limit < it } ?: (slice.items.size >= limit))
        if (strict) {
            // Likes are a set. A shifted or partially overlapping page can fill the
            // advertised count while omitting a song, even if no whole page repeats.
            if (slice.items.any { !ids.add(id(it)) }) throw IOException("Repeated QQ liked song")
            if (knownTotal != null && total != knownTotal) throw IOException("QQ playlist changed during read")
            knownTotal = total
            val count = before.toLong() + slice.items.size
            // Pagination uses fixed offsets. A short nonterminal page leaves a gap.
            val inconsistent = total != null && (if (more) count >= total else count != total)
            if (inconsistent || slice.items.size > limit || (more && slice.items.size < limit) ||
                (count == 0L && total == null && slice.more == null))
                throw IOException("Incomplete QQ playlist")
            rows.addAll(slice.items)
        } else if (keepRepeats) {
            // Entries in a playlist are ordered occurrences, not a set of song IDs.
            // A looping server can return a whole previous page for another offset.
            if (!pages.add(slice.items.map(id))) return
            rows.addAll(slice.items)
        } else {
            slice.items.filterTo(rows) { ids.add(id(it)) }
        }
        if (page == 1 || before != rows.size) publish(rows.toList())
        if (!more || slice.items.isEmpty() || before == rows.size) return
        page++
    }
}

internal fun MusicTrack.nightTrack(owner: String): Track {
    val meta = providerMetadata as? ProviderTrackMetadata.QQMusic
    val mid = meta?.songMid ?: id.value
    return Track(id = QQ_PREFIX + trackId(owner, mid), sourceId = owner, remoteId = mid,
        path = meta?.mediaMid ?: mid, title = title, artist = artists.joinToString(" / ") { it.name },
        album = album?.name.orEmpty(), duration = durationMs ?: 0L,
        cover = artworkUrl.orEmpty().takeIf { it.startsWith("https://") }.orEmpty(),
        metadataKey = qqKey(meta))
}

internal fun Track.providerTrack() = MusicTrack(
    id = MusicResourceId(MusicSource.QQMusic, remoteId), title = title,
    artists = listOf(MusicArtistRef(name = artist)), durationMs = duration,
    providerMetadata = ProviderTrackMetadata.QQMusic(remoteId, path.ifBlank { null }, metadataKey.substringBefore('|').toLongOrNull(), qqRefs().type)
)
