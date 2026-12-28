package io.github.lizhongpin167.nightwave.ui

import androidx.compose.ui.layout.onPlaced
import io.github.lizhongpin167.nightwave.orbit.coverTravel

import io.github.lizhongpin167.nightwave.R
import androidx.core.content.edit
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.*

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.ui.window.Dialog

// Clip before applying parallax: text on two translucent surfaces must never overlap.
internal fun Modifier.pageDepth(parent: Boolean, edge: Float, hidden: () -> Float) =
    clip(androidx.compose.ui.graphics.RectangleShape).graphicsLayer {
        val amount = hidden().coerceIn(0f, 1f)
        translationX = if (parent) size.width * .82f * edge * amount else 0f
        scaleX = 1f - .04f * amount
        scaleY = scaleX
        alpha = 1f - (if (parent) .45f else .15f) * amount
        clip = amount > 0f
        shape = RoundedCornerShape(28.dp * amount)
    }

@Composable internal fun <T> SlidePage(value:T, root:T, active:Boolean, back:()->Unit, body:@Composable (T)->Unit) {
    PageTravel(value, root, active, back, false, { _, _ -> false }, body)
}

// Each pager owns its own overlay; do not match off-screen tabs or the player.
@Composable internal fun <T> ArtworkPage(value:T, root:T, active:Boolean, back:()->Unit,
    anchored: (T, T) -> Boolean = { _, _ -> false }, body:@Composable (T)->Unit) {
    PageTravel(value, root, active, back, LocalNightMotion.current.decorative, anchored, body)
}

