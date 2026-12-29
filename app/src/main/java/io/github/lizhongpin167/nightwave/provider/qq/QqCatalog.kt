// NightWave catalog adapter. Query contracts adapted from ShuiGongYU/Melodia, GPL-3.0:
// QqSearchService, QqArtistService, QqAlbumService, QqDiscoverService (f4959c756c71).
package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import io.github.lizhongpin167.nightwave.data.Track
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

internal enum class QqKind {
    SONG, ARTIST, ALBUM, PLAYLIST, LYRIC,
    DAILY, RADIO, RANKS, RANK, RECOMMENDED, NEW_SONGS, NEW_ALBUMS, ARTIST_ALBUMS, SIMILAR
}

internal data class QqCard(
    val id: String, val title: String, val cover: String = "", val subtitle: String = "",
    val numericId: Long = 0L
)

internal data class QqResult(
    val tracks: List<Track> = emptyList(),
    val artists: List<QqCard> = emptyList(),
    val albums: List<QqCard> = emptyList(),
    val playlists: List<MusicPlaylistSummary> = emptyList(),
    val ranks: List<QqCard> = emptyList(),
    val header: QqCard? = null,
    val more: Boolean = false
)

private const val PAGE = 30
private const val CHART = "musicToplist.ToplistInfoServer"
private val midPattern = Regex("[a-zA-Z0-9_-]{1,128}")
private val highlights = Regex("</?(?:em|strong|highlight|font|b|emphasis)(?:\\s[^>]*)?>", RegexOption.IGNORE_CASE)

private fun JSONObject.text(vararg keys: String): String {
    for (key in keys) {
        val value = opt(key)
        if (value !is String && value !is Number) continue
        val plain = value.toString().replace(highlights, "").trim()
        if (plain.isNotEmpty() && plain != "null") return plain
    }
    return ""
}

private fun JSONObject.number(vararg keys: String): Long =
    keys.firstNotNullOfOrNull { k -> optLong(k, 0).takeIf { it > 0 } } ?: 0L

private fun JSONObject.rows(key: String): List<JSONObject> {
    val list = optJSONArray(key) ?: return emptyList()
    return (0 until list.length()).mapNotNull(list::optJSONObject)
}

private fun params(vararg fields: Pair<String, Any>) = JSONObject().apply {
    for ((key, value) in fields) put(key, value)
}

private fun String.imageUrl(): String {
    val url = when {
        startsWith("//") -> "https:$this"
        startsWith("http://") -> "https://" + removePrefix("http://")
        else -> this
    }
    return url.takeIf { it.startsWith("https://") }.orEmpty()
}

private fun cover(mid: String, type: String): String =
    if (midPattern.matches(mid)) "https://y.gtimg.cn/music/photo_new/" + type + "R300x300M000$mid.jpg" else ""

internal fun qqArtistCard(item: JSONObject, allowUnnamed: Boolean = false): QqCard? {
    val mid = item.text("singer_mid", "singerMid", "singerMID", "singermid", "mid", "MID", "SingerMid", "SingerMID", "Mid")
    val title = item.text("name", "Name", "singerName", "singer_name", "singername", "title", "SingerName")
    if (!midPattern.matches(mid) || (!allowUnnamed && title.isEmpty())) return null
    val pic = item.text("AvatarUrl", "avatarUrl", "pic", "picUrl", "singerPic").imageUrl()
    return QqCard(mid, title, pic.ifBlank { cover(mid, "T001") },
        numericId = item.number("singer_id", "singerId", "singerID", "id"))
}

private fun JSONObject.singerList(): List<JSONObject> =
    rows("singer").ifEmpty { rows("singers") }.ifEmpty { rows("singerList") }.ifEmpty { rows("v_singer") }.ifEmpty { rows("singer_list") }

