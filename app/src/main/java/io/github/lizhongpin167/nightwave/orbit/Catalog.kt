package io.github.lizhongpin167.nightwave.orbit

import java.io.IOException
import com.google.gson.JsonObject
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection

internal const val FOLLOW_READ="user-follow-read"
internal const val FOLLOW_WRITE="user-follow-modify"

internal enum class SearchGroup(val label:String,val api:String) {
    ALL("综合","track,artist,album,playlist"), SONG("歌曲","track"), ARTIST("歌手","artist"),
    ALBUM("专辑","album"), LIST("歌单","playlist")
}
internal data class Hits(val best:Row?, val groups:Map<SearchGroup,List<Row>>, val more:Boolean)
internal fun searchPath(query:String, group:SearchGroup, offset:Int):String {
    require(query.isNotBlank() && offset in 0..990)
    return "/search?"+form("q" to query.trim(),"type" to group.api,"limit" to "10","offset" to "$offset")+
        if(group==SearchGroup.ALL)"&best_match=true" else ""
}

internal fun JsonObject.entriesOf(key:String):List<JsonObject> =
    get(key)?.takeIf{it.isJsonArray}?.asJsonArray?.mapNotNull{if(it.isJsonObject)it.asJsonObject else null}.orEmpty()

internal fun JsonObject.face(kind:String):Row? {
    val uri=str("uri")?.takeIf{it.matches(Regex("spotify:$kind:[a-zA-Z0-9]{22}"))} ?: return null
    val title=str("name") ?: return null
    val by=when(kind){
        "playlist"->obj("owner")?.str("display_name")
        "artist"->"歌手"
        else-> entriesOf("artists").mapNotNull{it.str("name")}.joinToString(" / ")
    }
    if(kind=="track" && (str("is_local")=="true" || str("is_playable")=="false"))return null
    return Row(title,by.orEmpty(),uri,if(kind=="track")obj("album")?.art() else art(),
        str("duration_ms")?.toIntOrNull()?:0,obj("album")?.str("name"),
        entriesOf("artists").mapNotNull{it.str("uri")}.takeIf{it.isNotEmpty()},
        obj("album")?.str("uri"),obj("owner")?.str("id"),str("snapshot_id"))
}

internal fun parseHits(data:JsonObject,group:SearchGroup,offset:Int):Hits {
    var more=false
    val groups=linkedMapOf<SearchGroup,List<Row>>()
    for(type in SearchGroup.entries.drop(1)){
        if(group!=SearchGroup.ALL && group!=type) continue
        val page=data.obj(type.api+"s") ?: continue
        groups[type]=page.entriesOf("items").mapNotNull{it.face(type.api)}.distinctBy{it.uri}
        if(offset<990 && !page.str("next").isNullOrBlank()) more=true
    }
    val best=data.obj("best_match")?.entriesOf("items")?.firstNotNullOfOrNull {
        val kind=it.str("type") ?: it.str("uri")?.split(':')?.getOrNull(1)
        when(kind){ "track","album","artist","playlist" -> it.face(kind);else -> null }
    }
    return Hits(best,groups,more)
}

internal fun Hits.append(page:Hits) = Hits(best ?: page.best,(groups.keys+page.groups.keys).associateWith {
    (groups[it].orEmpty()+page.groups[it].orEmpty()).distinctBy { row->row.uri }
},page.more)

internal fun rememberTerm(previous:List<String>, raw:String):List<String> {
    val term=raw.trim().take(120)
    return if(term.isBlank())previous else (listOf(term)+previous.filterNot{it.equals(term,true)}).take(12)
}

internal data class Release(val album:Row,val date:String,val artists:List<Row>,val rows:List<Row>,
                            val discs:List<Int>,val total:Int) {
    val duration:Long? get()=if(rows.size==total && rows.all{it.duration>0})rows.sumOf{it.duration.toLong()} else null
}

internal fun readRelease(item:Row, get:(String)->JsonObject):Release {
    val path="/albums/"+item.spotifyId("album")
    val data=get(path)
    val album=data.face("album")?:item
    val discs=mutableListOf<Int>()
    val songs=collectPages { offset->
        val page=if(offset==0 && data.obj("tracks")?.has("items")==true) data.getAsJsonObject("tracks")
            else get("$path/tracks?limit=50&offset=$offset")
        val items=page.get("items")?.takeIf{it.isJsonArray}?.asJsonArray ?: throw Incomplete()
        val rows=items.map { value->
            val song=value.takeIf{it.isJsonObject}?.asJsonObject
            discs+=song?.str("disc_number")?.toIntOrNull()?.coerceAtLeast(1)?:1
            (song?.face("track") ?: Row(song?.str("name")?:"不可用曲目","当前不可播放",null,
                duration=song?.str("duration_ms")?.toIntOrNull()?:0)).copy(album=album.title,image=album.image,albumUri=album.uri)
        }
        Page(rows,page.str("offset")?.toIntOrNull()?:offset,page.str("total")?.toIntOrNull()?:throw Incomplete(),
            if(!page.str("next").isNullOrBlank())offset+items.size() else null)
    }
    return Release(album,data.str("release_date").orEmpty(),data.entriesOf("artists").mapNotNull{it.face("artist")},
        songs.rows,discs,songs.total)
}
internal fun Row.spotifyId(kind:String):String {
    require(uri?.matches(Regex("spotify:$kind:[a-zA-Z0-9]{22}"))==true)
    return requireNotNull(uri).substringAfterLast(':')
}

