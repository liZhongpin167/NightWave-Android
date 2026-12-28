package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.JsonArray
import com.google.gson.JsonObject

internal data class PlaylistInfo(val name:String, val description:String, val snapshot:String)
internal class PlaylistProblem(message:String): Exception(message)
private fun ensurePlaylist(ok:Boolean, message:String) {
    if (!ok) throw PlaylistProblem(message)
}

internal val Row.playlistPath: String get() {
    val id = requireNotNull(uri)
    require(id.matches(Regex("spotify:playlist:[A-Za-z0-9]{22}")))
    return "/playlists/"+id.substringAfterLast(':')
}

internal fun playlistText(name:String, description:String, create:Boolean) = JsonObject().apply {
    ensurePlaylist(name.isNotBlank(),"请填写歌单名")
    addProperty("name", name.trim())
    addProperty("description", description)
    if (create) addProperty("public", false)
}

internal fun Session.playlistInfo(list:Row):PlaylistInfo {
    val data = call(list.playlistPath+"?fields=name,description,snapshot_id")
    return PlaylistInfo(data.str("name") ?: throw Incomplete(), data.str("description").orEmpty(),
        data.str("snapshot_id") ?: throw Incomplete())
}

internal fun Session.checkPlaylist(list:Row, expected:PlaylistInfo) {
    ensurePlaylist(playlistInfo(list)==expected,"歌单有更新，请重新打开后再编辑")
}

internal fun movePlaylistItem(from:Int, to:Int, total:Int, snapshot:String):JsonObject {
    ensurePlaylist(from in 0 until total && to in 0 until total && from!=to,"请选择不同的有效位置")
    return JsonObject().apply {
        addProperty("range_start",from)
        addProperty("insert_before",if (to>from) to+1 else to)
        addProperty("range_length",1)
        addProperty("snapshot_id",snapshot)
    }
}

internal fun playlistItemBody(uri:String, ids:List<String?>, removeAt:Int?, snapshot:String):JsonObject {
    require(uri.matches(Regex("spotify:track:[A-Za-z0-9]{22}")))
    return JsonObject().apply {
        if (removeAt==null) {
            ensurePlaylist(uri !in ids,"这首歌已在歌单中")
            add("uris",JsonArray().apply { add(uri) })
        } else {
            ensurePlaylist(ids.getOrNull(removeAt)==uri,"歌单顺序已变化，请重新打开")
            // Spotify removes by URI, not by occurrence. Never erase multiple copies silently.
            ensurePlaylist(ids.count { it==uri }==1,"存在重复曲目，请前往 Spotify 处理，避免误删")
            add("items",JsonArray().apply { add(JsonObject().apply { addProperty("uri",uri) }) })
            addProperty("snapshot_id",snapshot)
        }
    }
}

// Re-read positions from Spotify rather than a filtered UI or a playback queue.
// Retain unavailable items and linked identities when checking for duplicates.
internal fun Session.writePlaylistItem(list:Row, track:Row, index:Int?=null, target:Int?=null,
                                      expected:PlaylistInfo?=null) {
    val path=list.playlistPath+"/items"
    val before=expected ?: playlistInfo(list)
    val linked=mutableListOf<String?>()
    val rows=collectPages { offset ->
        val data=call("$path?offset=$offset&limit=$LIMIT")
        val ids=data.getAsJsonArray("items").map {
            val entry=it.takeIf { e -> e.isJsonObject }?.asJsonObject
            val song=entry?.obj("item") ?: entry?.obj("track")
            linked.add(song?.obj("linked_from")?.str("uri"))
            Row("","",song?.str("uri"))
        }
        Page(ids,data.get("offset").asInt,data.get("total").asInt,
            if(data.str("next").isNullOrBlank()) null else offset+ids.size)
    }.rows
    val ids=rows.map{it.uri}
    val uri=requireNotNull(track.uri)
    if (index!=null) ensurePlaylist(ids.getOrNull(index)==uri,"歌曲位置已变化，请重新打开")
    val method=when {
        target!=null -> "PUT"
        index!=null -> "DELETE"
        else -> "POST"
    }
    val body=if (target!=null) movePlaylistItem(requireNotNull(index),target,ids.size,before.snapshot)
    else {
        ensurePlaylist(uri !in linked && (index==null || linked[index]==null),"涉及替代版本，请在 Spotify 中核对")
        playlistItemBody(uri,ids,index,before.snapshot)
    }
    checkPlaylist(list,before)
    call(path,method,body.toString())
}
