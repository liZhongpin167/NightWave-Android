package io.github.lizhongpin167.nightwave.orbit

// Use only the type and ID. Never forward share parameters or fetch arbitrary input URLs.
private val openLink=Regex("""(?:^|[\s（(])https://open\.spotify\.com/(?:intl-[A-Za-z-]+/)?(track|artist|playlist|album)/([a-zA-Z0-9]{22})(?=[?/#\s）)]|$)""")

internal fun sharedMusic(raw:String?):String? {
    val text=raw?.take(4096)?.trim() ?: return null
    if(text.kind()!=null)return text
    val match=openLink.find(text) ?: return null
    return "spotify:"+match.groupValues[1]+":"+match.groupValues[2]
}

internal fun sharedRow(uri:String):Row {
    val title=when(uri.kind()){
        "artist" -> "歌手"
        "album" -> "专辑"
        "playlist" -> "歌单"
        "track" -> "歌曲"
        else -> throw IllegalArgumentException()
    }
    return Row(title,"",uri)
}

internal suspend fun Catalog.resolve(item:Row):Row {
    val type=item.uri.kind() ?: throw Incomplete()
    val fields=if(type=="playlist") "?fields=name,uri,images,owner(id,display_name),snapshot_id" else ""
    val metadata=get("/"+type+"s/"+item.spotifyId(type)+fields)
    return metadata.face(type)?.takeIf{it.uri==item.uri} ?: throw Incomplete()
}