internal data class Works(val albums:List<Row>,val singles:List<Row>,val next:Int?,
                          val features:List<Row> = emptyList(),val compilations:List<Row> = emptyList()) {
    fun append(page:Works) = Works((albums+page.albums).distinctBy{it.uri},
        (singles+page.singles).distinctBy{it.uri},page.next,
        (features+page.features).distinctBy{it.uri},(compilations+page.compilations).distinctBy{it.uri})
}
internal fun worksPage(page:JsonObject, offset:Int):Works {
    val items=page.entriesOf("items")
    fun select(type:String)=items.filter{(it.str("album_group")?:it.str("album_type"))==type}.mapNotNull{ obj ->
        val row=obj.face("album") ?: return@mapNotNull null
        row.copy(subtitle=obj.str("release_date") ?: row.subtitle)
    }
    return Works(select("album"),select("single"),if(page.str("next").isNullOrBlank() || items.isEmpty()) null else offset+items.size,
        select("appears_on"),select("compilation"))
}

internal fun savedBy(songs:List<Row>, name:String, artistUri:String?=null)=songs.filter{row->
    if(artistUri!=null && !row.artistUris.isNullOrEmpty()) artistUri in row.artistUris
    else row.subtitle.split(" / ").any{it.trim().equals(name.trim(),true)}
}

internal class Catalog(private val session:()->Session?) {
    // Short-lived, per-login cache. A cancelled input must not publish or cache late responses.
    private val cache=object:LinkedHashMap<String,Pair<Long,JsonObject>>(32,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,Pair<Long,JsonObject>>?)=size>32
    }
    private val reads=SharedReads<JsonObject>()
    private val albums=SharedReads<Release>()
    private val releases=object:LinkedHashMap<String,Pair<Long,Release>>(8,.75f,true) {
        override fun removeEldestEntry(eldest:MutableMap.MutableEntry<String,Pair<Long,Release>>?)=size>8
    }
    fun clear() { reads.clear();albums.clear();cache.clear();releases.clear() }
    fun invalidatePlaylist(id:String) {
        val prefix="/playlists/"+id
        reads.cancelPrefix(prefix)
        cache.keys.removeAll { it.startsWith(prefix) }
    }
    suspend fun get(path:String, fresh:Boolean=false):JsonObject {
        val s=session()?:throw Expired()
        if(fresh)return fetch(s,path)
        val old=cache[path]
        val ttl=if(path.startsWith("/artists/") || path.startsWith("/albums/")) FRESH_MS else 300000L
        if(old!=null && android.os.SystemClock.elapsedRealtime()-old.first<ttl)return old.second
        return reads.get(path) {
            try {
                fetch(s,path).also { cache[path]=android.os.SystemClock.elapsedRealtime() to it }
            } catch(e:IOException) {
                if(old==null || !e.canUseSnapshot() || android.os.SystemClock.elapsedRealtime()-old.first>=MAX_AGE_MS)throw e
                old.second
            }
        }
    }
    private suspend fun fetch(s:Session,path:String):JsonObject {
        val value=suspendCancellableCoroutine<JsonObject> { cont->
            val socket=AtomicReference<HttpsURLConnection?>()
            cont.invokeOnCancellation {
                socket.get()?.let { connection-> Dispatchers.IO.dispatch(cont.context,Runnable{ connection.disconnect() }) }
            }
            Dispatchers.IO.dispatch(cont.context,Runnable {
                if(!cont.isActive)return@Runnable
                try {
                    val data=s.call(path,onConnect={connection->
                        socket.set(connection)
                        if(!cont.isActive)throw CancellationException()
                    })
                    cont.resumeWith(Result.success(data))
                } catch(e:Exception) { cont.resumeWith(Result.failure(e)) }
                finally { socket.set(null) }
            })
        }
        if(s!==session())throw CancellationException()
        currentCoroutineContext().ensureActive()
        return value
    }
    suspend fun release(item:Row):Release {
        val s=session()?:throw Expired()
        val key=item.spotifyId("album")
        val old=releases[key]
        if(old!=null && android.os.SystemClock.elapsedRealtime()-old.first<FRESH_MS)return old.second
        return albums.get(key) {
            try {
                val result=withContext(Dispatchers.IO) {
                    readRelease(item){ path->ensureActive();s.call(path) }
                }
                if(s!==session())throw CancellationException()
                releases[key]=android.os.SystemClock.elapsedRealtime() to result
                result
            } catch(e:IOException) {
                if(old==null || !e.canUseSnapshot() || android.os.SystemClock.elapsedRealtime()-old.first>=MAX_AGE_MS)throw e
                old.second
            }
        }
    }
}
