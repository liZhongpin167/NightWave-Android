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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.*

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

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

// A full-width slide leaves two adjoining viewports, even on translucent themes.
// Only the parent content, not its viewport, moves more slowly than the finger.
internal fun predictivePagePop(edge: Float, duration: Int): ContentTransform {
    val slide = tween<IntOffset>(duration, easing = LinearEasing)
    return ContentTransform(
        slideInHorizontally(slide) { (-edge * it).toInt() },
        slideOutHorizontally(slide) { (edge * it).toInt() },
        -1f, sizeTransform = null
    )
}

internal fun predictiveParentCompensation(edge: Float, hidden: Float) =
    edge * .82f * hidden.coerceIn(0f, 1f)

internal fun predictiveParentShade(hidden: Float) = .36f * hidden.coerceIn(0f, 1f)

internal fun Modifier.predictivePageDepth(parent: Boolean, edge: Float, hidden: () -> Float): Modifier {
    val viewport = clip(RectangleShape)
    if (!parent) return viewport
    // Shade the entire exposed strip, including gaps between cards. Applying
    // alpha to the content instead would wash the text out on a light backdrop.
    return viewport.drawWithContent {
        drawContent()
        drawRect(Color.Black, alpha = predictiveParentShade(hidden()))
    }.graphicsLayer {
        translationX = size.width * predictiveParentCompensation(edge, hidden())
    }
}

// AnimatedContent keeps both pages alive. The departing page is still needed for artwork
// and back previews, but must not start another visit from underneath the incoming one.
internal fun Modifier.pageInput(enabled: Boolean): Modifier = if (enabled) this else
    semantics { invisibleToUser() }.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
            }
        }
    }

@Composable internal fun <T> SlidePage(value:T, root:T, active:Boolean, back:()->Unit, body:@Composable (T)->Unit) {
    PageTravel(value, root, active, back, false, { _, _ -> false }, { _, _ -> false }, { _, _ -> false }, body)
}

// Each pager owns its own overlay; do not match off-screen tabs or the player.
@Composable internal fun <T> ArtworkPage(value:T, root:T, active:Boolean, back:()->Unit,
    anchored: (T, T) -> Boolean = { _, _ -> false },
    playlistCover: (T, T) -> Boolean = { _, _ -> false },
    artistLift: (T, T) -> Boolean = { _, _ -> false }, clock: PageClock<T>? = null,
    body:@Composable (T)->Unit) {
    // Keep the tapped cover in place before either endpoint is recorded.
    val gallery = rememberLazyListState()
    CompositionLocalProvider(LocalGalleryScroll provides gallery) {
        PageTravel(value, root, active, back, LocalNightMotion.current.decorative, anchored, playlistCover, artistLift, body, clock)
    }
}

internal class PageClock<T>(
    val pages: Transition<T>, val direction: State<Float>, private val originParent: State<T>,
    val trip: TabArtTrip? = null
) {
    // The stack has already popped when a button-driven return is composed.
    // Compare with the outgoing visit's parent, not the newly visible grandparent.
    val returning get() = pages.currentState != pages.targetState &&
        (direction.value != 0f || pages.targetState == originParent.value)
    fun withTrip(value: TabArtTrip?) = if (value == null) this else PageClock(pages, direction, originParent, value)
}