@Composable private fun <T> PageTravel(value:T, root:T, active:Boolean, back:()->Unit,
                                     shareArt:Boolean, anchored: (T, T) -> Boolean, body:@Composable (T)->Unit) {
    var edge by remember { mutableFloatStateOf(1f) }
    val timing = LocalNightMotion.current
    val duration = timing.duration(NightMotion.PAGE)
    val travel = timing.travel<Float>(NightMotion.PAGE)
    val pages = backTransition(value, root, active, back, travel) { edge = it }
    LaunchedEffect(pages.currentState, pages.targetState) {
        if (pages.currentState == pages.targetState) edge = 1f
    }
    // The hub pops its stack before composition. Keep the outgoing page's parent
    // so a nested return animates in reverse even after root has already changed.
    val previousParent = remember(pages.currentState) { root }
    val from = pages.currentState
    val to = pages.targetState
    val trip = if (shareArt && from != to) remember(from, to) { TabArtTrip() } else null
    pages.AnimatedContent(Modifier.fillMaxSize().clip(RectangleShape).then(trip?.overlay ?: Modifier), transitionSpec = {
        val pop = targetState == previousParent || targetState == root
        // The shared cover travels in viewport coordinates. Sliding both its slots
        // a full screen underneath it leaves two visible holes on wide tablets.
        if (shareArt && anchored(initialState, targetState)) {
            val fade = duration * 3 / 5
            return@AnimatedContent ContentTransform(
                fadeIn(tween(fade, duration - fade, easing = LinearEasing)),
                fadeOut(tween(fade, easing = LinearEasing)),
                if (pop) -1f else 1f, sizeTransform = null)
        }
        val slide = tween<IntOffset>(duration, easing = LinearEasing)
        val sign = if (pop) edge else 1f
        val enter = slideInHorizontally(slide) { if (pop) (-sign * it).toInt() else it }
        val exit = slideOutHorizontally(slide) { if (pop) (sign * it).toInt() else -it }
        ContentTransform(enter, exit, if (pop) -1f else 1f, sizeTransform = null)
    }) { shown ->
        val hidden = transition.animateFloat({ tween(duration, easing = LinearEasing) }, label = "depth") {
            if (it == EnterExitState.Visible) 0f else 1f
        }
        val page = if (trip != null && (shown == from || shown == to))
            remember(trip, shown) { TabArtPage(trip, shown == from, hidden) } else null
        val depth = if (shareArt && anchored(from, to)) Modifier.fillMaxSize()
            else Modifier.fillMaxSize().pageDepth(shown == root || shown == previousParent, edge) { hidden.value }
        Box(if (page == null) depth else depth.onPlaced { page.root = it }) {
            CompositionLocalProvider(LocalTabArtwork provides page) { body(shown) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun VoyageDialog(onDismissRequest:()->Unit,title:@Composable ()->Unit,
    text:@Composable ()->Unit,confirmButton:@Composable ()->Unit,dismissButton:@Composable ()->Unit={}, denseGlass:Boolean=false) {
    Dialog(onDismissRequest) {
        WindowTouch {
            val scheme=MaterialTheme.colorScheme
            val shape=RoundedCornerShape(26.dp)
            val tint=lerp(scheme.surface,scheme.primary,.095f)
            val material=if(LocalFlowGlass.current) Modifier
                // A dialog floats over readable rows, not just artwork. Keep the
                // luminous rim, but block text from the previous surface.
                .background(tint.copy(alpha=if(denseGlass) 1f else .97f),shape).glassPanel(shape,tint)
            else Modifier.clip(shape).background(tint).border(1.dp,scheme.onSurface.copy(alpha=.18f),shape)
            Column(Modifier.fillMaxWidth().padding(vertical=16.dp).then(material).padding(20.dp),
                verticalArrangement=Arrangement.spacedBy(12.dp)){
                ProvideTextStyle(MaterialTheme.typography.titleLarge){ title() }
                Box(Modifier.weight(1f,fill=false)){text()}
                FlowRow(Modifier.fillMaxWidth(),
                    horizontalArrangement=Arrangement.spacedBy(6.dp, Alignment.End),
                    verticalArrangement=Arrangement.spacedBy(4.dp)) {
                    dismissButton()
                    confirmButton()
                }
            }
        }
    }
}

@Composable internal fun SidecarSwitch() {
    val prefs=LocalContext.current.getSharedPreferences("music_tree",0)
    var save by remember { mutableStateOf(prefs.getBoolean("sidecars",false)) }
    Row(verticalAlignment=Alignment.CenterVertically) {
        Text(displayLabel("单独保存歌词和封面"), Modifier.weight(1f).padding(vertical=12.dp).padding(end=8.dp),
            fontWeight=FontWeight.Medium)
        WaveSwitch(save,{save=it;prefs.edit { putBoolean("sidecars",it) }})
    }
}
internal val Track.albumIdentity get() = Triple(sourceId,album,albumArtist.ifBlank { artist })
internal fun List<Track>.albumFace() = firstOrNull { it.cover.isNotBlank() } ?: first()

internal fun unheardAlbums(songs:List<Track>):List<Track> = songs.asSequence()
    .filter { MetadataCache.known(it.album) && it.album!="未知专辑" }
    .groupBy { it.albumIdentity }.values
    .filter { album -> album.none{it.recent>0} }
    .map { group -> group.albumFace() }
    .sortedByDescending {it.modified}

@Composable internal fun Discovery(songs:List<Track>,open:(String)->Unit,limit:Int) {
    val albums=remember(songs){unheardAlbums(songs)}
    if(albums.isEmpty()) return
    Column {
        Row(verticalAlignment=Alignment.CenterVertically) {
            Text(word(R.string.discover),Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.Bold)
            WaveTextButton({open("挖掘专辑")}){Text(word(R.string.all));Icon(Icons.Outlined.ChevronRight,null,Modifier.size(18.dp))}
        }
        LazyRow(horizontalArrangement=Arrangement.spacedBy(12.dp)){
            items(albums.take(limit),key={it.id}) { t->
                Column(Modifier.width(134.dp).waveClick{open("discover:"+t.id)}) {
                    key(t.id,t.cover) {
                        Box(Modifier.size(134.dp).coverTravel("discover:"+t.id).clip(RoundedCornerShape(18.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),contentAlignment=Alignment.Center) {
                            Icon(WaveIcons.Album,null,Modifier.size(38.dp))
                            if(t.cover.isNotBlank()) coil.compose.AsyncImage(model=t.cover,contentDescription=t.album,
                                contentScale=androidx.compose.ui.layout.ContentScale.Crop,modifier=Modifier.fillMaxSize())
                        }
                    }
                    Text(t.album,Modifier.padding(top=7.dp),maxLines=1,overflow=TextOverflow.Ellipsis)
                    Text(t.albumArtist.ifBlank{t.artist},fontSize=12.sp,maxLines=1,overflow=TextOverflow.Ellipsis,color=LocalContentColor.current.copy(alpha=.65f))
                }
            }
        }
    }
}
@Composable internal fun AlbumBrowser(screen:String,songs:List<Track>,model:PlayerModel,open:(String)->Unit,add:(Track)->Unit) {
    val selected=remember(screen,songs){songs.find{it.id==screen.removePrefix("discover:")}}
    val rows=remember(selected,songs){if(selected==null)unheardAlbums(songs) else songs.filter{
        it.albumIdentity==selected.albumIdentity
    }}
    LazyColumn(contentPadding=PaddingValues(18.dp,8.dp,18.dp,LocalLibraryBottomPadding.current+20.dp)){
        if(selected!=null)item{
            if (selected.cover.isBlank()) Text(selected.album,fontSize=22.sp,fontWeight=FontWeight.Bold)
            else io.github.lizhongpin167.nightwave.orbit.AlbumHero(selected.album, selected.cover, screen)
        }
        items(rows,key={it.id}){t->
            if(selected!=null)TrackRow(t,model,{model.play(t,rows, fromAlbum = true)},{add(t)})
            else Row(Modifier.fillMaxWidth().waveClick{open("discover:"+t.id)}.padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
                Cover(t.cover,Modifier.size(54.dp).coverTravel("discover:"+t.id).clip(RoundedCornerShape(12.dp)))
                Text(t.album,Modifier.padding(12.dp))
            }
        }
    }
}


