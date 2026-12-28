package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.JsonObject

internal const val SAVE_SCOPE = "user-library-modify"
internal const val IMAGE_SCOPE = "ugc-image-upload"
internal val LIST_SCOPES = setOf("playlist-modify-private","playlist-modify-public")
internal val EDIT_SCOPES = LIST_SCOPES + SAVE_SCOPE + IMAGE_SCOPE + FOLLOW_READ + FOLLOW_WRITE

internal fun libraryPath(uri:String, check:Boolean):String {
    require(uri.matches(Regex("spotify:(track|album|artist|playlist):[a-zA-Z0-9]{22}")))
    return (if(check) "/me/library/contains?" else "/me/library?") + form("uris" to uri)
}

internal fun checkMembership(data:JsonObject):Boolean {
    val item = data.get("items")?.takeIf { it.isJsonArray }?.asJsonArray?.singleOrNull()
        ?.takeIf{it.isJsonPrimitive}?.asJsonPrimitive
    if (item?.isBoolean != true) throw Incomplete()
    return item.asBoolean
}

// The tap specifies a desired state, not a toggle on an untrusted stale snapshot.
internal fun syncSaved(uri: String, want: Boolean, call: (String,String)->JsonObject):Boolean {
    fun read() = checkMembership(call(libraryPath(uri,true),"GET"))
    if (read()==want) return want
    try {
        call(libraryPath(uri,false), if(want) "PUT" else "DELETE")
    } catch(e:java.io.IOException) {
        if(!retryable(e)) throw e
        // A timeout can also mean that Spotify accepted the write. Never send it twice.
    }
    return read()
}

internal fun Shelf.withSaved(row:Row, keep:Boolean):Shelf {
    if(keep == rows.any { it.uri==row.uri }) return this
    val next=if(keep) listOf(row)+rows else rows.filterNot { it.uri==row.uri }
    return Shelf(next, pages, next.size)
}

internal enum class CollectionTab(val label:String) {
    TRACKS("收藏歌曲"), LISTS("歌单"), ALBUMS("专辑"), ARTISTS("收藏中的歌手")
}

internal data class Group(val face:Row, val tracks:List<Row>)

// Only group the user's own songs. These are not Spotify's editorial recommendations.
internal fun groupsOf(rows: List<Row>, artists:Boolean=false):List<Group> {
    data class Credit(val id:String?, val name:String, val key:String=id ?: name)
    val groups=linkedMapOf<String, Pair<Credit, MutableList<Row>>>()
    for(song in rows) {
        if(song.uri==null) continue
        val credits=if(artists){
            val names=song.subtitle.split(" / ")
            val ids=song.artistUris?.takeIf{it.size==names.size}
            names.mapIndexed { index,name->Credit(ids?.get(index)?.takeIf{it.kind()=="artist"},name) }
        } else {
            val title=song.album?.takeIf { it.isNotBlank() } ?: continue
            val id=song.albumUri?.takeIf{it.kind()=="album"}
            listOf(Credit(id,title,id ?: title+"|"+song.image.orEmpty().ifBlank{song.subtitle}))
        }
        for(credit in credits.distinctBy { it.key }) if(credit.name.isNotBlank())
            groups.getOrPut(credit.key){credit to mutableListOf()}.second.add(song)
    }
    return groups.values.map { (credit,songs) ->
        val song=songs.first()
        Group(Row(credit.name, if(artists) "${songs.size} 首收藏" else song.subtitle,credit.id,
            if(artists)null else song.image),songs)
    }
}
