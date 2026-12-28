package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.JsonObject

private val catalogUri = Regex("spotify:(track|album|artist|playlist):[A-Za-z0-9]{22}")
internal fun String?.kind(): String? = this?.let { catalogUri.matchEntire(it)?.groupValues?.get(1) }

// Index in the unfiltered source, including unavailable entries. A window index is not a Spotify offset.
internal data class SourceStart(val uri: String, val position: Int, val track: String) {
    fun body(): String = JsonObject().apply {
        addProperty("context_uri",uri)
        add("offset", JsonObject().apply { addProperty("position",position) })
        addProperty("position_ms",0)
    }.toString()

    fun verify(page: JsonObject) {
        val item = page.entriesOf("items").singleOrNull() ?: throw Moved()
        val song = item.obj("item") ?: item.obj("track") ?: throw Moved()
        if (page.str("offset")?.toIntOrNull()!=position || item.str("is_local")=="true" ||
            song.str("is_local")=="true" || song.str("is_playable")=="false" ||
            (song.str("uri")!=track && song.obj("linked_from")?.str("uri")!=track)) throw Moved()
    }
}

internal fun sourceStart(context:String?, rows:List<Row>, position:Int, random:Boolean):SourceStart? {
    if(random || context.kind() !in setOf("album","playlist")) return null
    val uri=rows.getOrNull(position)?.uri?.takeIf { it.kind()=="track" } ?: return null
    return SourceStart(requireNotNull(context),position,uri)
}

internal fun startMatches(now:Now?, device:String, uri:String?, source:SourceStart?) =
    confirmedStart(now,device,uri) && now?.context==source?.uri

// Late SDK and Connect observations can arrive in either order. Never confirm a
// requested queue using the snapshot that was on screen before the command.
internal data class StartReceipt(val device:String, val uri:String, val source:SourceStart?, val before:Now?) {
    fun accepts(sample:Now?) = sample !== before && startMatches(sample,device,uri,source)
    fun heard(sample:Now?) = sample !== before && confirmedStart(sample,device,uri)
}

internal fun sourceRow(context:String?,row:Row,lists:List<Row>):Row? {
    val uri=context ?: return null
    return when(uri.kind()) {
        "playlist" -> lists.firstOrNull { it.uri==uri } ?: Row("播放歌单","",uri)
        "album" -> if (row.albumUri==uri) Row(row.album?:"专辑",row.subtitle,uri,row.image)
            else Row("播放专辑","",uri)
        "artist" -> Row("播放歌手","",uri)
        else -> null
    }
}
