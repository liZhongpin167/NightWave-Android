package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.R
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.gson.JsonObject
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.*
import java.time.format.DateTimeFormatter

internal data class Listen(val song:Row,val at:Instant,val source:String?)
internal data class HistoryPage(val events:List<Listen>,val before:Long?)

internal fun historyPage(page:JsonObject, before:Long?):HistoryPage {
    val raw=page.get("items")?.takeIf{it.isJsonArray}?.asJsonArray ?: throw Incomplete()
    val events=raw.mapNotNull { element ->
        val entry=element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
        val at=runCatching { Instant.parse(entry.str("played_at")) }.getOrNull() ?: return@mapNotNull null
        if(before!=null && at.toEpochMilli()>=before)return@mapNotNull null
        val song=entry.obj("track")?.face("track") ?: return@mapNotNull null
        Listen(song,at,entry.obj("context")?.str("uri"))
    }.sortedByDescending { it.at }
    // Never follow a response URL or use its forward cursor for a backwards request.
    val cursor=page.obj("cursors")?.str("before")?.toLongOrNull() ?: events.lastOrNull()?.at?.toEpochMilli()
    return HistoryPage(events,cursor?.takeIf { it>0 && (before==null || it<before) &&
        (page.str("next")!=null || raw.size()>=50) })
}

// Preserve events separately from the unique tracks shown on the home shelf.
// A v72 row has no timestamp: show the track, never fabricate a listening time.
internal fun CachedShelf.timeline():HistoryPage? {
    val events=shelf.rows.map { row ->
        val at=runCatching { Instant.parse(row.playedAt) }.getOrNull() ?: return null
        Listen(row.copy(playedAt=null,playedFrom=null),at,row.playedFrom)
    }
    return HistoryPage(events,cursor?.toLongOrNull())
}

internal fun HistoryPage.cacheRows()=events.map { it.song.copy(playedAt=it.at.toString(),playedFrom=it.source) }
internal fun HistoryPage.homeRows()=events.map { it.song }.distinctBy { it.uri }.take(50)

internal fun mergeHistory(old:HistoryPage?, incoming:HistoryPage, before:Long?):HistoryPage {
    if(old==null)return incoming
    if(before!=null) {
        if(old.before!=before) throw Incomplete()
        return HistoryPage(old.events+incoming.events,incoming.before)
    }
    if(incoming.before==null || incoming.events.isEmpty())return incoming
    // Reuse older pages only with a confirmed contiguous overlap.
    val start=incoming.events.indexOfFirst { it.at==old.events.firstOrNull()?.at }
    if(start<0)return incoming
    val overlap=incoming.events.drop(start)
    if(!overlap.withIndex().all { (i,e) ->
        val prev=old.events.getOrNull(i)
        prev?.at==e.at && prev.song.uri==e.song.uri
    })return incoming
    return HistoryPage(incoming.events+old.events.drop(overlap.size),old.before)
}

@Composable internal fun ListeningHistory(c:OrbitController,destination:Destination) {
    if(HISTORY_READ !in c.permissions){
        WaveTextButton({c.login()}){Text(displayLabel("授权读取最近播放"))}
        return
    }
    var events by remember(destination) { mutableStateOf(destination.history?.events.orEmpty()) }
    var before by remember(destination) { mutableStateOf<Long?>(null) }
    var next by remember(destination) { mutableStateOf(destination.history?.before) }
    var error by remember { mutableStateOf("") }
    var retry by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(destination.history==null) }
    var legacy by remember { mutableStateOf(c.feeds[Block.HISTORY].orEmpty()) }
    fun display(page:HistoryPage) {
        events=page.events;next=page.before;destination.history=page
        legacy=emptyList()
    }
    LaunchedEffect(before,retry){
        if(before==null && destination.history!=null && retry==0)return@LaunchedEffect
        loading=true;error=""
        try {
            if(before==null) {
                val disk=c.readCached("feed_HISTORY")
                val cached=disk?.timeline()
                if(cached!=null) {
                    display(cached)
                    if(retry==0 && disk.fresh(System.currentTimeMillis(),RECENT_MS))return@LaunchedEffect
                } else if(disk!=null) legacy=disk.shelf.rows
            }
            display(c.readHistory(before,destination.history))
        } catch(e:Exception){ if(e is CancellationException)throw e;error=reason(e) }
        finally {loading=false}
    }
    val zone=ZoneId.systemDefault()
    val today=LocalDate.now(zone)
    val clock=remember { DateTimeFormatter.ofPattern("HH:mm") }
    val songs=remember(events){events.map{it.song}}
    val lists=c.lists?.rows.orEmpty()
    val scroll=rememberLazyListState()
    // Only prefetch on a real scroll, not on initial composition or a retry.
    LaunchedEffect(next,loading,error) {
        val cursor=next ?: return@LaunchedEffect
        if(loading || error.isNotEmpty() || events.size>=250)return@LaunchedEffect
        snapshotFlow {
            val layout=scroll.layoutInfo
            scroll.isScrollInProgress && layout.totalItemsCount>1 &&
                (layout.visibleItemsInfo.lastOrNull()?.index ?: -1)>=layout.totalItemsCount-4
        }.first { it }
        before=cursor
    }
    LazyColumn(Modifier.fillMaxSize(),state=scroll,contentPadding=PaddingValues(18.dp,6.dp,18.dp,24.dp)) {
        if(events.isEmpty() && legacy.isNotEmpty()) {
            item { SectionLabel("上次同步的歌曲") }
            itemsIndexed(legacy){i,song->Track(c,song){ c.start(song,legacy,index=i) }}
        }
        itemsIndexed(events){i,event->
            val at=event.at.atZone(zone)
            val day=at.toLocalDate()
            if(i==0 || events[i-1].at.atZone(zone).toLocalDate()!=day){
                SectionLabel(when(day){today->"今天";today.minusDays(1)->"昨天";else->day.toString()})
            }
            val origin=sourceRow(event.source,event.song,lists)
            Row(Modifier.fillMaxWidth().padding(top=7.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                Text(at.format(clock),fontSize=13.sp,color=Accent)
                if(origin!=null)Text(displayLabel("来自 ")+origin.title+"  ›",
                    Modifier.weight(1f).padding(start=12.dp).waveClick("查看播放来源"){c.push(origin)}.padding(vertical=7.dp),
                    fontSize=13.sp,maxLines=1,overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
            Track(c,event.song){ c.start(event.song,songs,index=i) }
        }
        item {
            when {
                loading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                error.isNotBlank() -> WaveTextButton({retry++}) { Text(displayLabel(if(error.contains("可重试") && c.status.contains("可重试")) "重试" else error+" · 重试")) }
                next!=null -> WaveTextButton({before=next},Modifier.fillMaxWidth()){Text(word(R.string.s_recent))}
                events.isEmpty() -> Text(displayLabel("暂无可读取的播放记录"))
            }
        }
    }
}
