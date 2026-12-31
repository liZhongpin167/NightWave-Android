@file:OptIn(androidx.compose.animation.ExperimentalAnimationApi::class,androidx.compose.animation.ExperimentalSharedTransitionApi::class)
package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.unified.LocalMixedQueue
import io.github.lizhongpin167.nightwave.unified.unified

import androidx.compose.ui.graphics.graphicsLayer
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.content.edit
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import io.github.lizhongpin167.nightwave.provider.MusicProvider
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.Row as Line
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import coil.compose.AsyncImage
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.scale
import io.github.lizhongpin167.nightwave.NightWaveApp

private data class OrbitHeader(
    val title: String?, val sub: Boolean, val search: Boolean, val filter: Boolean,
    val playlistFilter: PlaylistFilter?,
    val devices: Boolean, val depth: Int, val index: Int, val playlist: Boolean, val searchPage: Boolean
)

// Keep each outgoing label and action bound to its own page, not the new controller state.
internal fun orbitSlide(timing: NightMotion, forward: Boolean, duration: Int): ContentTransform {
    val sign = if (forward) 1 else -1
    val slide = timing.transition<IntOffset>(duration)
    val enter = slideInHorizontally(slide) { sign * it / 6 } + fadeIn(timing.transition(duration))
    val exit = slideOutHorizontally(slide) { -sign * it / 6 } + fadeOut(timing.transition(duration))
    return ContentTransform(enter, exit, sizeTransform = SizeTransform { _, _ -> timing.transition(duration) })
}

// Both layouts share one controller, one progress clock and one membership lookup.
@Composable internal fun spotifyDockPlaying22(c: OrbitController, expanded: Boolean): Playing {
    val rawPlaying by c.state.collectAsStateWithLifecycle()
    val savedIds=c.savedIds
    val playing=rawPlaying.copy(metadata=rawPlaying.metadata?.let {
        it.copy(favorite=c.membership[it.id] ?: (it.id in savedIds))
    })
    LaunchedEffect(c,expanded,rawPlaying.id) {
        if(expanded)c.checkSaved(rawPlaying.id)
    }
    val from=if(expanded)c.track?.context else null
    LaunchedEffect(c,from) { if(from!=null)c.loadOrigin(from) }
    LaunchedEffect(c,playing.playing) {
        if (playing.playing) c.activity.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) { c.tick(); delay(240) }
        }
    }
    return playing
}

