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

    @Synchronized fun accept(approvedGrant: String): String {
        val session = QQMusicSessionStore.parse(approvedGrant)
        check(session.isLoggedIn)
        val owner = QQ_PREFIX + UUID.randomUUID()
        val saved = JSONObject().put("owner", owner).put("grant", approvedGrant)
        secrets.saveMusicToken(SLOT, saved.toString())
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
    }

    private fun requireOwner(owner: String): QQMusicSession =
        load()?.takeIf { it.owner == owner }?.session ?: throw IOException("Sign in to QQ Music")

    fun gateway(owner: String): QqGateway = QqGateway(owner) { requireOwner(owner) }

    suspend fun songs(owner: String, list: MusicPlaylistSummary, update: (List<Track>) -> Unit) {
        val api = QQMusicPlaylistClient({ requireOwner(owner) })
        var reported: Long? = null
        var loaded = 0
        collectPages(SONG_PAGE, { page ->
            val data = api.detail(list, page, SONG_PAGE)
            reported = data.total
            val songs = withContext(Dispatchers.Default) { data.tracks.map { it.nightTrack(owner) } }
            Slice(songs, data.total, data.hasMore)
        }, { it.id }, keepRepeats = true) { rows ->
            loaded = rows.size
            if (owns(owner)) update(rows)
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
                            val missing: Set<QqGroup> = emptySet())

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

// Slice by upstream offsets, not accepted row count (duplicates and unavailable items exist).
internal suspend fun <T> collectPages(
    limit: Int, fetch: suspend (Int) -> Slice<T>, id: (T) -> String,
    keepRepeats: Boolean = false, publish: (List<T>) -> Unit
) {
    val rows = mutableListOf<T>()
    val ids = hashSetOf<String>()
    val pages = hashSetOf<List<String>>()
    var page = 1
    while (true) {
        currentCoroutineContext().ensureActive()
        val slice = fetch(page)
        currentCoroutineContext().ensureActive()
        val before = rows.size
        if (keepRepeats) {
            // Entries in a playlist are ordered occurrences, not a set of song IDs.
            // A looping server can return a whole previous page for another offset.
            if (!pages.add(slice.items.map(id))) return
            rows.addAll(slice.items)
        } else {
            slice.items.filterTo(rows) { ids.add(id(it)) }
        }
        if (page == 1 || before != rows.size) publish(rows.toList())
        val more = slice.more ?: (slice.total?.let { page.toLong() * limit < it } ?: (slice.items.size >= limit))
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
