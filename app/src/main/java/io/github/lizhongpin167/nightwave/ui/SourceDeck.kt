package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.lizhongpin167.nightwave.data.*

internal val Track.hasAlbum get()=album.isNotBlank() && album!="未知专辑"
internal fun artistCount(songs:List<Track>)=songs.mapTo(hashSetOf(),Track::artist).size
internal fun albumCount(songs:List<Track>)=songs.asSequence().filter { it.hasAlbum }.map { it.albumIdentity }.toSet().size

// Count the same rows as LibraryPage: album identity includes the owning source.
internal data class DeckStats(val songs:Int,val artists:Int,val albums:Int,val favorites:Int,val recent:Int)
internal fun deckStats(songs:List<Track>)=DeckStats(songs.size,artistCount(songs),albumCount(songs),
    songs.count { it.favorite },songs.count { it.recent>0 })

@Composable private fun DeckSelector(rows:List<Source>,tracks:List<Track>,id:String,choose:(String)->Unit) {
    val counts=remember(tracks){tracks.groupingBy { it.sourceId }.eachCount()}
    val state=rememberLazyListState()
    val pos=rows.indexOfFirst { it.id==id }+1
    val motion=LocalNightMotion.current
    LaunchedEffect(pos) {
        if(state.layoutInfo.visibleItemsInfo.none {it.index==pos}) {
            if(motion.enabled) state.animateScrollToItem(pos) else state.scrollToItem(pos)
        }
    }
    val accent=MaterialTheme.colorScheme.primary
    val shape=RoundedCornerShape(24.dp)
    LazyColumn(Modifier.fillMaxWidth().glassPanel(shape,MaterialTheme.colorScheme.surface),state,
        contentPadding=PaddingValues(7.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
        items(rows.size+1,key={if(it==0) "" else rows[it-1].id}) { i ->
            val row=rows.getOrNull(i-1)
            val key=row?.id.orEmpty()
            val active=key==id
            val amount by animateFloatAsState(if(active)1f else 0f,motion.transition(280),label="source selection")
            val pill=RoundedCornerShape(19.dp)
            Row(Modifier.fillMaxWidth().clip(pill).background(Brush.linearGradient(listOf(
                accent.copy(alpha=.28f*amount),accent.copy(alpha=.08f*amount))))
                .border(1.dp,accent.copy(alpha=.48f*amount),pill)
                .semantics { selected=active }.waveClick {choose(key)}.padding(12.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                if(row!=null) ServerIcon(SourceKind.valueOf(row.kind),36.dp)
                else Icon(WaveIcons.LibraryMusic,null,Modifier.size(36.dp).padding(4.dp),tint=accent)
                Column(Modifier.weight(1f)) {
                    Text(if(row!=null)shownSource(rows,row) else displayLabel("全部来源"),fontWeight=FontWeight.SemiBold,
                        fontSize=16.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                    Text(quantityLabel(R.plurals.song_count, if(row==null) tracks.size else counts[key]?:0),fontSize=12.sp,
                        color=LocalContentColor.current.copy(alpha=.73f))
                }
                if(active) Icon(Icons.Default.CheckCircle,null,Modifier.size(18.dp),tint=accent)
            }
        }
    }
}

@Composable private fun RowScope.Metric(label:String,count:Int,open:(String)->Unit) {
    val accent=MaterialTheme.colorScheme.primary
    Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).waveClick(displayLabel("查看")+" "+displayLabel(label)){open(label)}
        .padding(vertical=10.dp),horizontalAlignment=Alignment.CenterHorizontally) {
        Text(count.toString(),fontSize=if(count>=100000)16.sp else 22.sp,fontWeight=FontWeight.Bold,maxLines=1,
            overflow=TextOverflow.Ellipsis)
        // The label shares the number's axis. The static chevron uses only spare space.
        Layout(modifier=Modifier.fillMaxWidth(), content={
            Text(displayLabel(label),fontSize=13.sp,color=accent,maxLines=1,overflow=TextOverflow.Ellipsis)
            Icon(Icons.Default.ChevronRight,null,Modifier.size(15.dp),tint=accent)
        }) { children, constraints ->
            val loose=constraints.copy(minWidth=0,minHeight=0)
            val text=children[0].measure(loose)
            val arrow=children[1].measure(loose)
            val width=constraints.maxWidth
            val height=maxOf(text.height,arrow.height)
            val start=(width-text.width+1)/2
            val end=start+text.width
            layout(width,height) {
                text.placeRelative(start,(height-text.height)/2)
                if(end+arrow.width<=width) {
                    arrow.placeRelative(end,(height-arrow.height)/2)
                }
            }
        }
    }
}

@Composable internal fun SourceDeck(rows:List<Source>, tracks:List<Track>, scope:String,
    choose:(String)->Unit,open:(String)->Unit,folder:()->Unit, actions:@Composable (Source)->Unit, plugins:@Composable ()->Unit) {
    val motion=LocalNightMotion.current
    val current=rows.firstOrNull { it.id==scope }
    val id=current?.id.orEmpty()
    val accent=MaterialTheme.colorScheme.primary
    val bottom=LocalLibraryBottomPadding.current
    val scroll=rememberLazyListState()
    val pick:(String)->Unit={key -> if(key!=scope) choose(key)}
    LaunchedEffect(id) { if(scroll.firstVisibleItemIndex!=0 || scroll.firstVisibleItemScrollOffset!=0)
        if(motion.enabled) scroll.animateScrollToItem(0) else scroll.scrollToItem(0) }
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal=18.dp)) {
        val wide=maxWidth>=690.dp
        val deckWidth=(maxWidth*.34f).coerceIn(232.dp,340.dp)
        Row(Modifier.fillMaxSize(),horizontalArrangement=Arrangement.spacedBy(18.dp)) {
            if(wide) Column(Modifier.width(deckWidth).padding(top=10.dp,bottom=bottom+20.dp)) {
                DeckSelector(rows,tracks,id,pick)
            }
            Column(Modifier.weight(1f)) {
                if(!wide) Box(Modifier.fillMaxWidth().padding(top=8.dp,bottom=4.dp)) { ScopeStrip(rows,tracks,id,pick) }
                LazyColumn(Modifier.fillMaxSize(),state=scroll,contentPadding=PaddingValues(top=10.dp,bottom=bottom+20.dp),
                    verticalArrangement=Arrangement.spacedBy(14.dp)) {
                    item {
                        GlassGroup(26.dp,MaterialTheme.colorScheme.surface,PaddingValues(16.dp)) {
                            AnimatedContent(id,transitionSpec={
                                if(!motion.enabled) EnterTransition.None togetherWith ExitTransition.None
                                else (fadeIn(tween(230,60))+slideInVertically(tween(310)){it/12}) togetherWith fadeOut(tween(130))
                            },label="source summary") { key ->
                                val source=rows.find { it.id==key }
                                val stats=remember(tracks,key){deckStats(scopedSongs(tracks,key))}
                                val flash=remember { Animatable(if(motion.enabled)0f else 1f) }
                                LaunchedEffect(motion.enabled){if(motion.enabled)flash.animateTo(1f,tween(590)) else flash.snapTo(1f)}
                                Column(Modifier.fillMaxWidth()) {
                                    Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically,
                                        horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                                        Box(Modifier.size(56.dp).graphicsLayer {
                                            scaleX=.86f+.14f*flash.value;scaleY=scaleX
                                        },contentAlignment=Alignment.Center) {
                                            if(source!=null) ServerIcon(SourceKind.valueOf(source.kind),54.dp)
                                            else Icon(WaveIcons.LibraryMusic,null,Modifier.size(39.dp),tint=accent)
                                        }
                                        Column(Modifier.weight(1f)) {
                                            Text(if(source==null)displayLabel("全部来源") else shownSource(rows,source),fontWeight=FontWeight.Bold,
                                                fontSize=21.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                                            Text(source?.let{ displayLabel(it.status) } ?: quantityLabel(R.plurals.source_count, rows.size),fontSize=13.sp,lineHeight=20.sp,
                                                color=LocalContentColor.current.copy(alpha=.75f))
                                        }
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    Rule()
                                    Row(Modifier.fillMaxWidth().padding(top=6.dp)) {
                                        Metric("全部歌曲",stats.songs,open)
                                        Metric("歌手",stats.artists,open)
                                        Metric("专辑",stats.albums,open)
                                    }
                                    Rule()
                                    Entry(WaveIcons.FavoriteBorder,"我的收藏",stats.favorites.toString()){open("我的收藏")}
                                    Rule()
                                    Entry(Icons.Default.History,"最近播放",stats.recent.toString()){open("最近播放")}
                                }
                            }
                        }
                    }
                    if(current!=null) item(key="actions:"+current.id) { actions(current) }
                    item { Panel { Entry(Icons.Default.CreateNewFolder,"授权音乐文件夹",action=folder) } }
                    item { plugins() }
                }
            }
        }
    }
}
