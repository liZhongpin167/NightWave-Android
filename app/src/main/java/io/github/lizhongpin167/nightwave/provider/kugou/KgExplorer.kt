package io.github.lizhongpin167.nightwave.provider.kugou

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import com.musicone.source.kugou.NightWaveAccount
import com.musicone.source.sdk.*
import kotlinx.coroutines.*

internal val LocalKgExplorer = staticCompositionLocalOf<KgExplorer?> { null }

internal sealed interface KgTarget {
    data object Recent : KgTarget
    data object Radio : KgTarget
    data class Similar(val song: SourceTrackDetails) : KgTarget
    data class Detail(val ref: SourceEntityRef) : KgTarget
    data class Albums(val artist: SourceEntityRef) : KgTarget
    data class Playlist(val item: KgItem) : KgTarget
    data class Artists(val choices: List<SourceEntityRef>) : KgTarget
    data class Find(val term: String, val kind: SourceSearchKind) : KgTarget
}

internal fun SourceEntityRef.kgId(): String? {
    if (kind != "artist" && kind != "album") return null
    return id.removePrefix("kugou-$kind:").removePrefix("$kind:")
        .takeIf { s -> s.all { it in '0'..'9' } && (s.toLongOrNull() ?: 0) > 0 }
}

internal fun kgArtists(song: SourceTrackDetails): KgTarget {
    val refs = song.artists.filter { it.kind == "artist" && it.kgId() != null }.distinctBy { it.kgId() }
    if (refs.size == 1) return KgTarget.Detail(refs.single())
    if (refs.isNotEmpty()) return KgTarget.Artists(refs)
    // Without an ID, never silently choose the first result or confuse a duet with one artist.
    val names = song.artistsText.split("、", " / ", " & ", " feat. ", "，", ", ")
        .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    if (names.size > 1) return KgTarget.Artists(names.map { SourceEntityRef("", it, "artist") })
    return KgTarget.Find(song.artistsText, SourceSearchKind.ARTIST)
}

internal fun kgAlbum(song: SourceTrackDetails): KgTarget {
    val name = song.album.ifBlank { song.track.title }
    val ref = song.albumRef?.takeIf { it.kind == "album" && it.kgId() != null }
        ?: SourceEntityRef(song.albumId, name, "album")
    return if (ref.kgId() != null) KgTarget.Detail(ref)
        else KgTarget.Find(name, SourceSearchKind.ALBUM)
}

internal const val KG_DETAIL = "kg:entity:"

internal fun kgArtistTravel(page: KgExplorerPage?, parent: String): Boolean =
    page != null && page.parent == parent && (page.target as? KgTarget.Detail)?.ref?.kind == "artist"

internal fun KgItem.destination(): KgTarget? {
    val child = children?.takeIf { it.collection > 0 } ?: return null
    return when (child.kind) {
        KgKind.PLAYLIST -> KgTarget.Playlist(this)
        KgKind.ARTIST, KgKind.ALBUM -> KgTarget.Detail(SourceEntityRef(child.collection.toString(), title,
            if (child.kind == KgKind.ARTIST) "artist" else "album"))
        else -> null
    }
}

internal class KgTrail {
    private val pages = mutableStateListOf<KgExplorerPage>()
    private var serial = 0L
    private var leaving by mutableStateOf<KgExplorerPage?>(null)
    val current get() = pages.lastOrNull()
    fun here(route: String) = pages.lastOrNull { it.route == route } ?: leaving?.takeIf { it.route == route }
    fun push(target: KgTarget, parent: String, player: Boolean, art: String, origin: String?): KgExplorerPage? {
        if (target == current?.target && parent == current?.route) return null
        if (!parent.startsWith(KG_DETAIL)) pages.clear()
        else if (parent != current?.route) return null
        leaving = null
        if (pages.size >= 16) {
            val oldest = pages.removeAt(0)
            pages.first().parent = oldest.parent
            pages.first().fromPlayer = oldest.fromPlayer
        }
        val page = KgExplorerPage(target, KG_DETAIL + (++serial), parent, player, art, origin)
        pages.add(page)
        return page
    }
    fun pop(route: String) {
        if (current?.route == route) leaving = pages.removeAt(pages.lastIndex)
    }
    fun clear() {
        leaving = current
        pages.clear()
    }
}

internal class KgExplorer(val playback: KgPlayback, val model: io.github.lizhongpin167.nightwave.ui.PlayerModel,
                          val visit: (KgTarget, String, String?) -> Unit) {
    var picker by mutableStateOf<KgTarget.Artists?>(null)
    fun open(target: KgTarget, art: String = "", origin: String? = null) {
        picker = target as? KgTarget.Artists
        if (picker == null) visit(target, art, origin)
    }
    fun artist(song: SourceTrackDetails) = open(kgArtists(song))
    fun back() { picker = null }
}