private fun JSONObject.singerNames(): String = singerList().mapNotNull {
    it.text("name", "singerName", "singer_name", "Name").ifBlank { null }
}.joinToString(" / ").ifBlank { text("singerName", "singer_name", "singer") }

internal fun qqAlbumCard(item: JSONObject, allowUnnamed: Boolean = false): QqCard? {
    val mid = item.text("albumMid", "albumMID", "album_mid", "albummid", "mid", "MID", "AlbumMid", "AlbumMID")
    val number = item.number("albumID", "albumId", "albumid", "id", "album_id", "AlbumId", "AlbumID")
    val title = item.text("albumName", "albumname", "album_name", "name", "title", "AlbumName", "Name")
    val id = mid.takeIf { midPattern.matches(it) } ?: number.takeIf { it > 0 }?.toString() ?: return null
    if (!allowUnnamed && title.isEmpty()) return null
    val pic = item.text("pic", "picUrl", "cover", "coverUrl", "albumPic").imageUrl()
    return QqCard(id, title, pic.ifBlank { cover(mid.ifBlank { item.text("pmid") }, "T002") },
        item.singerNames().ifBlank { item.text("publishDate", "time_public", "release_time") }, number)
}

private fun JSONObject.chartCard(): QqCard? {
    val id = number("topId")
    val title = text("title")
    if (id == 0L || id == 201L || title.isEmpty()) return null // 201 is a video chart.
    return QqCard(id.toString(), title, text("frontPicUrl", "headPicUrl", "musichallPicUrl").imageUrl(),
        text("updateTips", "updateTime"), id)
}

private fun hasMore(offset: Int, received: Int, total: Int, limit: Int = PAGE): Boolean =
    received > 0 && if (total > 0) offset + received < total else received >= limit

