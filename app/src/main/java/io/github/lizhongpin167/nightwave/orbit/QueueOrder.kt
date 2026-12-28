package io.github.lizhongpin167.nightwave.orbit

import androidx.media3.common.Player
import com.google.gson.JsonArray
import com.google.gson.JsonObject

internal enum class Order(val label: String, val shuffle: Boolean, val repeat: String) {
    LINEAR("顺序播放",false,"off"), RANDOM("随机播放",true,"off"),
    LOOP("列表循环",false,"context"), ONE("单曲循环",false,"track")
}

internal fun Now.mode() = when {
    repeat == "track" -> Order.ONE
    shuffle -> Order.RANDOM
    repeat == "context" -> Order.LOOP
    else -> Order.LINEAR
}

internal fun String.mediaRepeat() = when(this) {
    "track" -> Player.REPEAT_MODE_ONE
    "context" -> Player.REPEAT_MODE_ALL
    else -> Player.REPEAT_MODE_OFF
}

// Never transfer playback implicitly. Each write is bound to the selected renderer and current song.
internal fun Session.setOrder(expected: Now, order: Order): Now {
    fun read(): Now {
        val state = call("/me/player")
        if (!remoteAllowed(state, expected.phone, "mode")) throw Moved()
        val n = now(state)
        if (n == null || !n.matches(expected.phone,expected.row.uri ?: throw Moved())) throw Moved()
        return n
    }
    val target = form("device_id" to expected.phone)
    fun confirm(predicate:(Now)->Boolean):Now {
        var latest=read()
        for(wait in listOf(160L,380L)) {
            if(predicate(latest))break
            Thread.sleep(wait)
            latest=read()
        }
        return latest
    }
    var n=read()
    if(n.shuffle!=order.shuffle) {
        call("/me/player/shuffle?$target&state="+order.shuffle,"PUT")
        n=confirm{it.shuffle==order.shuffle}
        if(n.shuffle!=order.shuffle)return n
    }
    if(n.repeat!=order.repeat) {
        call("/me/player/repeat?$target&state="+order.repeat,"PUT")
        n=confirm{it.repeat==order.repeat}
    }
    return n
}

// Promote one upcoming copy, never delete earlier plays or other occurrences.
internal fun List<Row>.playNext(at: Int, song: Row): List<Row> {
    val plan = io.github.lizhongpin167.nightwave.ui.nextPlacement(size, at, song.uri) { this[it].uri } ?: return this
    val result = toMutableList()
    result.add(plan.destination, plan.source?.let { result.removeAt(it) } ?: song)
    return result
}

// A URI window we submitted has no album or playlist context. Do not overwrite a
// different session on the same renderer, even if it happens to play the same track.
internal fun validWindow(data: JsonObject, expected: Now, estimate: Long): Boolean {
    val position = data.str("progress_ms")?.toLongOrNull() ?: return false
    return position >= 0 && kotlin.math.abs(position - estimate) <= 4500L &&
        data.obj("context")?.str("uri").isNullOrBlank() &&
        data.obj("device")?.str("id") == expected.phone
}

internal fun queueBody(expected: Now, live: Now?, rows: List<Row>, resume: Boolean, index: Int): String {
    val queue = OrbitQueue(rows, index)
    if (!queue.cursor(expected).valid || live == null || live.context!=null || !live.matches(expected.phone,expected.row.uri ?: throw Moved())
        || live.playing == resume || live.shuffle || live.pos < 0 ||
        (live.playing && live.row.duration - live.pos < 1600)) throw Moved()
    val next = queue.window(live.repeat == "context")
    require(next.all { it.matches(Regex("spotify:track:[a-zA-Z0-9]{22}")) })
    return JsonObject().apply {
        add("uris",JsonArray().apply { next.forEach { add(it) } })
        addProperty("position_ms",live.pos)
    }.toString()
}
