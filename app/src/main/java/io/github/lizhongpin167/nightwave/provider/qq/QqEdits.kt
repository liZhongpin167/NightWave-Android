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
import org.json.JSONException
import org.json.JSONObject

private const val LIKED_DIR = 201
private const val LIST_WRITE = "music.musicasset.PlaylistBaseWrite"

/** An explicit business refusal, distinct from a missing or unreadable acknowledgement. */
internal class QqWriteRejected : IOException("QQ Music rejected this change")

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
        // The system collection is addressed by directory, not by its readable playlist ID.
        val liked = list.dirId == LIKED_DIR
        val writeType = if (liked) type else when (type) {
            0, 1 -> 0
            5, 111, 112, 113 -> type
            else -> 1
        }
        val item = JSONObject().put("songId", id).put("songType", writeType)
        val body = JSONObject().put("dirId", list.dirId).put("tid", if (liked) 0L else tid)
            .put("bFmtUtf8", true).put("v_songInfo", JSONArray().put(item))
        if (liked) body.put("source", "normal")
        send("music.musicasset.PlaylistDetailWrite", if (add) "AddSonglist" else "DelSonglist", body)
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
        val response = try {
            write(module, method, body)
        } catch (_: JSONException) {
            currentCoroutineContext().ensureActive()
            throw IOException("QQ Music returned an unreadable write response")
        }
        currentCoroutineContext().ensureActive()
        // A successful HTTP response and envelope do not imply a successful business operation.
        var confirmed = response.has(status)
        for (field in setOf(status, "code", "retCode", "retcode", "subcode")) {
            if (!response.has(field)) continue
            val raw = response.opt(field)?.toString()
            if (raw == "0") continue
            val code = raw?.toLongOrNull()
            if (code != null && code != 0L) {
                if (code in setOf(1000L, 104400L, 104401L))
                    throw com.lladlam.melox.core.provider.qqmusic.QQServiceError(business = code.toInt())
                throw QqWriteRejected()
            }
            confirmed = false
        }
        for (field in response.keys()) {
            if (!field.startsWith("v_failed")) continue
            val failures = response.optJSONArray(field)
            if (failures == null) confirmed = false
            else if (failures.length() > 0) throw QqWriteRejected()
        }
        if (!confirmed) throw IOException("QQ Music did not confirm this change")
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
