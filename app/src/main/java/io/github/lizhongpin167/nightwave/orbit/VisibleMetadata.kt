package io.github.lizhongpin167.nightwave.orbit

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import com.google.gson.JsonObject
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.collectLatest

internal fun batchPath(kind:String,uris:List<String>):String {
    val max=when(kind){"album"->20;"artist"->50;"track"->100;else->error("Unsupported kind")}
    require(uris.size in 1..max && uris.all{it.kind()==kind})
    return "/"+kind+"s?"+form("ids" to uris.joinToString(","){it.substringAfterLast(':')})
}

internal fun containsPath(ids:List<String>):String {
    require(ids.size in 1..40 && ids.all{it.kind()!=null})
    return "/me/library/contains?"+form("uris" to ids.joinToString(","))
}

internal fun memberships(ids:List<String>,data:JsonObject):Map<String,Boolean> {
    val values=data.get("items")?.takeIf{it.isJsonArray}?.asJsonArray ?: throw Incomplete()
    if(ids.size!=values.size())throw Incomplete()
    return ids.mapIndexed { index,id ->
        val v=values[index].takeIf{it.isJsonPrimitive}?.asJsonPrimitive
        if(v?.isBoolean!=true)throw Incomplete()
        id to v.asBoolean
    }.toMap()
}

// The visible range, not list length, bounds enrichment work. No IO on scroll frames.
@Composable internal fun visibleMetadata(c:OrbitController,rows:List<Row>,state:LazyListState,
    headers:Int, columns:Int=1, groups:Boolean=false):Map<String,Row> {
    val details=remember(rows){mutableStateMapOf<String,Row>()}
    LaunchedEffect(c,rows,state,headers,columns,groups) {
        snapshotFlow {
            val visible=state.layoutInfo.visibleItemsInfo
            val first=((visible.firstOrNull()?.index ?: 0)-headers).coerceAtLeast(0)*columns
            val end=((visible.lastOrNull()?.index ?: -1)+1-headers)*columns
            first until minOf(rows.size,end,first+40)
        }.collectLatest { range ->
            if(range.isEmpty())return@collectLatest
            delay(360)
            val images=range.map { rows[it] }.distinctBy { it.uri }
            try {
                if(!groups)c.readVisibleLikes(images.mapNotNull{it.uri?.takeIf{uri->uri.kind()=="track"}})
                val missing=images.filter { row-> row.uri !in details &&
                    (row.image.isNullOrBlank() || (!groups && row.albumUri==null)) }
                for((kind,part) in missing.groupBy { it.uri.kind() }){
                    if(kind==null || kind=="playlist")continue
                    for(chunk in part.chunked(if(kind=="album")20 else 40)){
                        val ids=chunk.mapNotNull{it.uri}
                        c.yieldToPlayer()
                        val page=c.explore.get(batchPath(kind,ids))
                        page.entriesOf(kind+"s").forEach { obj ->
                            val item=obj.face(kind)
                            val uri=item?.uri
                            if(item!=null && uri!=null && uri in ids)details[uri]=item
                        }
                    }
                }
            }catch(e:Exception){
                if(e is CancellationException)throw e
                // Existing metadata and taps stay available if enrichment is not supported.
            }
        }
    }
    return details
}
