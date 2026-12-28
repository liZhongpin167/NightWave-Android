package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.lizhongpin167.nightwave.data.*

internal fun scopedSongs(tracks: List<Track>, id: String) =
    if (id.isEmpty()) tracks else tracks.filter { it.sourceId == id }

internal fun stableHero(tracks: List<Track>, id: String): Track? =
    tracks.firstOrNull { it.id == id } ?: tracks.filter { it.cover.isNotBlank() }.randomOrNull()
        ?: tracks.firstOrNull()

internal fun sourceTitle(rows:List<Source>, item:Source):String {
    val same = rows.filter { it.name==item.name }
    return if(same.size<2) item.name else item.name+" · "+(same.indexOfFirst { it.id==item.id }+1)
}

@Composable internal fun ScopeStrip(rows:List<Source>, tracks:List<Track>, current:String, choose:(String)->Unit) {
    val counts=remember(tracks){tracks.groupingBy { it.sourceId }.eachCount()}
    val scroll=rememberLazyListState()
    val selectedIndex=rows.indexOfFirst { it.id==current }+1
    val motion=LocalNightMotion.current
    LaunchedEffect(selectedIndex) {
        val info=scroll.layoutInfo
        if(info.visibleItemsInfo.none { it.index==selectedIndex && it.offset>=0 && it.offset+it.size<=info.viewportEndOffset }) {
            if(motion.enabled) scroll.animateScrollToItem(selectedIndex) else scroll.scrollToItem(selectedIndex)
        }
    }
    LazyRow(state=scroll,horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        items(rows.size+1,key={if(it==0) "" else rows[it-1].id}) { index ->
            val item=rows.getOrNull(index-1)
            val id=item?.id.orEmpty()
            val active=id==current
            SourceChip(active, if(item==null) displayLabel("全部来源") else shownSource(rows,item),
                if(item==null) tracks.size else counts[id]?:0, {choose(id)}) { tint ->
                if(item!=null) ServerIcon(SourceKind.valueOf(item.kind),24.dp)
                else Icon(WaveIcons.LibraryMusic,null,Modifier.size(20.dp),tint=tint)
            }
        }
    }
}

@Composable internal fun SourceChip(
    active: Boolean, label: String, count: Int?, choose: () -> Unit,
    modifier: Modifier = Modifier, iconOnly: Boolean = false, picker: Boolean = false,
    selection: Float? = null,
    icon: @Composable (androidx.compose.ui.graphics.Color) -> Unit
) {
    val motion=LocalNightMotion.current
    val scheme=MaterialTheme.colorScheme
    val tint = if (selection == null) animateColorAsState(if(active) scheme.primary else scheme.onSurface,
        motion.transition(220),label="source tint").value
    else androidx.compose.ui.graphics.lerp(scheme.onSurface, scheme.primary, selection)
    val glass = selection ?: androidx.compose.animation.core.animateFloatAsState(if(active)1f else 0f,
        motion.transition(280),label="scope glass").value
    val light = isLightGlass()
    val wash = if (light) .26f else 1f
    val shape=if (iconOnly) CircleShape else RoundedCornerShape(22.dp)
    Row(modifier.heightIn(min=48.dp).surfacePull(shape)
        .background(Brush.linearGradient(listOf(tint.copy(alpha=(.09f+.16f*glass)*wash),
            tint.copy(alpha=(.035f+.085f*glass)*wash))),shape)
        .border(1.dp,tint.copy(alpha=if (light) .045f+.22f*glass else .10f+.37f*glass),shape)
        .actionGlass(shape, intensity = .52f + .41f * glass)
        .semantics { if (!picker) selected=active; if(iconOnly) contentDescription=label }
        .waveClick { choose() }.padding(horizontal=if(iconOnly) 0.dp else if(count == null) 6.dp else 13.dp),
        verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(if(count == null) 5.dp else 8.dp, Alignment.CenterHorizontally)) {
        icon(tint)
        if (!iconOnly) Text(label,Modifier.widthIn(max=154.dp),
            fontSize=14.sp,fontWeight=if(active) FontWeight.Bold else FontWeight.Normal,maxLines=1,overflow=TextOverflow.Ellipsis)
        if (count != null) Text(count.toString(),color=tint,fontSize=12.sp)
    }
}

@Composable internal fun shownSource(rows:List<Source>,item:Source):String {
    val shown=sourceTitle(rows,item)
    return if(item.kind=="LOCAL" && item.name=="手机音乐" || item.kind=="FNMUSIC" && item.name=="飞牛音乐")
        displayLabel(item.name)+shown.removePrefix(item.name) else shown
}
