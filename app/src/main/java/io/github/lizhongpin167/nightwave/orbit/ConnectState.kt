package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.JsonObject

// Connect's queue belongs to the account, not to the local playback window.
// It can contain duplicates, unavailable tracks, and podcast episodes.
internal data class ConnectInfo(
    val devices: List<Output>, val current: Now?, val context: String?,
    val volume: Int?, val canAdjust: Boolean, val upcoming: List<Row> = emptyList(),
    val queueError: String? = null, val stateError: String? = null
) {
    val active get() = devices.firstOrNull { it.id == current?.phone }
}

// The device list can lag behind /me/player. Only a fully identified, active,
// non-private and unrestricted renderer may fill that gap. Never infer one from a name.
internal fun activeOutput(state: JsonObject): Output? {
    val d = state.obj("device") ?: return null
    val name = previewDevice(state) ?: return null
    val id = d.str("id")?.takeIf(::isDeviceId) ?: return null
    if (d.str("is_active") != "true") return null
    return Output(id, name, d.str("type").orEmpty(), true)
}

internal fun parseConnect(devices: List<Output>, state: JsonObject): ConnectInfo {
    val d = state.obj("device")
    val active = activeOutput(state)
    val current = active?.let { now(state) }
    val visible = if (active != null && current != null && devices.none { it.id == active.id })
        devices + active else devices
    val volume = d?.str("volume_percent")?.toIntOrNull()?.takeIf { current!=null && it in 0..100 }
    return ConnectInfo(visible, current, state.obj("context")?.str("uri")?.takeIf { current!=null },
        volume, volume!=null && d?.str("supports_volume")=="true")
}

internal fun connectQueue(current: Now, data: JsonObject): List<Row> {
    val playing = data.obj("currently_playing") ?: throw Moved()
    val uri = playing.str("uri")
    val linked = playing.obj("linked_from")?.str("uri")
    if (listOfNotNull(uri,linked).none { current.matches(current.phone,it) }) throw Moved()
    val queue = data.get("queue")?.takeIf { it.isJsonArray }?.asJsonArray ?: throw Incomplete()
    return queue.mapNotNull {
        val obj = it.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
        val name = obj.str("name") ?: return@mapNotNull null
        if (obj.str("type")=="episode") Row(name,obj.obj("show")?.str("name") ?: "播客",null,obj.art())
        else {
            val artists = obj.get("artists")?.takeIf { it.isJsonArray }?.asJsonArray
                ?.mapNotNull { a -> if(a.isJsonObject) a.asJsonObject.str("name") else null }
            Row(name,artists.orEmpty().joinToString(" / "),obj.str("uri"),obj.obj("album")?.art())
        }
    }
}

internal data class ConnectRead(val info:ConnectInfo, val state:JsonObject, val renderers:JsonObject?)

internal fun Session.readConnect(queueOnly:Boolean): ConnectRead {
    val list = if (queueOnly) null else call("/me/player/devices")
    val devices = list?.let(::outputs).orEmpty()
    val state = try { call("/me/player") } catch (e:java.io.IOException) {
        if (queueOnly || e is Expired) throw e
        // The targets can still be displayed, but absence of a response is NOT an idle session.
        val empty = JsonObject()
        return ConnectRead(parseConnect(devices,empty).copy(stateError=reason(e)),empty,list)
    }
    val info = parseConnect(devices,state)
    if (!queueOnly) return ConnectRead(info,state,list)
    val current = info.current ?: return ConnectRead(info,state,null)
    // Queue failures must not disable device selection.
    val queue = try {
        info.copy(upcoming=connectQueue(current,call("/me/player/queue")))
    } catch (e: java.io.IOException) {
        info.copy(queueError=if(e is Moved) "播放已变化，请刷新" else "队列暂不可用 · "+reason(e))
    }
    return ConnectRead(queue,state,null)
}

internal sealed interface ConnectWrite {
    data class Add(val uri: String) : ConnectWrite
    data class Volume(val percent: Int) : ConnectWrite
}

internal fun connectWrite(expected: ConnectInfo, live: ConnectInfo, action: ConnectWrite): Pair<String,String> {
    val n = expected.current ?: throw Moved()
    if (!isDeviceId(n.phone) || live.current?.matches(n.phone,n.row.uri ?: throw Moved())!=true) throw Moved()
    val target = "device_id" to n.phone
    return when(action) {
        is ConnectWrite.Add -> {
            require(action.uri.matches(Regex("spotify:track:[A-Za-z0-9]{22}")))
            "POST" to "/me/player/queue?"+form(target, "uri" to action.uri)
        }
        is ConnectWrite.Volume -> {
            if (!expected.canAdjust || !live.canAdjust || expected.volume!=live.volume) throw Moved()
            require(action.percent in 0..100)
            "PUT" to "/me/player/volume?"+form(target,"volume_percent" to action.percent.toString())
        }
    }
}