// One seekable clock for both the Scaffold header and its active page. Offscreen
// tabs and nested routes still own independent transitions.
@Composable internal fun <T> rememberPageClock(value:T, root:T, active:Boolean, back:()->Unit,
    shareArt:Boolean, playlistCover:(T,T)->Boolean, artistLift:(T,T)->Boolean): PageClock<T> {
    // Zero distinguishes ordinary navigation (including a Back button tap) from
    // a gesture. Keep the signed edge through the release and rewind frames.
    val direction = remember { mutableFloatStateOf(0f) }
    var edge by direction
    val timing = LocalNightMotion.current
    val pose = remember { SeekableTransitionState(value) }
    val travel = when {
        // The cover's travel band already eases its ends. Easing the clock as well
        // lands the image long before the rest of the page has finished moving.
        shareArt && playlistCover(pose.currentState, value) ->
            tween<Float>(timing.duration(NightMotion.ART), easing = LinearEasing)
        shareArt && artistLift(pose.currentState, value) ->
            tween<Float>(timing.duration(NightMotion.ART), easing = NightMotion.Player)
        else -> timing.travel<Float>(NightMotion.PAGE)
    }
    val pages = backTransition(value, root, active, back, travel, state = pose) { edge = it }
    LaunchedEffect(pages.currentState, pages.targetState) {
        if (pages.currentState == pages.targetState) edge = 0f
    }
    // The next visit can arrive before the previous entrance finishes. In that
    // case currentState still points one visit further back, so capture the
    // parent on the logical visit change, not on the animation's final frame.
    val lastParent = remember { mutableStateOf(root) }
    val leavingParent = remember(value) { lastParent.value }
    SideEffect { lastParent.value = root }
    val originParent = rememberUpdatedState(if (pages.currentState == value) root else leavingParent)
    return remember(pages, direction) { PageClock(pages, direction, originParent) }
}

@Composable private fun <T> PageTravel(value:T, root:T, active:Boolean, back:()->Unit,
                                     shareArt:Boolean, anchored: (T, T) -> Boolean,
                                     playlistCover: (T, T) -> Boolean, artistLift: (T, T) -> Boolean,
                                     body:@Composable (T)->Unit, shared: PageClock<T>? = null) {
    val clock = shared ?: rememberPageClock(value, root, active, back, shareArt, playlistCover, artistLift)
    val edge by clock.direction
    val pages = clock.pages
    val duration = LocalNightMotion.current.duration(if (shared?.trip != null) NightMotion.ART else NightMotion.PAGE)
    val from = pages.currentState
    val to = pages.targetState
    val preview = LocalPredictiveBack.current && edge != 0f && from != to
    val external = shared?.trip
    val trip = external ?: if (shareArt && !preview && from != to) remember(from, to) {
        TabArtTrip(if (playlistCover(from, to)) clock.returning else null)
    } else null
    val overlay = if (external != null) Modifier else trip?.overlay ?: Modifier
    pages.AnimatedContent(Modifier.fillMaxSize().clip(RectangleShape).then(overlay), transitionSpec = {
        val pop = clock.returning
        // A gesture moves whole pages. Taps still fly the shared artwork on its own.
        if (pop && edge != 0f) return@AnimatedContent predictivePagePop(edge, duration)
        // The song cover isn't a portrait. Lift the artist above the playlist instead,
        // seeking the same animation backwards when the user cancels a back gesture.
        if (shareArt && artistLift(initialState, targetState)) {
            val slide = tween<IntOffset>(duration, easing = LinearEasing)
            val fade = duration * 3 / 4
            val enter = fadeIn(tween(fade, duration - fade, easing = LinearEasing)) +
                slideInVertically(slide) { if (pop) -it / 18 else it / 9 }
            val exit = fadeOut(tween(fade, easing = LinearEasing)) +
                slideOutVertically(slide) { if (pop) it / 9 else -it / 18 }
            return@AnimatedContent ContentTransform(enter, exit, if (pop) -1f else 1f, sizeTransform = null)
        }
        // The shared cover travels in viewport coordinates. Sliding both its slots
        // a full screen underneath it leaves two visible holes on wide tablets.
        if (shareArt && (anchored(initialState, targetState) || playlistCover(initialState, targetState))) {
            val fade = duration * 3 / 5
            return@AnimatedContent ContentTransform(
                fadeIn(tween(fade, duration - fade, easing = LinearEasing)),
                fadeOut(tween(fade, easing = LinearEasing)),
                if (pop) -1f else 1f, sizeTransform = null)
        }
        val slide = tween<IntOffset>(duration, easing = LinearEasing)
        val enter = slideInHorizontally(slide) { if (pop) -it else it }
        val exit = slideOutHorizontally(slide) { if (pop) it else -it }
        ContentTransform(enter, exit, if (pop) -1f else 1f, sizeTransform = null)
    }) { shown ->
        val hidden = transition.animateFloat({ tween(duration, easing = LinearEasing) }, label = "depth") {
            if (it == EnterExitState.Visible) 0f else 1f
        }
        val page = if (trip != null && (shown == from || shown == to))
            remember(trip, shown) { TabArtPage(trip, shown == from, hidden) } else null
        val depth = when {
            preview -> Modifier.fillMaxSize().predictivePageDepth(shown == to, edge) { hidden.value }
            shareArt && (anchored(from, to) || trip?.playlistReturn != null || artistLift(from, to)) ->
                Modifier.fillMaxSize()
            else -> Modifier.fillMaxSize().pageDepth(shown == (if (clock.returning) to else from), 1f) { hidden.value }
        }
        val staged = preview || trip?.playlistReturn != null || (shareArt && artistLift(from, to))
        // A delayed row has a hit box before its content is painted. Back is handled above
        // the content, so it remains interruptible while neither overlapping page is clickable.
        Box((if (page == null) depth else depth.onPlaced { page.root = it })
            .pageInput(shown == value && !staged)) {
            CompositionLocalProvider(LocalTabArtwork provides page) { body(shown) }
        }
    }
}