@Composable internal fun OnlineHost(provider:MusicProvider,c:OrbitController,a:Appearance){
    val port=provider.player
    val playing = spotifyDockPlaying22(c,c.expanded)
    val notice=remember{SnackbarHostState()}
    val localizedStatus=displayLabel(c.status)
    LaunchedEffect(c.status,c.connected) {
        val value=c.status
        if (c.connected && value=="曲库已更新") {
            notice.showSnackbar(localizedStatus, duration=SnackbarDuration.Short)
            if (c.status==value) c.status=""
            return@LaunchedEffect
        }
        if(c.expanded && c.status.isNotBlank() && !c.deviceSheet && !c.showOrder)
            android.widget.Toast.makeText(c.activity,localizedStatus,android.widget.Toast.LENGTH_SHORT).show()
        if(Order.entries.any{it.label==c.status})c.status=""
        if(c.connected && c.status==NETWORK_ERROR){
            delay(4000)
            if(c.status==NETWORK_ERROR)c.status=""
        }
    }
    val home = homeLayout(true)
    val homeHeader = rememberHomeHeader()
    if (c.connected) {
        var libraryOpened by remember(c) { mutableStateOf(false) }
        if (c.tab==1 && !libraryOpened) SideEffect { libraryOpened=true }
        val requested = remember(home,libraryOpened) { onlineFeeds(home, libraryOpened) }
        LaunchedEffect(c, requested, c.permissions) { c.loadHome(requested) }
    }
    val current = playing.metadata
    val fallback = remember(c.saved) { c.saved?.rows?.firstOrNull { !it.image.isNullOrBlank() }?.image }
    val art = current?.cover?.takeIf { it.isNotBlank() } ?: if (current == null && a.flowGlass) fallback.orEmpty() else ""
    val scope=rememberCoroutineScope()
    val pick=LocalModePicker.current
    var overlay by remember{mutableStateOf<Overlay?>(null)}
    var preferenceRoute by rememberSaveable { mutableStateOf("") }
    val renderedPreference = preferenceRoute
    val settings = renderedPreference.isNotEmpty()
    var setup by remember(c.connected){mutableStateOf(false)}
    val page=remember{c.activity.getSharedPreferences("last_page",0)}
    var greet by remember { mutableStateOf(page.getBoolean("greet",false)) }
    val welcome:(Boolean)->Unit={greet=it;page.edit { putBoolean("greet",it) }}
    val openPreference: (String) -> Unit = { preferenceRoute = it }
    fun select(tab:Int){
        preferenceRoute="";setup=false
        c.selectTab(tab)
    }
    val focus = rememberPlayerFocus(c.expanded && current != null)
    val rendered=c.trail.revision
    val shown=c.trail.entries.lastOrNull()
    val opened=c.expanded && current!=null
    val detailFilter = remember(c, c.detail != null, c.detailSource?.uri) {
        if (c.detail != null && c.detailSource?.uri.kind() == "playlist") PlaylistFilter() else null
    }
    val playlistFilter = when {
        shown != null -> shown.playlistFilter
        setup || settings || c.searching -> null
        else -> detailFilter
    }
    val filtering = playlistFilter?.expanded == true
    fun back(){
        // A header callback or gesture started on the outgoing artist must not
        // immediately collapse the player that the first Back just restored.
        if (rendered != c.trail.revision || opened != (c.expanded && current != null) ||
            renderedPreference != preferenceRoute) return
        when{
            focus.active->focus.close()
            opened->c.expanded=false
            filtering->playlistFilter?.close()
            c.trail.consumeBack(rendered, holdExit = current != null)->Unit
            settings->preferenceRoute=managementParent(renderedPreference)
            setup->setup=false
            c.searching->{c.searching=false;c.search=""}
            c.detail!=null->{c.detail=null;c.detailSource=null;c.detailArt=null;c.search=""}
            c.filterLibrary->{c.filterLibrary=false;c.search=""}
            c.search!=""->c.search=""
            c.librarySection->c.librarySection=false
            c.tab!=0->c.tab=0
            !c.connected->pick()
            else->c.activity.moveTaskToBack(true)
        }
    }
    BackHandler{back()}
    NightWaveTheme(a, art) { dynamic, playerBlur, libraryBlur ->
            val timing = LocalNightMotion.current
            val depth = LocalSheetFrost.current
            val sheetBack = LocalSheetBackAmount.current
            val tint = MaterialTheme.colorScheme.primary
            val sheetAmount = remember { mutableFloatStateOf(0f) }
            // Keep the player in the same layer when a sheet opens, including
            // its first frame (before ModalBottomSheet has an offset).
            val behindDialog = if (LocalFlowGlass.current && android.os.Build.VERSION.SDK_INT>=31)
                Modifier.graphicsLayer {
                    val amount = when {
                        overlay != null || depth.intValue > 1 -> 1f
                        depth.intValue == 1 -> 1f - (sheetBack?.floatValue ?: 0f)
                        !c.deviceSheet -> 0f
                        !timing.enabled -> 1f
                        else -> sheetAmount.floatValue
                    }
                    val px = 12.dp.toPx() * amount
                    renderEffect = if (px < .5f) null else androidx.compose.ui.graphics.BlurEffect(
                        px,px,androidx.compose.ui.graphics.TileMode.Clamp)
                } else Modifier
            Box(Modifier.fillMaxSize().then(behindDialog)){
                val scroll=androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                LaunchedEffect(opened,rendered) {
                    if (!opened) {
                        focus.close()
                        c.trail.finishPlayerReturn()
                    }
                }
                val playerParent = !filtering && c.trail.previewsPlayer(shown, opened, current != null)
                val playerAlbumExit = playerParent && shown?.item?.uri.kind() == "album"
                CompositionLocalProvider(LocalPlayerAlbumExit provides playerAlbumExit) {
                PlayerStage(current?.cover,opened,a,playing.playing,!c.deviceSheet && !focus.active,{c.expanded=false},playerBlur,
                    expand = { c.expanded = true }, backToPlayer = if (playerParent) ::back else null){full,links->
                    if(full && current!=null){
                        focus.Display(opened,current,playing,a,port) {
                            ExpandedPlayer(current,playing,a,port,dynamic,links,opened && !focus.active,
                                focus.open,
                            queue = if (playing.queueOwner != QueueOwner.NIGHTWAVE) null else { close -> QueuePane(c,close=close) }, close={c.expanded=false})
                        }
                    } else if (!full) LibrarySurface(art, a, libraryBlur) {
                        // Keep the departing detail under PlayerStage's moving mask.
                        DisposableEffect(c) { onDispose { c.trail.finishPlayerReturn() } }
                        val topItem=shown?.item
                        val kind=topItem?.uri.kind()
                        val target=if(kind=="album" || kind=="artist") {
                            val seed=rememberSeed(topItem?.image.orEmpty())
                            (rememberCoverAccent(seed) ?: Accent).copy(alpha=.29f)
                        } else Color.Transparent
                        val sky=androidx.compose.animation.animateColorAsState(target,timing.transition(340),label="detail sky")
                        Box(Modifier.fillMaxSize().drawBehind {
                            val shade=sky.value
                            if(shade.alpha>0f)drawRect(Brush.verticalGradient(listOf(shade,shade.copy(alpha=0f))))
                        })
                        val restoring = c.accountState == SpotifyAccountState.RESTORING
                        val needsSetup = c.accountState == SpotifyAccountState.SETUP
                        WaveFrame(current,playing,port,a,links,c.tab,c.tab.toFloat(),{ if (c.connected) select(it) },
                            { c.expanded = true },enabled=!needsSetup) { dock ->
                        Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()){
                            val sub=shown!=null || c.librarySection || setup || settings || c.detail!=null || c.searching || (needsSetup && c.tab!=1)
                            val libraryRoot = c.tab == 1 && !sub
                            val heading=when{
                                !sub && c.tab==0 -> null
                                shown?.let { it.fromSong || it.item.uri?.startsWith("spotify:artist:")==true } == true -> displayLabel("歌手")
                                shown!=null->shown.item.title
                                settings->displayLabel(renderedPreference)
                                setup || (needsSetup && !libraryRoot)->displayLabel("Spotify 设置")
                                c.searching->displayLabel(searchHeading(c.catalog))
                                c.detail!=null->displayLabel(c.detailTitle)
                                c.librarySection->displayLabel(c.libraryTab.label)
                                c.tab==1->io.github.lizhongpin167.nightwave.ui.displayLabel("音乐库")
                                c.tab==2->io.github.lizhongpin167.nightwave.ui.displayLabel("管理")
                                else->io.github.lizhongpin167.nightwave.ui.homePrompt()
                            }
                            val header = OrbitHeader(
                                heading, sub,
                                !needsSetup && shown==null && !settings && !setup && c.detail==null && !c.searching && c.tab!=2,
                                c.librarySection, playlistFilter, !needsSetup && !settings && !setup && (sub || c.tab!=1),
                                when {
                                    shown!=null -> 3 + c.trail.entries.size
                                    settings -> 1 + (if (needsSetup && c.tab != 1) 1 else 0) +
                                        (if (renderedPreference == MIGRATION_ROUTE) 1 else 0)
                                    c.detail!=null || c.searching -> 2
                                    sub -> 1
                                    else -> 0
                                },
                                if(c.librarySection) c.libraryTab.ordinal else c.tab,
                                c.detailArt!=null || kind=="playlist",
                                searchPage = c.searching && shown == null && !settings && !setup && !needsSetup
                            )
                            AnimatedContent(header, Modifier.fillMaxWidth().then(links.header),
                                contentKey = { if (it.index == 1 && !it.sub) "library" else it },
                                contentAlignment=Alignment.CenterStart, transitionSpec={
                                    // Search results can open another detail: only lift search over its parent.
                                    val opening = targetState.searchPage && initialState.depth < targetState.depth
                                    val closing = initialState.searchPage && targetState.depth < initialState.depth
                                    if (opening || closing) {
                                        val ms = timing.duration(NightMotion.PEER)
                                        val change = if (timing.decorative) searchPageTransition(closing, ms)
                                            else pageFade(closing, ms)
                                        return@AnimatedContent change.using(SizeTransform(clip = false) { _, _ ->
                                            timing.transition(NightMotion.PEER)
                                        })
                                    }
                                    val peer = targetState.depth == initialState.depth
                                    val forward = if(peer) targetState.index >= initialState.index else targetState.depth > initialState.depth
                                    val duration = when {
                                        peer -> NightMotion.PEER
                                        timing.decorative && (initialState.playlist || targetState.playlist) -> NightMotion.ART
                                        else -> NightMotion.PAGE
                                    }
                                    orbitSlide(timing, forward, duration)
                                }, label="Spotify header") { bar ->
                                val frame = when {
                                    !bar.sub && bar.index == 1 -> Modifier.padding(vertical = 10.dp).heightIn(min = 48.dp)
                                    bar.title != null -> Modifier.padding(vertical = if (LocalShortWindow.current) 2.dp else 9.dp)
                                        .heightIn(min = if (LocalShortWindow.current || LocalPageWidth.current < 340) 56.dp else 64.dp)
                                    LocalShortWindow.current -> Modifier.padding(vertical = 2.dp)
                                    else -> homeHeader.inset
                                }
                                Line(Modifier.fillMaxWidth().pageInput(bar==header).padding(horizontal = 16.dp).then(frame),
                                    verticalAlignment=Alignment.CenterVertically){
                                    if(bar.sub) PlayerButton(WaveIcons.Back,"返回",a.motion,::back)
                                    if(bar.title==null) {
                                        HomeIdentity(c.profile, c.profileImage, greet, Modifier.weight(1f).then(homeHeader.identity), owner=c.portraitOwner)
                                    } else WavePageTitle(bar.title, bar.sub, Modifier.weight(1f).padding(start=6.dp))
                                    if(bar.search) {
                                        PlayerButton(Icons.Outlined.Search,if(bar.filter)"筛选音乐库" else "搜索音乐",a.motion,{
                                            c.search=""
                                            if(bar.filter)c.filterLibrary=!c.filterLibrary else {c.catalog=true;c.searching=true}
                                        }, enabled = c.connected)
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    if (bar.playlistFilter != null) {
                                        PlaylistFilterButton(bar.playlistFilter)
                                        Spacer(Modifier.width(8.dp))
                                    }
                                    if(bar.devices) PlayerButton(Icons.Outlined.Devices,"切换设备",a.motion,c::showDevices,foreground=tint,enabled=c.connected)
                                }
                            }
                            val preferenceContent: @Composable (String) -> Unit = { entry ->
                                scroll.SaveableStateProvider(entry) {
                                    val prefs = (c.activity.application as NightWaveApp).preferences
                                    if (entry == "外观与动效") AppearancePanel(a, dynamic) { value ->
                                        scope.launch { prefs.saveChanges(a, value) }
                                    } else if (entry == "歌词显示") LyricSettingsPage(a) { value ->
                                        scope.launch { prefs.saveChanges(a, value) }
                                    } else ManagementPage(entry, a, openPreference, ::back) { value ->
                                        scope.launch { prefs.saveEffects(a, value) }
                                    }
                                }
                            }
                            if(!c.connected) {
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    ArtworkPage(renderedPreference, managementParent(renderedPreference),
                                        settings && !opened, ::back) { entry ->
                                        if (entry.isNotEmpty()) preferenceContent(entry)
                                        else LibraryLanding(c.tab == 1) {
                                            if (restoring) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("spotify-restoring"))
                                            else scroll.SaveableStateProvider("spotify-setup") {
                                                SpotifySetup(c, provider.account, openPreference) { overlay=Overlay.SignOut }
                                            }
                                        }
                                    }
                                }
                                if (restoring) dock()
                            } else{
                                val statusLine: @Composable () -> Unit = {
                                    if(!settings && !setup && !(c.tab==2 && !sub && c.status.contains("可重试")) && c.status!="曲库已更新" && c.status.isNotBlank() && !(shown!=null && c.status==NETWORK_ERROR))
                                        Text(displayLabel(c.status),Modifier.padding(horizontal=22.dp,vertical=4.dp),fontSize=13.sp,color=tint)
                                }
                                if (!libraryRoot) statusLine()
                                Box(Modifier.weight(1f)){
                                    val route=when {
                                        setup -> "spotify"
                                        settings -> renderedPreference
                                        c.searching -> "search"
                                        c.detail != null -> if (c.detailArt != null) "playlist" else "detail"
                                        c.librarySection -> "collection"
                                        else -> "tabs"
                                    }
                                    val body:@Composable (String)->Unit={ entry ->
                                        when(entry){
                                            "spotify"->SpotifySetup(c,provider.account,openPreference) { overlay=Overlay.SignOut }
                                            "外观与动效", "歌词显示", in managementPages -> preferenceContent(entry)
                                            "search"->SearchPane(c,provider.search)
                                            "collection"->scroll.SaveableStateProvider("collection") { CollectionPane(c) }
                                            "playlist", "detail"->{
                                                // Keep the outgoing content until the return animation finishes.
                                                val snapshot = remember { mutableStateOf(Triple(c.detail, c.detailSource, c.detailArt)) }
                                                val live = c.detail
                                                if (live != null && entry == route) {
                                                    val latest = Triple(live, c.detailSource, c.detailArt)
                                                    SideEffect { snapshot.value = latest }
                                                }
                                                val detail = c.detail ?: snapshot.value.first
                                                val source = if (c.detail != null) c.detailSource else snapshot.value.second
                                                val art = if (c.detail != null) c.detailArt else snapshot.value.third
                                                if (detail != null) key(source?.uri) {
                                                    // The outgoing visit keeps its own toolbar state until its cover lands.
                                                    val filter = remember { detailFilter }
                                                    DetailPane(c,detail,source, art = art, filter = filter)
                                                }
                                            }
                                            else -> NightTabs(c.tab, !opened && !sub && route == "tabs", ::back) { tab ->
                                                scroll.SaveableStateProvider(tab) {
                                                    when (tab) {
                                                        2 -> OnlineSettings(c,greet,welcome,openPreference,{setup=true}){overlay=it}
                                                        1 -> LibraryLanding {
                                                            Column(Modifier.fillMaxSize()) {
                                                                if (libraryRoot) statusLine()
                                                                LibraryHub(c,provider.library)
                                                            }
                                                        }
                                                        else -> HomePane(c, home, homeHeader)
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    // A player-owned detail previews the real player, not the browser underneath it.
                                    BrowseHost(c, provider.catalog, active = !opened && !playerParent && !filtering,
                                        playerOpen = opened, back = ::back) {
                                        val parent = if (c.librarySection && route != "collection") "collection"
                                            else managementParent(route, "tabs")
                                        val canPop = !opened && !filtering && shown==null && route != "tabs" &&
                                            (route != "collection" || !c.filterLibrary && c.search.isBlank())
                                        if(a.motion) ArtworkPage(route, parent, canPop, ::back,
                                            search = { it == "search" },
                                            playlistCover = { from, to -> from == "playlist" || to == "playlist" },
                                            body = body)
                                        else body(route)
                                    }
                                    SnackbarHost(notice, Modifier.align(Alignment.BottomCenter)) { data ->
                                        Surface(shape=RoundedCornerShape(22.dp),color=MaterialTheme.colorScheme.inverseSurface) {
                                            Text(displayLabel(data.visuals.message),Modifier.padding(horizontal=18.dp,vertical=10.dp),
                                                color=MaterialTheme.colorScheme.inverseOnSurface,fontSize=13.sp)
                                        }
                                    }
                                }
                                dock()
                            }
                        }
                        }
                    }
                }
                }
            }
            SpotifyDockSheets22(c, sheetAmount)
            if(overlay==Overlay.Account)AccountDialog(c,{overlay=null}){overlay=Overlay.SignOut}
            if(overlay==Overlay.Pins)PlaylistPicker(c){overlay=null}
            if(overlay==Overlay.SignOut)VoyageDialog(onDismissRequest={overlay=null},
                title={Text(word(R.string.s_end_ask))},text={Text(word(R.string.s_cleanup))},
                confirmButton={WaveTextButton({provider.account.signOut();overlay=null}){Text(word(R.string.s_ok))}},
                dismissButton={WaveTextButton({overlay=null}){Text(word(R.string.cancel))}})
    }
}

@Composable internal fun SpotifyDockSheets22(c: OrbitController, parentAmount: MutableFloatState? = null) {
    val sheetAmount = parentAmount ?: remember(c) { mutableFloatStateOf(0f) }
    if (parentAmount == null) {
        // Only player-originated visits belong to this temporary browser. A library
        // left open on the Spotify tab must not appear over another service.
        val destination = c.trail.current
        if (destination != null && c.trail.entries.any { it.fromPlayer }) {
            val rendered = c.trail.revision
            fun back() {
                val filter = destination.playlistFilter
                if (filter?.expanded == true) filter.close() else c.trail.consumeBack(rendered)
            }
            WaveSheet({ c.closeDockVisits22() }, frost = true) {
                val catalog = remember(c) { io.github.lizhongpin167.nightwave.provider.SpotifyProvider(c).catalog }
                Line(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PlayerButton(WaveIcons.Back,"返回",LocalNightMotion.current.enabled,::back)
                    WavePageTitle(destination.item.title, true, Modifier.weight(1f).padding(start = 6.dp))
                    PlaylistFilterButton(destination.playlistFilter)
                }
                Box(Modifier.fillMaxWidth().fillMaxHeight(.85f)) {
                    BrowseHost(c, catalog, destination.playlistFilter?.expanded != true, false, ::back) {}
                }
            }
        }
    }
    if (c.deviceSheet) CompositionLocalProvider(LocalQueueAmount provides sheetAmount) {
                DisposableEffect(Unit) { onDispose { sheetAmount.floatValue=0f } }
                ConnectPanel(c)
            }
            c.moreSong?.let { SongOptions(c,it) }
            if(c.askSaving) VoyageDialog(onDismissRequest={c.askSaving=false},
                title={Text(word(R.string.s_sync_favs))},
                text={Text(word(R.string.s_access_confirm))},
                confirmButton={WaveTextButton({c.askSaving=false;c.login(setOf(SAVE_SCOPE))}){Text(word(R.string.s_continue_access))}},
                dismissButton={WaveTextButton({c.askSaving=false}){Text(word(R.string.cancel))}})
            if(c.showOrder)OrderPicker(c)
}

internal fun OrbitController.closeDockVisits22() {
    while (trail.current != null && trail.entries.any { it.fromPlayer }) {
        val before = trail.revision
        trail.consumeBack(before)
        if (trail.revision == before) break
    }
}

@Composable internal fun SectionLabel(text:String) {
    Text(displayLabel(text),Modifier.padding(start=4.dp,top=6.dp,bottom=7.dp),fontWeight=FontWeight.SemiBold,fontSize=18.sp)
}
@Composable internal fun Thumb(url:String?,size:Dp){
    if (url.isNullOrBlank()) {
        Box(Modifier.size(size).background(Accent.copy(alpha = .12f), artworkShape()),
            contentAlignment = Alignment.Center) {
            Icon(WaveIcons.Album, displayLabel("封面"), Modifier.size(size * .50f), tint = Accent)
        }
        return
    }
    val context=androidx.compose.ui.platform.LocalContext.current
    val pixels=with(androidx.compose.ui.platform.LocalDensity.current){size.roundToPx()}
    val thumbnail=remember(url,pixels){coil.request.ImageRequest.Builder(context)
        .data(url).size(pixels).crossfade(false).build()}
    AsyncImage(thumbnail,displayLabel("封面"),Modifier.size(size).clip(artworkShape()).background(Color(0x203c4f68)),contentScale=ContentScale.Fit)
}
@Composable internal fun Caption(row:Row,modifier:Modifier){
    Column(modifier){
        Text(row.title,fontSize=16.sp,fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
        Text(row.subtitle,fontSize=13.sp,color=LocalContentColor.current.copy(alpha=.7f),maxLines=1,overflow=TextOverflow.Ellipsis)
    }
}
@Composable internal fun Track(c:OrbitController,row:Row,run:()->Unit){
    Track(c,row,null,run)
}
@Composable internal fun Track(c:OrbitController,row:Row,albumOrigin:String?,run:()->Unit){
    val eligible by remember(c,row.uri) { derivedStateOf {
        val cursor=c.queue.cursor(c.track)
        row.uri?.startsWith("spotify:track:")==true && cursor.valid && c.track?.shuffle==false &&
            c.queue.rows[cursor.index].uri!=row.uri && c.track?.row?.uri!=row.uri
    } }
    var insert by remember(row.uri,c.track?.row?.uri){mutableStateOf(false)}
    val mixed = LocalMixedQueue.current
    val mixedTrack = mixed != null && row.uri?.startsWith("spotify:track:") == true
    if(insert && eligible && !mixedTrack) QueuePane(c,row){insert=false}
    QueueSwipe(eligible || mixedTrack,null,{
        if (mixed != null && mixedTrack) mixed.insertNative(c.mixedOwner()?.let { row.unified(it) })
        else insert = true
    }) {
        Line(Modifier.fillMaxWidth().then(if (row.uri != null) Modifier.waveClick(onClick = run) else Modifier).padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically){
            if (albumOrigin == null) Thumb(row.image,48.dp)
            else Box(Modifier.coverTravel(albumOrigin), propagateMinConstraints = true) { Thumb(row.image,48.dp) }
            Caption(row,Modifier.weight(1f).padding(start=12.dp,end=8.dp))
            val active by remember(c, row) { derivedStateOf {
                val state = c.state.value
                val index = c.queue.cursor(c.track).index
                val matches = row.uri != null && (row.uri == state.id || row.uri == c.track?.original)
                matches && state.standbyLabel == null && (index < 0 || c.queue.rows[index] === row ||
                    c.queue.rows.none { it === row })
            } }
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                if(active) PlayingMark(LocalRowPlayback.current.playing,Accent)
                else if(c.membership[row.uri] ?: (row.uri?.let { it in c.savedIds } == true))Icon(Icons.Outlined.Favorite,displayLabel("已收藏"),Modifier.size(16.dp),tint=Accent)
            }
            Spacer(Modifier.width(4.dp))
            // Keep the 48dp touch and accessibility bounds. Scale only the glass
            // and its pressed state to 36dp, compensating the glyph to stay 21dp.
            if (row.uri != null) WaveIconButton({ c.moreSongOrigin = albumOrigin; c.moreSong = row },
                Modifier.size(48.dp).drawWithContent {
                    scale(.75f) { this@drawWithContent.drawContent() }
                }, quiet = true) {
                Icon(Icons.Outlined.MoreHoriz, displayLabel("歌曲选项"), Modifier.size(28.dp))
            } else Spacer(Modifier.size(48.dp))
        }
    }
}
@Composable internal fun FeedSheet(section: Block, rows: List<Row>, close: () -> Unit, open: (Row) -> Unit) {
    WaveSheet(close,queue=true,frost=true) {
        SectionLabel(section.title)
        LazyColumn {
            items(rows) { row ->
                Line(Modifier.fillMaxWidth().waveClick{close();open(row)}.padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                    if(section==Block.ARTISTS) ArtistPortrait(row.image, Modifier.size(48.dp)) else Thumb(row.image,48.dp)
                    Caption(row,Modifier.weight(1f).padding(horizontal=12.dp))
                    Icon(Icons.Outlined.ChevronRight,null)
                }
            }
        }
    }
}

@Composable internal fun ArtistPeriods(c: OrbitController) {
    Line(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Period.entries.forEach { period ->
            val active = c.artistPeriod == period
            Text(displayLabel(period.label),Modifier.filterPill(active, Accent.copy(alpha = if (active) .23f else .05f))
                .waveClick{c.selectPeriod(period)}.padding(horizontal=14.dp,vertical=8.dp),
                color=if(active) Accent else LocalContentColor.current,fontSize=13.sp)
        }
    }
}

@Composable private fun HomePane(c:OrbitController,home:List<Slot>,header:HomeHeader){
    val quickCols=(LocalPageWidth.current / 224).coerceIn(2,4)
    val saved=c.saved?.rows.orEmpty()
    val lists=c.lists?.rows.orEmpty()
    val available=remember(lists){lists.filter{it.uri!=null}}
    val sections = remember(home) { home.filter { it.enabled } }
    val enabled = remember(sections) { sections.map { it.block }.toSet() }
    val count = sections.find { it.block == Block.SHORTCUTS }?.count ?: 0
    val shortcuts = remember(lists,c.pins,count,saved.isNotEmpty()) {
        buildList<Row?> {
            if(saved.isNotEmpty()) add(null)
            addAll(homeLists(lists,c.pins))
        }.take(count)
    }
    val rail=remember(available,shortcuts){
        val pinned=shortcuts.mapNotNull{it?.uri}.toSet()
        available.sortedBy{it.uri in pinned}
    }
    val records=remember(saved,Block.RECORDS in enabled){
        if(Block.RECORDS in enabled) groupsOf(saved) else emptyList()
    }
    val faces=remember(records){records.map{it.face}}
    var browse by remember { mutableStateOf<Block?>(null) }
    fun open(section: Block, row: Row, rows: List<Row>) {
        browse=null
        when(section) {
            Block.ARTISTS -> c.push(row)
            Block.RECORDS -> c.showSongs(row.title,records.first{it.face===row}.tracks)
            Block.ALBUMS -> c.openAlbum(row)
            Block.LISTS -> c.playlist(row, row.playlistKey(PlaylistEntry.HOME))
            else -> c.start(row,rows)
        }
    }
    browse?.let { section ->
        val rows=if(section==Block.RECORDS) faces else c.feeds[section].orEmpty()
        FeedSheet(section, rows, {browse=null}) { open(section,it,rows) }
    }
    LazyColumn(Modifier.fillMaxSize().then(header.content),state=header.list,contentPadding=PaddingValues(19.dp,0.dp,19.dp,12.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
        // Hold the first visible key while asynchronous feeds replace the empty home.
        // Without an anchor LazyColumn keeps the customization footer in view.
        item("home-origin") { Spacer(Modifier.height(1.dp)) }
        if(c.loading.isNotEmpty() && c.saved==null && c.lists!=null)item{ Text(displayLabel(c.loading),color=Accent,fontSize=13.sp);LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if(!c.personal && enabled.any{it in listOf(Block.TOP,Block.HALF,Block.YEAR,Block.ARTISTS,Block.HISTORY)}) {
            item("preferences") { Panel {
                Entry(Icons.Outlined.History,if(c.pending)"取消授权请求" else "开启常听排行与播放记录"){ if(!c.busy)c.login() }
            } }
        }
        if(c.feedError.isNotBlank() && !c.status.contains("可重试") && c.feedError!=c.status) {
            item { Text(displayLabel(c.feedError),fontSize=12.sp) }
        }
        if (c.loading.isBlank() && c.saved==null && c.lists==null && c.feeds.values.all { it.isEmpty() }) {
            item { Panel {
                Text(displayLabel("本机还没有可显示的曲库快照"),fontWeight=FontWeight.SemiBold)
                Text(displayLabel("未能同步收藏和歌单。已有的 Spotify 收藏不会被删除。"),fontSize=13.sp)
                WaveTextButton({c.reload()}) { Text(word(R.string.s_sync)) }
            } }
        }
        sections.forEach { slot ->
            val block = slot.block
            if(block == Block.SHORTCUTS) {
                items((shortcuts.size+quickCols-1)/quickCols,key={"quick-$it"}){i->
                    Line(Modifier.fillMaxWidth().padding(vertical=2.dp),horizontalArrangement=Arrangement.spacedBy(10.dp)){
                        repeat(quickCols){col->
                            val index=i*quickCols+col
                            if(index>=shortcuts.size)Spacer(Modifier.weight(1f))
                            else{
                                val item=shortcuts[index]
                                QuickTile(item,Modifier.weight(1f)){
                                    if(item==null){c.catalog=false;c.search="";c.searching=true}
                                    else c.playlist(item, item.playlistKey(PlaylistEntry.SHORTCUT))
                                }
                            }
                        }
                    }
                }
            } else {
                val rows=when(block) {
                    Block.LISTS -> rail
                    Block.RECORDS -> faces
                    Block.LIKES -> saved
                    else -> c.feeds[block].orEmpty()
                }
                val switched = block==Block.ARTISTS && c.artistPeriod!=Period.SHORT
                if(rows.isNotEmpty() || switched) {
                    item("title-"+block.name) {
                        Line(Modifier.fillMaxWidth().padding(top=6.dp),verticalAlignment=Alignment.CenterVertically) {
                            Text(displayLabel(block.title),Modifier.weight(1f),fontSize=20.sp,fontWeight=FontWeight.Bold)
                            if(rows.isNotEmpty()) WaveTextButton({
                                when(block) {
                                    Block.LISTS,Block.ALBUMS -> c.library(if(block==Block.LISTS)CollectionTab.LISTS else CollectionTab.ALBUMS)
                                    Block.LIKES -> {c.catalog=false;c.search="";c.searching=true}
                                    Block.HISTORY -> c.pushList(RECENT)
                                    Block.TOP,Block.HALF,Block.YEAR -> c.showSongs(block.title,rows)
                                    else -> browse=block
                                }
                            }) { Text(word(R.string.all_arrow)) }
                        }
                    }
                    if(block==Block.ARTISTS) item("artist-period") { ArtistPeriods(c) }
                    if(rows.isEmpty()) {
                        item("empty-period"){ Text(if(c.feeds.containsKey(block)) displayLabel("这一时段还没有排行")
                            else if(c.feedError.isBlank()) displayLabel("正在读取排行…") else displayLabel("暂时无法读取排行"),fontSize=14.sp) }
                    } else if(block==Block.LIKES || block==Block.HISTORY) {
                        val visible = rows.take(slot.count)
                        itemsIndexed(visible, key = { i, _ -> block.name+"-$i" }) { i, song ->
                            val top = if (i == 0) 21.dp else 0.dp
                            val bottom = if (i == visible.lastIndex) 21.dp else 0.dp
                            Box(Modifier.background(MaterialTheme.colorScheme.onSurface.copy(alpha = .065f),
                                RoundedCornerShape(top, top, bottom, bottom)).padding(start = 8.dp)) {
                                Track(c, song) { c.start(song, rows) }
                            }
                        }
                    } else item("rail-"+block.name) {
                        if(block==Block.ALBUMS)AlbumStrip(c,rows.take(slot.count),"home")
                        else PlaylistRail(rows.take(slot.count),block==Block.ARTISTS,
                            if (block == Block.LISTS) PlaylistEntry.HOME else null){open(block,it,rows)}
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun OrderPicker(c: OrbitController) {
    val current = c.track
    WaveSheet({c.showOrder=false},frost=true) {
        Column(Modifier.padding(horizontal=22.dp).padding(bottom=18.dp)) {
            SectionLabel("播放模式")
            Order.entries.forEach { order ->
                Line(Modifier.fillMaxWidth().waveClick { if(!c.playerBusy)c.chooseOrder(order) }
                    .padding(vertical=15.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(displayLabel(order.label),Modifier.weight(1f))
                    if(current?.mode()==order) Icon(Icons.Outlined.Check,displayLabel("当前模式"),tint=Accent)
                }
            }
            WaveTextButton({c.showOrder=false;c.original(current?.row?.uri)}){Text(word(R.string.s_open))}
            if(c.playerBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if(c.status.isNotBlank())Text(displayLabel(c.status),fontSize=12.sp)
        }
    }
}

@Composable internal fun QueuePane(c: OrbitController, insert: Row? = null, close: () -> Unit) {
    val current = c.track ?: return
    val cursor = c.queue.cursor(current)
    val initial = if (cursor.valid) c.queue.rows else listOf(current.row)
    // The key must travel with the occurrence during drag (even for two identical URIs).
    var entries by remember(initial,current.phone,cursor.index,insert) {
        val list = if (insert == null) initial else initial.playNext(cursor.index,insert)
        mutableStateOf(list.withIndex().toList())
    }
    val rows = remember(entries) { entries.map { it.value } }
    val active = cursor.index.coerceAtLeast(0)
    val dirty=rows!=initial
    val editable = cursor.valid && !current.shuffle && !c.playerBusy
    QueueSheet(close, frost=insert!=null) { dismiss ->
        Line(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            SectionLabel("播放队列 · "+rows.size)
            Spacer(Modifier.weight(1f))
            if(dirty) {
                WaveTextButton({entries=initial.withIndex().toList()},enabled=!c.playerBusy){Text(displayLabel("还原"))}
                WaveTextButton({c.applyQueue(current,rows,done={dismiss(close)})},enabled=editable){Text(word(R.string.s_apply))}
            } else WaveTextButton({dismiss {close();c.showOrder=true}}){ Text(displayLabel(current.mode().label)+"  ›") }
        }
        if(!dirty) WaveTextButton({dismiss {close();c.showConnectQueue()}},enabled=!c.playerBusy){Text(displayLabel("查看 Spotify 实际队列  ›"))}
        val hint = when {
            !cursor.valid -> "此设备的队列由 Spotify 管理"
            current.shuffle -> word(R.string.spotify_shuffle_locked)
            dirty && current.playing -> "应用后从当前进度重新载入，声音可能短暂停顿"
            dirty -> "在夜航继续播放时生效，不修改歌单"
            else -> "长按排序  ·  左滑移除  ·  右滑下一首播放"
        }
        Text(displayLabel(hint), fontSize=12.sp,color=LocalContentColor.current.copy(alpha=.72f),modifier=Modifier.padding(bottom=8.dp))
        if(dirty && c.status.isNotBlank()) Text(displayLabel(c.status),fontSize=12.sp)
        val scroll = rememberQueueScroll(cursor)
        LazyColumn(state = scroll) {
            itemsIndexed(entries, key = { _, entry -> entry.index }) { index, entry ->
                val song = entry.value
                val playing=index==active
                val canEdit=editable && index>active
                val drag = rememberRowDrag(scroll, entry.index)
                Box(Modifier.rowMotion(this, drag)) {
                    QueueSwipe(canEdit, { entries=entries.toMutableList().apply { removeAt(index) } },
                        {entries=entries.moved(index,active+1)}) {
                        Line(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                            .background(if(playing)Accent.copy(alpha=.11f) else Color.Transparent)
                            .padding(horizontal=6.dp,vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                            Line(Modifier.weight(1f).waveClick {
                                if(playing)c.toggle() else if(!c.playerBusy){dismiss {close();c.start(song,rows,index=index)}}
                            },verticalAlignment=Alignment.CenterVertically) {
                                Thumb(song.image,46.dp)
                                CompositionLocalProvider(LocalContentColor provides if(playing)Accent else LocalContentColor.current){
                                    Caption(song,Modifier.weight(1f).padding(horizontal=10.dp))
                                }
                            }
                            if(playing) WaveIconButton({c.toggle()}) {
                                Icon(if(current.playing) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,if(current.playing)displayLabel("暂停") else displayLabel("继续"),tint=Accent)
                            } else if(canEdit) DragGrip(song.title,drag,index,rows.lastIndex,
                                {from,to -> entries=entries.moved(from,to)},first=active+1)
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun QuickTile(row:Row?,modifier:Modifier,savedTitle:String="我的收藏",open:()->Unit){
    GalleryShortcut(row?.title ?: displayLabel(savedTitle), modifier, artwork = { art ->
        if (row == null) Box(art.background(
            Brush.linearGradient(listOf(Color(0xff7463cb), Color(0xffabbcea)))),
            contentAlignment = Alignment.Center) { Icon(WaveIcons.Favorite, null, tint = Color.White) }
        else Box(art.orbitArtwork(row.playlistKey(PlaylistEntry.SHORTCUT))) { Thumb(row.image, 50.dp) }
    }, open = open)
}