/** A page is always one server page. Only detail pages need a second, optional header read. */
internal class QqCatalog(
    private val read: suspend (String, String, JSONObject) -> JSONObject,
    private val asTrack: (JSONObject) -> Track?,
    private val asPlaylist: (JSONObject) -> MusicPlaylistSummary?
) {
    constructor(gateway: QqGateway) : this(gateway::call, gateway::track, gateway::playlist)

    private fun tracks(raw: List<JSONObject>) = raw.mapNotNull {
        asTrack(it.optJSONObject("songInfo") ?: it.optJSONObject("Track") ?: it)
    }

    private fun songs(data: JSONObject): QqResult {
        val raw = data.rows("songlist").ifEmpty { data.rows("cdlist").firstOrNull()?.rows("songlist").orEmpty() }
        return QqResult(tracks = tracks(raw))
    }

    private fun Track.radioId() = metadataKey.substringBefore('|').toLongOrNull()?.takeIf { it > 0 }

    // Fetch fresh picks using the initial station request each time. The locally
    // displayed IDs are not a page cursor and must not be reported as tracks played.
    private suspend fun radioBatch(): List<Track> {
        val data = read("music.radioProxy.MbTrackRadioSvr", "get_radio_track",
            params("id" to 99, "num" to 20, "from" to 0, "scene" to 0, "song_ids" to JSONArray()))
        return tracks(data.rows("tracks").ifEmpty { data.rows("songlist") })
    }

    // Radio can return only five rows despite num=20. Publish each batch on the caller's
    // context. A stalled or failed request must not erase earlier results or alter playback.
    suspend fun extendRadio(initial: List<Track>, publish: (List<Track>) -> Unit): Boolean {
        val rows = initial.toMutableList()
        val mids = initial.mapTo(hashSetOf()) { it.remoteId.ifBlank { it.id } }
        val ids = initial.mapNotNullTo(hashSetOf()) { it.radioId() }
        repeat(5) { index ->
            if (index > 0) kotlinx.coroutines.delay(800)
            currentCoroutineContext().ensureActive()
            val batch = withContext(Dispatchers.IO) { radioBatch() }
            currentCoroutineContext().ensureActive()
            val previous = rows.size
            for (track in batch) {
                val mid = track.remoteId.ifBlank { track.id }
                val numeric = track.radioId()
                if (mid in mids || (numeric != null && numeric in ids)) continue
                mids.add(mid)
                numeric?.let(ids::add)
                rows.add(track)
            }
            if (rows.size == previous) return false
            publish(rows.toList())
            if (rows.size - initial.size >= 20) return true
        }
        return true
    }

    suspend fun load(kind: QqKind, query: String = "", id: String = "", page: Int = 1): QqResult =
        withContext(Dispatchers.IO) {
            require(page in 1..(Int.MAX_VALUE / PAGE))
            val offset = (page - 1) * PAGE
            val key = id.trim()
            when (kind) {
                QqKind.SONG, QqKind.LYRIC, QqKind.PLAYLIST -> search(kind, query, page)
                QqKind.ALBUM, QqKind.ARTIST -> if (key.isEmpty()) search(kind, query, page)
                    else detail(kind, key, offset)
                QqKind.ARTIST_ALBUMS -> artistAlbums(key, offset)
                QqKind.SIMILAR -> {
                    require(midPattern.matches(key))
                    val data = read("music.SimilarSingerSvr", "GetSimilarSingerList",
                        params("singerMid" to key, "number" to 20))
                    QqResult(artists = data.rows("singerlist").mapNotNull(::qqArtistCard).distinctBy { it.id })
                }
                QqKind.DAILY -> songs(read("music.srfDissInfo.aiDissInfo", "uniform_get_Dissinfo",
                    params("dirid" to 202, "optype" to 3, "tag" to 1, "userinfo" to 0, "pic_dpi" to 300)))
                QqKind.RADIO -> QqResult(tracks = radioBatch())
                QqKind.RANKS -> {
                    val groups = read(CHART, "GetAll", JSONObject()).rows("group")
                    QqResult(ranks = groups.flatMap { it.rows("toplist") }
                        .mapNotNull { it.chartCard() }.distinctBy { it.id })
                }
                QqKind.RANK -> chart(key, offset)
                QqKind.RECOMMENDED -> recommended(offset)
                QqKind.NEW_SONGS -> songs(read("newsong.NewSongServer", "get_new_song_info", params("type" to 5)))
                QqKind.NEW_ALBUMS -> {
                    val data = read("newalbum.NewAlbumServer", "get_new_album_info",
                        params("area" to 1, "num" to PAGE, "start" to offset))
                    albums(data, "albums", offset)
                }
            }
        }

    suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        val term = query.trim()
        val p = params("search_id" to searchId())
        val hints = if (term.isEmpty()) {
            read("music.musicsearch.HotkeyService", "GetHotkeyForQQMusicMobile", p)
                .rows("vec_hotkey").map { it.text("query", "title") }
        } else {
            read("music.smartboxCgi.SmartBoxCgi", "GetSmartBoxResult",
                p.put("query", term).put("num_per_page", 0).put("page_idx", 0))
                .rows("items").map { it.text("hint", "hint_hilight") }
        }
        hints.filter(String::isNotBlank).distinct()
    }

    private fun searchId() = Random.nextLong(1L, Long.MAX_VALUE).toString()

    private suspend fun search(kind: QqKind, query: String, page: Int): QqResult {
        val term = query.trim()
        if (term.isEmpty()) return QqResult()
        val (type, key) = when (kind) {
            QqKind.SONG -> 0 to "item_song"
            QqKind.ARTIST -> 1 to "singer"
            QqKind.ALBUM -> 2 to "item_album"
            QqKind.PLAYLIST -> 3 to "item_songlist"
            QqKind.LYRIC -> 7 to "item_song"
            else -> error("Not searchable")
        }
        val data = read("music.search.SearchCgiService", "DoSearchForQQMusicMobile", params(
            "searchid" to searchId(), "query" to term, "search_type" to type, "num_per_page" to PAGE,
            "page_num" to page, "highlight" to false, "grp" to true, "selectors" to JSONObject(),
            "vec_selectors" to JSONArray()))
        val meta = data.optJSONObject("meta")
        val body = data.optJSONObject("body") ?: return QqResult()
        val rows = body.rows(key)
        val count = body.optJSONArray(key)?.length() ?: 0
        val total = meta?.optInt("sum", meta.optInt("estimate_sum", 0)) ?: 0
        val next = meta?.optInt("nextpage", Int.MIN_VALUE) ?: Int.MIN_VALUE
        val more = if (next != Int.MIN_VALUE) count > 0 && next > 0
            else hasMore((page - 1) * PAGE, count, total)
        return when (kind) {
            QqKind.ARTIST -> QqResult(artists = rows.mapNotNull(::qqArtistCard).distinctBy { it.id }, more = more)
            QqKind.ALBUM -> QqResult(albums = rows.mapNotNull(::qqAlbumCard).distinctBy { it.id }, more = more)
            QqKind.PLAYLIST -> QqResult(playlists = rows.mapNotNull(::playlist).distinctBy { it.id }, more = more)
            // The lyric query returns playable song matches. Don't persist search snippets as lyrics.
            else -> QqResult(tracks = tracks(rows), more = more)
        }
    }

    private fun playlist(raw: JSONObject): MusicPlaylistSummary? {
        val item = raw.optJSONObject("Playlist") ?: raw
        val base = item.optJSONObject("basic") ?: item
        val id = base.number("tid", "dissid", "disstid", "id", "playlistId")
        val title = base.text("title", "dissname", "name", "dirName")
        if (id == 0L || title.isEmpty()) return null
        val card = params("id" to id, "title" to title)
        val nested = base.optJSONObject("cover")
        val coverUrl = base.text("imgurl", "picurl", "picUrl", "logo", "coverUrl", "bigpicUrl", "cover")
            .ifBlank { nested?.text("big_url", "medium_url", "default_url", "small_url").orEmpty() }
        val creator = base.optJSONObject("creator")?.text("nick", "name", "nickname").orEmpty()
            .ifBlank { base.text("nick", "nickname", "creatorNick") }
        card.put("picurl", coverUrl.imageUrl()).put("nick", creator).put("description", base.text("desc", "description"))
        base.text("song_count", "songnum", "songNum", "song_cnt").toIntOrNull()?.let { card.put("songnum", it) }
        base.text("play_cnt", "playCnt", "listennum").toLongOrNull()?.let { card.put("playCnt", it) }
        return asPlaylist(card)
    }

    private suspend fun recommended(offset: Int): QqResult {
        val data = read("music.playlist.PlaylistSquare", "GetRecommendFeed", params("From" to offset, "Size" to PAGE))
        val rows = data.rows("List")
        return QqResult(playlists = rows.mapNotNull(::playlist).distinctBy { it.id },
            more = rows.isNotEmpty() && (data.optBoolean("HasMore") || data.optInt("HasMore") > 0))
    }

    private suspend fun chart(id: String, offset: Int): QqResult {
        val number = id.toLongOrNull()
        require(number != null && number > 0 && number != 201L)
        val data = read(CHART, "GetDetail",
            params("topId" to number, "offset" to offset, "num" to PAGE, "period" to ""))
        val info = data.optJSONObject("data")
        val count = data.optJSONArray("songInfoList")?.length() ?: 0
        val total = info?.optInt("totalNum", 0) ?: 0
        return QqResult(tracks = tracks(data.rows("songInfoList")), header = info?.chartCard(),
            more = hasMore(offset, count, total))
    }

    private suspend fun artistAlbums(mid: String, offset: Int): QqResult {
        require(midPattern.matches(mid))
        val data = read("music.musichallAlbum.AlbumListServer", "GetAlbumList", singerParams(mid, offset))
        return albums(data, "albumList", offset)
    }

    private fun albums(data: JSONObject, key: String, offset: Int) =
        QqResult(albums = data.rows(key).mapNotNull(::qqAlbumCard).distinctBy { it.id },
            more = hasMore(offset, data.optJSONArray(key)?.length() ?: 0, data.optInt("total")))

    private fun singerParams(mid: String, offset: Int) =
        params("singerMid" to mid, "order" to 1, "number" to PAGE, "begin" to offset)

    // The two album operations spell "Mid" differently. Keep IDs numeric only for numeric-only references.
    private fun albumParams(id: String, detail: Boolean): JSONObject {
        val number = id.toLongOrNull()?.takeIf { it > 0 }
        return if (number != null) params("albumId" to number)
            else params((if (detail) "albumMId" else "albumMid") to id)
    }

    private suspend fun detail(kind: QqKind, id: String, offset: Int): QqResult = coroutineScope {
        require(midPattern.matches(id))
        val artist = kind == QqKind.ARTIST
        // Supplementary artwork or biography errors must not hide a successful song page.
        val header = if (offset != 0) null else async {
            try {
                if (artist) artistInfo(id) else albumInfo(id)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: IOException) {
                null
            } catch (_: org.json.JSONException) {
                null
            }
        }
        val data = if (artist) {
            read("musichall.song_list_server", "GetSingerSongList", singerParams(id, offset))
        } else {
            read("music.musichallAlbum.AlbumSongList", "GetAlbumSongList",
                albumParams(id, detail = false).put("begin", offset).put("num", PAGE).put("order", 2))
        }
        val count = data.optJSONArray("songList")?.length() ?: 0
        val result = header?.await() ?: QqResult()
        result.copy(tracks = tracks(data.rows("songList")), more = hasMore(offset, count, data.optInt("totalNum")))
    }

    private suspend fun artistInfo(id: String): QqResult {
        val data = read("music.musichallSinger.SingerInfoInter", "GetSingerDetail", params(
            "singer_mids" to JSONArray().put(id), "group_singer" to true, "wiki_singer" to true,
            "ex_singer" to true, "pic" to true, "photos" to true))
        val first = data.rows("singer_list").firstOrNull() ?: return QqResult()
        val basic = first.optJSONObject("basic_info") ?: return QqResult()
        val name = basic.text("name", "singerName")
        if (name.isEmpty()) return QqResult()
        val artwork = first.optJSONObject("pic")?.text("big_black", "big_white", "pic").orEmpty().imageUrl()
        val info = first.optJSONObject("ex_info")?.text("desc", "foreign_name").orEmpty()
        return QqResult(header = QqCard(id, name, artwork.ifBlank { cover(id, "T001") }, info,
            numericId = basic.number("singer_id", "id")))
    }

    private suspend fun albumInfo(id: String): QqResult {
        val data = read("music.musichallAlbum.AlbumInfoServer", "GetAlbumDetail", albumParams(id, detail = true))
        val basic = data.optJSONObject("basicInfo") ?: return QqResult()
        val singers = data.optJSONObject("singer")?.singerList().orEmpty().ifEmpty { data.singerList() }
        val artists = singers.mapNotNull(::qqArtistCard).distinctBy { it.id }
        val name = basic.text("albumName", "name", "title")
        val mid = basic.text("albumMid", "albumMID").ifBlank { id }
        val number = basic.number("albumID", "albumId").takeIf { it > 0 } ?: id.toLongOrNull() ?: 0L
        val artistNames = singers.map { it.text("singerName", "name") }.filter { it.isNotBlank() }.joinToString(" / ")
        val subtitle = listOf(artistNames, basic.text("publishDate", "time_public"))
            .filter { it.isNotBlank() }.joinToString(" · ")
        val header = if (name.isEmpty()) null else QqCard(mid, name, cover(mid, "T002"), subtitle, number)
        return QqResult(header = header, artists = artists)
    }
}