// Windows and the guide's welcome layer already have their parent underneath.
// Keep them mounted until the last frame, including when Back has no progress.
@Composable
internal fun dismissBack(
    enabled: Boolean, dismiss: () -> Unit, afterTravel: () -> Unit = dismiss
): Modifier {
    val motion = LocalNightMotion.current
    val predictive = LocalPredictiveBack.current
    val progress = remember(enabled, predictive, motion.enabled) { Animatable(0f) }
    var side by remember(progress) { mutableFloatStateOf(1f) }
    val finish: suspend () -> Unit = {
        progress.animateTo(1f, motion.travel(NightMotion.GLASS_OUT))
    }
    NightBackHandler(enabled, { fraction, edge ->
        side = edge
        progress.snapTo(fraction)
    }, {
        progress.animateTo(0f, spring(dampingRatio = 1f, stiffness = 480f))
    }, finish = finish, fallback = finish) {
        if (progress.value == 1f) afterTravel() else dismiss()
    }
    if (!enabled || !predictive || !motion.enabled) return Modifier
    return Modifier.graphicsLayer {
        val p = progress.value
        translationX = side * size.width * p
        alpha = 1f - p
    }.pageInput(progress.value == 0f)
}

@Composable
internal fun NightDialog(
    onDismissRequest: () -> Unit,
    properties: DialogProperties = DialogProperties(),
    content: @Composable () -> Unit
) {
    Dialog(onDismissRequest, properties) {
        // Register inside the dialog: its ComponentDialog, not the activity,
        // receives system back events. Keep the platform's outside-tap policy.
        val layer = dismissBack(properties.dismissOnBackPress && LocalPredictiveBack.current, onDismissRequest)
        Box(layer, propagateMinConstraints = true) { content() }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun VoyageDialog(onDismissRequest:()->Unit,title:@Composable ()->Unit,
    text:@Composable ()->Unit,confirmButton:@Composable ()->Unit,dismissButton:@Composable ()->Unit={}, denseGlass:Boolean=false) {
    NightDialog(onDismissRequest) {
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
                        Box(Modifier.size(134.dp).coverTravel("discover:"+t.id)
                            .background(MaterialTheme.colorScheme.surfaceVariant),contentAlignment=Alignment.Center) {
                            var failed by remember { mutableStateOf(false) }
                            if (t.cover.isBlank() || failed) {
                                Icon(WaveIcons.Album, null, Modifier.size(38.dp))
                            } else {
                                coil.compose.AsyncImage(model = t.cover, contentDescription = t.album,
                                    onError = { failed = true },
                                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize())
                            }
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
                Cover(t.cover,Modifier.size(54.dp).coverTravel("discover:"+t.id))
                Text(t.album,Modifier.padding(12.dp))
            }
        }
    }
}


