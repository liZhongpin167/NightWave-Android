// MiMo Music 1.3.1 / MeloX-Android, GPL-3.0. NightWave 2026-12-25: see THIRD_PARTY_NOTICES.md.
package com.lladlam.melox.core.provider.qqmusic

import com.lladlam.melox.core.music.model.MusicAlbumRef
import com.lladlam.melox.core.music.model.MusicArtistRef
import com.lladlam.melox.core.music.model.MusicPlaylistDetail
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.music.model.MusicTrack
import com.lladlam.melox.core.music.model.ProviderTrackMetadata
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The service indexes raw songlist slots, including unavailable entries and repeated MIDs. */
internal data class QQPlaylistPage(
    val summary: MusicPlaylistSummary,
    val tracks: List<MusicTrack>,
    val rawCount: Int,
    val total: Long?,
    val hasMore: Boolean?,
)

class QQMusicPlaylistClient(
    private val sessionProvider: () -> QQMusicSession,
    httpClient: OkHttpClient = com.lladlam.melox.core.network.MeloXHttpClient.shared,
) {
    // The private directory request carries the web session; never replay it at a redirect.
    private val transport by lazy { httpClient.newBuilder().followRedirects(false).build() }

    suspend fun detail(
        playlist: MusicPlaylistSummary,
        page: Int = 1,
        pageSize: Int = 100,
    ): MusicPlaylistDetail {
        val size = pageSize.coerceIn(1, 200)
        val offset = (page.coerceAtLeast(1) - 1L) * size
        if (offset > Int.MAX_VALUE - size) throw IOException("Invalid playlist offset")
        val result = pageAt(playlist, offset.toInt(), size)
        val total = result.total ?: playlist.trackCount?.toLong()
        if (result.tracks.size != result.rawCount) {
            if (playlist.dirId == 201) throw IOException("Incomplete QQ liked tracks")
            android.util.Log.i("NightWaveQQ", "Entries missing track metadata: " + (result.rawCount - result.tracks.size))
        }
        if (offset == 0L && result.tracks.isEmpty() && (total ?: 0L) > 0L)
            throw IOException("Missing first playlist page")
        return MusicPlaylistDetail(
            summary = result.summary,
            tracks = result.tracks,
            total = total,
            hasMore = if (playlist.dirId == 201) result.hasMore else null,
        )
    }

    /** Exact upstream offset. Neither a catalog estimate nor a filtered row count is a cursor. */
    internal suspend fun pageAt(
        playlist: MusicPlaylistSummary,
        offset: Int,
        pageSize: Int = 100,
    ): QQPlaylistPage = withContext(Dispatchers.IO) {
        require(playlist.id.source == MusicSource.QQMusic)
        require(pageSize in 1..200 && offset in 0..(Int.MAX_VALUE - pageSize))
        val liked = playlist.dirId == 201
        // Likes belong to the current account's system directory, not a public diss.
        val playlistId = if (liked) 0L else {
            playlist.id.value.toLongOrNull()?.takeIf { it > 0 } ?: throw IOException("Invalid QQ playlist ID")
        }
        val data = postMusicu(
            module = "music.srfDissInfo.DissInfo",
            method = "CgiGetDiss",
            param = JSONObject()
                .put("disstid", playlistId)
                .put("dirid", if (liked) 201 else 0)
                .put("tag", true)
                .put("song_begin", offset)
                .put("song_num", pageSize)
                .put("userinfo", true)
                .put("orderlist", true)
                .put("onlysonglist", false),
        )
        val info = data.optJSONObject("dirinfo")
        val summary = info?.let(::parseSummary)?.copy(
            id = playlist.id, dirId = playlist.dirId, isEditable = playlist.isEditable,
        ) ?: playlist
        val total = if (data.isNull("total_song_num")) null else {
            data.opt("total_song_num")?.toString()?.toLongOrNull()?.takeIf { it >= 0L }
                ?: throw IOException("Invalid playlist total")
        }
        val songs = data.optJSONArray("songlist")
            ?: if (offset == 0 && total == 0L && data.isNull("songlist")) JSONArray()
            else throw IOException("Missing playlist entries")
        val tracks = buildList {
            for (index in 0 until songs.length()) {
                songs.optJSONObject(index)?.let(::parseTrack)?.let(::add)
            }
        }
        val more = if (data.isNull("hasmore")) null else {
            val flag = data.opt("hasmore")?.toString() ?: throw IOException("Missing playlist continuation")
            flag.toBooleanStrictOrNull() ?: flag.toIntOrNull()?.let { it != 0 }
                ?: throw IOException("Invalid playlist continuation")
        }
        QQPlaylistPage(summary, tracks, songs.length(), total, more)
    }

    private fun parseSummary(item: JSONObject): MusicPlaylistSummary? {
        val id = firstLong(item, "id", "tid", "dissid", "disstid").takeIf { it > 0 }?.toString()
            ?: firstString(item, "id", "tid", "dissid", "disstid").takeIf(String::isNotBlank)
            ?: return null
        val creator = item.optJSONObject("creator")
        return MusicPlaylistSummary(
            id = MusicResourceId(MusicSource.QQMusic, id),
            title = firstString(item, "title", "dissname", "name").ifBlank { "QQ音乐歌单" },
            artworkUrl = firstString(item, "picurl", "picUrl", "logo", "cover").takeIf(String::isNotBlank)?.let(::secureUrl),
            creatorName = creator?.let { firstString(it, "nick", "nickname", "name") }?.takeIf(String::isNotBlank),
            description = firstString(item, "desc", "description").takeIf(String::isNotBlank),
            trackCount = firstLong(item, "songnum", "songNum", "song_cnt").takeIf { it >= 0 }?.toInt(),
            playCount = firstLong(item, "listennum", "playCnt", "play_cnt").takeIf { it >= 0 },
        )
    }

    internal fun parseTrack(item: JSONObject): MusicTrack? {
        val songMid = sequenceOf(item.opt("mid"), item.opt("songmid"), item.optJSONObject("mid")?.opt("song"))
            .filterIsInstance<String>().map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.equals("null", ignoreCase = true) } ?: return null
        val title = firstString(item, "name", "title", "songname").ifBlank { "未知歌曲" }
        val singers = item.optJSONArray("singer") ?: item.optJSONArray("singers") ?: JSONArray()
        val artists = buildList {
            for (index in 0 until singers.length()) {
                val singer = singers.optJSONObject(index) ?: continue
                val name = firstString(singer, "name", "title")
                if (name.isBlank()) continue
                val mid = singer.optString("mid").takeIf(String::isNotBlank)
                add(MusicArtistRef(id = mid?.let { MusicResourceId(MusicSource.QQMusic, it) }, name = name))
            }
        }.ifEmpty { listOf(MusicArtistRef(name = "未知歌手")) }
        val album = item.optJSONObject("album")
        val albumMid = album?.optString("mid").orEmpty().ifBlank { item.optString("albummid") }
        val albumName = album?.let { firstString(it, "name", "title") }.orEmpty().ifBlank { item.optString("albumname") }
        val artwork = albumMid.takeIf(String::isNotBlank)?.let {
            "https://y.qq.com/music/photo_new/T002R300x300M000${it}.jpg?max_age=2592000"
        }
        val mediaMid = item.optJSONObject("file")?.optString("media_mid").orEmpty()
            .ifBlank { item.optString("media_mid") }
            .takeIf(String::isNotBlank)
        return MusicTrack(
            id = MusicResourceId(MusicSource.QQMusic, songMid),
            title = title,
            artists = artists,
            album = albumName.takeIf(String::isNotBlank)?.let {
                MusicAlbumRef(
                    id = albumMid.takeIf(String::isNotBlank)?.let { value -> MusicResourceId(MusicSource.QQMusic, value) },
                    name = it,
                    artworkUrl = artwork,
                )
            },
            artworkUrl = artwork,
            durationMs = firstLong(item, "interval", "duration").takeIf { it > 0 }?.times(1_000L),
            providerMetadata = ProviderTrackMetadata.QQMusic(
                songMid = songMid,
                mediaMid = mediaMid,
                numericSongId = firstLong(item, "id", "songid").takeIf { it > 0 },
                songType = item.optInt("type", 0),
            ),
        )
    }

    private fun postMusicu(module: String, method: String, param: JSONObject): JSONObject {
        val session = sessionProvider()
        val comm = if (param.getInt("dirid") == 201) {
            // Web CgiGetDiss keeps type (used by collection edits) separate from songtype.
            JSONObject().put("ct", 19).put("cv", 0).put("format", "json")
                .put("chid", "10003505").put("tmeAppID", "qqmusic").apply {
                    if (session.isLoggedIn) {
                        val loginType = session.cookie.split(';').asReversed().firstNotNullOfOrNull {
                            when (it.substringBefore('=').trim()) {
                                "loginType", "login_type" -> it.substringAfter('=', "").trim().toIntOrNull()
                                else -> null
                            }
                        } ?: if (session.musicKey.startsWith("W_X")) 1 else 2
                        put("qq", session.uin)
                        put("authst", session.musicKey)
                        put("tmeLoginType", loginType)
                    }
                }
        } else {
            val gtk = hash33(session.musicKey)
            JSONObject()
                .put("ct", 24)
                .put("cv", 4_747_474)
                .put("platform", "yqq.json")
                .put("chid", "0")
                .put("uin", session.uin.toLongOrNull() ?: 0L)
                .put("g_tk", gtk)
                .put("g_tk_new_20200303", gtk)
                .put("format", "json")
                .put("inCharset", "utf-8")
                .put("outCharset", "utf-8")
                .put("notice", 0)
                .put("need_new_code", 1)
        }
        val payload = JSONObject()
            .put("comm", comm)
            .put(
                "req_0",
                JSONObject()
                    .put("module", module)
                    .put("method", method)
                    .put("param", param),
            )
        val request = Request.Builder()
            .url("https://u.y.qq.com/cgi-bin/musicu.fcg")
            .header("User-Agent", DesktopUserAgent)
            .header("Referer", "https://y.qq.com/")
            .apply { if (session.cookie.isNotBlank()) header("Cookie", session.cookie) }
            .post(payload.toString().toRequestBody(JsonMediaType))
            .build()
        transport.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw QQServiceError(http = response.code)
            val root = try {
                JSONObject(response.body?.string() ?: throw IOException("Missing playlist response"))
            } catch (_: JSONException) {
                throw IOException("Invalid QQ playlist response")
            }
            root.checkCode()
            val req = root.optJSONObject("req_0") ?: throw IOException("Missing playlist result")
            req.checkCode(required = true)
            val data = req.optJSONObject("data") ?: throw IOException("Missing playlist data")
            data.checkCode()
            data.checkCode("subcode")
            return data
        }
    }

    private fun JSONObject.checkCode(field: String = "code", required: Boolean = false) {
        if (!required && !has(field)) return
        val code = opt(field)?.toString()?.toIntOrNull() ?: throw IOException("Invalid QQ playlist status")
        if (code != 0) throw QQServiceError(business = code)
    }

    private fun firstString(value: JSONObject, vararg keys: String): String =
        keys.asSequence().map(value::optString).firstOrNull(String::isNotBlank).orEmpty()

    private fun firstLong(value: JSONObject, vararg keys: String): Long =
        keys.asSequence().mapNotNull { key ->
            when (val raw = value.opt(key)) {
                is Number -> raw.toLong()
                is String -> raw.toLongOrNull()
                else -> null
            }
        }.firstOrNull() ?: -1L

    private fun secureUrl(value: String): String =
        if (value.startsWith("http://", true)) "https://${value.substringAfter("://")}" else value

    private fun hash33(value: String): Long {
        var hash = 5381L
        value.forEach { char ->
            hash += (hash shl 5) + char.code
            hash = hash and 0xFFFF_FFFFL
        }
        return hash and 0x7FFF_FFFFL
    }

    private companion object {
        val JsonMediaType = "application/json; charset=utf-8".toMediaType()
        const val DesktopUserAgent =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}
