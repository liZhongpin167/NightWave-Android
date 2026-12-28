// NightWave: request schema adapted from ShuiGongYU/Melodia (f4959c756c71, GPL-3.0),
// QqPlaylistService, QqLikeService, QqArtistService and QqAlbumService.
package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicSource
import io.github.lizhongpin167.nightwave.data.Track
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

private const val LIKED_DIR = 201
private const val LIST_WRITE = "music.musicasset.PlaylistBaseWrite"

/** Called only for an explicit user action. One write per action, no optimistic success or retries. */
internal class QqEdits(
    private val owner: String,
    private val read: suspend (String, String, JSONObject) -> JSONObject,
    private val write: suspend (String, String, JSONObject) -> JSONObject,
    private val encryptedId: suspend () -> String
) {
    constructor(gateway: QqGateway) : this(gateway.owner, gateway::call, gateway::mutate, gateway::encryptedId)

    suspend fun create(name: String) {
        send(LIST_WRITE, "AddPlaylist", JSONObject().put("dirName", validName(name)).put("dirShow", 2))
    }

    suspend fun rename(list: MusicPlaylistSummary, name: String) {
        val tid = list.writableId()
        require(list.dirId != LIKED_DIR)
        val title = validName(name)
        require(title != list.title)
        val data = read("music.srfDissInfo.aiDissInfo", "uniform_get_Dissinfo",
            JSONObject().put("dirid", list.dirId).put("optype", 3).put("tag", 1)
                .put("userinfo", 0).put("pic_dpi", 300))
        val current = data.optJSONObject("dirinfo") ?: incomplete()
        // EditPlaylist replaces the whole profile. Missing isn't the same as intentionally empty.
        if (current.number("dirid", "dirId") != list.dirId.toLong() ||
            current.number("tid", "id") != tid || current.string("title") != list.title) incomplete()
        val visibility = current.number("dir_show", "dirShow")
        if (visibility != 1L && visibility != 2L) incomplete()
        val tags = current.optJSONArray("tag") ?: current.optJSONArray("tags") ?: incomplete()
        val tagIds = (0 until tags.length()).joinToString(",") { index ->
            val id = tags.optJSONObject(index)?.number("id") ?: incomplete()
            if (id <= 0) incomplete()
            id.toString()
        }
        send(LIST_WRITE, "EditPlaylist", JSONObject().put("dirId", list.dirId).put("mask", 95)
            .put("dirNewName", title).put("dirNewDesc", current.string("desc"))
            .put("dirNewPicUrl", current.string("picurl")).put("dirNewPicUrl2", current.string("picurl2"))
            .put("dirNewtaglist", tagIds).put("dirShow", visibility))
    }

    suspend fun song(list: MusicPlaylistSummary, track: Track, add: Boolean) {
        val tid = list.writableId()
        require(track.sourceId == owner && track.remoteId.isNotBlank())
        val id = track.metadataKey.substringBefore('|').toLongOrNull()
        require(id != null && id > 0)
        val type = track.qqRefs().type
        require(type >= 0)
        val writeType = when (type) {
            0, 1 -> 0
            5, 111, 112, 113 -> type
            else -> 1
        }
        val item = JSONObject().put("songId", id).put("songType", writeType)
        send("music.musicasset.PlaylistDetailWrite", if (add) "AddSonglist" else "DelSonglist",
            JSONObject().put("dirId", list.dirId).put("tid", tid).put("bFmtUtf8", true)
                .put("v_songInfo", JSONArray().put(item)))
    }

    suspend fun album(id: Long, save: Boolean) {
        require(id > 0)
        send("music.musicasset.AlbumFavWrite", if (save) "FavAlbum" else "CancelFavAlbum",
            JSONObject().put("v_albumId", JSONArray().put(id)), status = "result")
    }

    suspend fun follow(mid: String, save: Boolean) {
        require(mid.matches(Regex("[a-zA-Z0-9_-]{1,128}")))
        val target = JSONObject().put("usertype", 1).put("userid", mid)
        send("Concern.ConcernSystemServer", "cgi_concern_user_v2",
            JSONObject().put("opertype", if (save) 0 else 1).put("source", 0)
                .put("encrypt_singerid", 1).put("userinfo", target), status = "code")
    }

    suspend fun saveList(id: Long, save: Boolean) {
        require(id > 0)
        val account = encryptedId()
        if (account.isBlank() || account == "null") incomplete()
        send("music.musicasset.PlaylistFavWrite", if (save) "FavPlaylist" else "CancelFavPlaylist",
            JSONObject().put("uin", account).put("v_playlistId", JSONArray().put(id)), status = "result")
    }

    private suspend fun send(module: String, method: String, body: JSONObject, status: String = "retCode") {
        currentCoroutineContext().ensureActive()
        val response = write(module, method, body)
        currentCoroutineContext().ensureActive()
        // A successful HTTP response and envelope do not imply a successful business operation.
        if (response.opt(status)?.toString() != "0" ||
            listOf("code", "retCode", "retcode").any { response.has(it) && response.opt(it)?.toString() != "0" } ||
            response.keys().asSequence().any { it.startsWith("v_failed") && response.optJSONArray(it)?.length() != 0 }
        ) throw IOException("QQ Music did not confirm this change")
    }

    private fun validName(value: String) = value.trim().also { name ->
        require(name.isNotEmpty() && name.none { it.isISOControl() })
    }

    private fun MusicPlaylistSummary.writableId(): Long {
        require(id.sourceId.builtIn == MusicSource.QQMusic)
        require(dirId > 0 && (dirId == LIKED_DIR || isEditable == true))
        return requireNotNull(id.value.toLongOrNull()?.takeIf { it > 0 })
    }

    private fun JSONObject.string(key: String) = opt(key) as? String ?: incomplete()

    private fun JSONObject.number(vararg keys: String): Long {
        val values = keys.filter { has(it) }.map { opt(it)?.toString()?.toLongOrNull() ?: incomplete() }
        return values.distinct().singleOrNull() ?: incomplete()
    }

    private fun incomplete(): Nothing = throw IOException("QQ Music returned incomplete or stale details")
}