private data class ResultPage(
    val songs: List<SourceTrackDetails> = emptyList(),
    val links: List<SourceEntity> = emptyList(),
    val next: String? = null,
    val radio: SourcePayload? = null
)

private fun List<SourceCollection>.albumLinks(owner: String): List<SourceEntity> = mapNotNull { row ->
    if (row.identity.accountId != null && row.identity.accountId != owner) return@mapNotNull null
    val ref = SourceEntityRef(row.identity.remoteId, row.title, "album")
    if (ref.kgId() == null) return@mapNotNull null
    SourceEntity(ref, row.subtitle, row.artwork)
}

internal class KgExplorerPage(val target: KgTarget, val route: String = "", var parent: String = "",
                             var fromPlayer: Boolean = false, val art: String = "", val origin: String? = null) {
    val scroll by lazy { LazyListState() }
    val releases by lazy { LazyListState() }
    val albums: KgExplorerPage? by lazy {
        (target as? KgTarget.Detail)?.ref?.takeIf { it.kind == "artist" }?.let { KgExplorerPage(KgTarget.Albums(it)) }
    }
    var expandedBio by mutableStateOf(false)
    var profile by mutableStateOf<SourceEntity?>(null); private set
    var songs by mutableStateOf<List<SourceTrackDetails>>(emptyList()); private set
    var links by mutableStateOf<List<SourceEntity>>(emptyList()); private set
    var loading by mutableStateOf(false); private set
    var failed by mutableStateOf(false); private set
    var requested by mutableIntStateOf(1); private set
    private var completed = 0
    private var cursor: String? by mutableStateOf(null)
    private var continuation: SourcePayload? = null
    private val seen = mutableSetOf<String>()
    val more get() = cursor != null || target == KgTarget.Radio

    fun next() { if (!loading && (failed || more)) requested++ }

    // Profile and song list are independent: a missing biography must not hide playable rows.
    suspend fun loadProfile(source: KgPlayback, owner: String) {
        val ref = (target as? KgTarget.Detail)?.ref ?: return
        if (profile != null || source.owner() != owner) return
        try {
            val item = withContext(Dispatchers.IO) { source.account.entity(ref) }
            if (source.owner() == owner && ref.kind == item.reference.kind &&
                ref.kgId() != null && ref.kgId() == item.reference.kgId()) profile = item
        } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { /* Keep the named header. */ }
    }

    suspend fun load(source: KgPlayback, owner: String) {
        if (completed == requested || loading) return
        loading = true
        failed = false
        try {
            check(source.owner() == owner)
            val page = withContext(Dispatchers.IO) { fetch(source.account, owner) }
            check(source.owner() == owner && page.songs.all { it.track.identity.accountId == owner })
            songs = if (target == KgTarget.Radio) page.songs else songs + page.songs
            links = (links + page.links).distinctBy { it.reference.id.ifBlank { it.reference.name } }
            cursor = page.next?.takeIf { it.isNotBlank() && seen.add(it) }
            continuation = page.radio
            completed = requested
            if (target == KgTarget.Radio && songs.isNotEmpty()) scroll.scrollToItem(0)
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { failed = true }
        finally { loading = false }
    }

    private suspend fun fetch(client: NightWaveAccount, owner: String): ResultPage = when (val t = target) {
        is KgTarget.Playlist -> {
            val query = requireNotNull(t.item.children).also { require(it.kind == KgKind.PLAYLIST && it.collection > 0) }
            val number = cursor?.toInt() ?: 1
            val result = KugouCatalog().fetch(query, number)
            val rows = result.rows.mapNotNull { it.details(owner) }
            val repeated = rows.isNotEmpty() && songs.takeLast(rows.size) == rows
            ResultPage(if (repeated) emptyList() else rows,
                next = if (!repeated && result.more && number < KgQuery.MAX_PAGES) (number + 1).toString() else null)
        }
        KgTarget.Recent -> ResultPage(client.recent())
        KgTarget.Radio -> client.radio(continuation).let { ResultPage(it.tracks, radio = it.continuation) }
        is KgTarget.Similar -> {
            check(t.song.track.identity.accountId == owner)
            ResultPage(client.similar(t.song))
        }
        is KgTarget.Detail -> client.entityTracks(t.ref, cursor).let { ResultPage(it.items, next = it.nextCursor) }
        is KgTarget.Albums -> client.albums(t.artist, cursor).let {
            ResultPage(links = it.items.albumLinks(owner), next = it.nextCursor)
        }
        is KgTarget.Artists -> ResultPage(links = t.choices.map { SourceEntity(it) })
        is KgTarget.Find -> client.search(t.term, t.kind, cursor).let {
            ResultPage(links = it.entities + it.collections.albumLinks(owner), next = it.nextCursor)
        }
    }
}
