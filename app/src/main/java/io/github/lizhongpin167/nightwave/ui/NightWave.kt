@file:OptIn(androidx.compose.animation.ExperimentalAnimationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)
package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.orbit.OrbitController
import io.github.lizhongpin167.nightwave.orbit.spotifyDockPlaying22
import io.github.lizhongpin167.nightwave.orbit.SpotifyDockSheets22
import io.github.lizhongpin167.nightwave.orbit.QueuePane
import io.github.lizhongpin167.nightwave.orbit.closeDockVisits22
import androidx.core.content.edit
import android.Manifest
import android.os.Build
import io.github.lizhongpin167.nightwave.provider.kugou.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lizhongpin167.nightwave.cloud.cloud
import io.github.lizhongpin167.nightwave.data.*

@Composable internal fun NightWave(model: PlayerModel, qq:Boolean=false, kugou:Boolean=false,
    spotify:OrbitController?=null) {
    val kg = if (kugou) androidx.lifecycle.viewmodel.compose.viewModel<io.github.lizhongpin167.nightwave.provider.kugou.KugouState>() else null
    val kgLogin = if (kugou) androidx.lifecycle.viewmodel.compose.viewModel<io.github.lizhongpin167.nightwave.provider.kugou.KgAccount>() else null
    if (kgLogin != null) DisposableEffect(kgLogin) { onDispose { kgLogin.dismiss() } }
    val qqModel = if (qq) androidx.lifecycle.viewmodel.compose.viewModel<io.github.lizhongpin167.nightwave.provider.qq.QqLibrary>() else null
    val qqActivity = androidx.activity.compose.LocalActivity.current
    if (qqModel != null) DisposableEffect(qqModel) {
        qqModel.enter()
        onDispose { if (qqActivity?.isChangingConfigurations != true) qqModel.cancelCode() }
    }
    val loadedTracks by model.tracks.collectAsStateWithLifecycle()
    val tracks = loadedTracks.orEmpty()
    val sources by model.sources.collectAsStateWithLifecycle()
    val libraryTracks = remember(tracks, sources) {
        val sourceIds = sources.mapTo(mutableSetOf(), Source::id)
        tracks.filter { it.sourceId in sourceIds || (it.cloud && (it.favorite || it.recent>0)) }
    }
    val scopeId by model.libraryScope.collectAsStateWithLifecycle()
    val scoped = remember(libraryTracks,scopeId) { scopedSongs(libraryTracks,scopeId) }
    var showDownloadTasks by rememberSaveable { mutableStateOf(false) }
    var downloadTasksAvailable by remember { mutableStateOf(false) }
    val loadedLists by model.lists.collectAsStateWithLifecycle()
    val lists = loadedLists.orEmpty()
    val scopeLists = remember(lists,scopeId) { if(scopeId.isEmpty()) lists else lists.filter { it.sourceId==scopeId } }
    val downloads by model.downloads.collectAsStateWithLifecycle()
    val appearance by model.appearance.collectAsStateWithLifecycle()
    val libraryPlaying by model.state.collectAsStateWithLifecycle()
    val dockDevice by model.app.playbackHandoff.dockDevice.collectAsStateWithLifecycle()
    val message by model.message.collectAsStateWithLifecycle()
    val confirmation by model.confirmation.collectAsStateWithLifecycle()
    val ftpsConfirmation by model.ftpsConfirmation.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val page = remember(context) { context.getSharedPreferences("last_page", android.content.Context.MODE_PRIVATE) }
    val tabKey=when { kugou -> "kg_tab"; qq -> "qq_tab"; else -> "dock3" }
    val playerKey=when { kugou -> "kg_player"; qq -> "qq_player"; else -> "player" }
    // A library shortcut lands on the new provider's library, not its last open player.
    val intoLibrary = (LocalLibraryNavigation.current?.direction ?: 0) != 0
    var tab by rememberSaveable { mutableIntStateOf(if (intoLibrary) 1 else page.getInt(tabKey, if (kugou) 1 else 0).coerceIn(0, 2)) }
    var expanded by rememberSaveable { mutableStateOf(!intoLibrary && page.getBoolean(playerKey, false)) }
    val hostActivity = androidx.activity.compose.LocalActivity.current
    val pageStates = rememberSaveableStateHolder()
    LaunchedEffect(page) {
        snapshotFlow { tab to expanded }.collect { (destination, player) ->
            page.edit { putInt(tabKey, destination).putBoolean(playerKey, player) }
        }
    }
    var initialKind by rememberSaveable { mutableStateOf<SourceKind?>(null) }
    var sourceDialog by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    fun openSourceForm(source: Source? = null) {
        initialKind = null
        editingId = source?.id
        sourceDialog = true
    }
    var sleep by remember { mutableStateOf(false) }
    var playlistTrack by remember { mutableStateOf<Track?>(null) }
    val snack = remember { SnackbarHostState() }
    val kgPreviews by model.app.kugou.previews.collectAsStateWithLifecycle()
    val previewLabel = word(R.string.kg_playing_preview)
    // Browsing a library never chooses the audio engine. The rail and the phone
    // dock, including their shared-element destination, use the same live port.
    val spotifyState = spotify?.state?.collectAsStateWithLifecycle()?.value
    val orbit = spotify?.takeIf { useSpotifyDock22(dockDevice, spotifyState, libraryPlaying) }
    val port: PlayerPort = orbit ?: model
    val playing = if (orbit != null) spotifyDockPlaying22(orbit, expanded) else libraryPlaying
    if (orbit != null) {
        LaunchedEffect(orbit, expanded) { orbit.expanded = expanded }
        DisposableEffect(orbit) {
            orbit.dockVisible = true
            onDispose {
                orbit.closeDockVisits22()
                orbit.dockVisible = false
                orbit.expanded = false
                orbit.deviceSheet = false
                orbit.showOrder = false
            }
        }
    }
    val current = if (orbit != null) playing.metadata else remember(tracks, playing.id, kgPreviews, previewLabel) {
        if (playing.id.isBlank()) null else tracks.firstOrNull { it.id == playing.id }?.let {
            if (it.id in kgPreviews) it.copy(title = it.title + " · " + previewLabel) else it
        }
    }
    // expanded records intent. Only a resolved player can own Back, gestures or
    // the window. The two remembered provider callbacks below also need live state.
    val showExpanded by rememberUpdatedState(expanded && current != null)
    val focus = rememberPlayerFocus(showExpanded)
    val queueReady by io.github.lizhongpin167.nightwave.playback.PlaybackService.queueReady.collectAsStateWithLifecycle()
    LaunchedEffect(expanded, showExpanded, queueReady, loadedTracks != null, playing.id) {
        if (!showExpanded) {
            // null means restoration is still in flight. A fresh play request may
            // already be visible to MediaController ahead of the service callback.
            if (orbit == null && queueReady == false && model.controller?.currentMediaItem == null) expanded = false
            if (!expanded || (loadedTracks != null && playing.id.isNotEmpty())) focus.close()
        }
    }
    val playKg: io.github.lizhongpin167.nightwave.provider.kugou.KgPlay = { songs, index ->
        if (model.playKugou(songs, index)) expanded = true
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if(allowed) sources.firstOrNull { it.id == "local" }?.let(model::scan)
        else model.message.value = "没有音乐权限，仍可添加 NAS 来源"
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val folderError = word(R.string.library_folder_denied)
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        // Adding a library never expands the separate list of writable lyric folders.
        if (uri == null) return@rememberLauncherForActivityResult
        val readable = persistTreeAccess(write = false) { flags ->
            context.contentResolver.takePersistableUriPermission(uri, flags)
        }
        if (readable) model.action { model.repo.addFolder(uri) }
        else model.message.value = folderError
    }
    fun addLocalFolder() {
        try { folder.launch(null) }
        catch (_: RuntimeException) { model.message.value = folderError }
    }
    fun scanPhone() { permission.launch(if(Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE) }
    val feedback=displayLabel(message)
    LaunchedEffect(message) { if(message.isNotBlank()) { snack.showSnackbar(feedback); model.message.value = "" } }
    var history by rememberSaveable { mutableStateOf<List<Int>>(emptyList()) }
    var fromAlbums by rememberSaveable { mutableStateOf(false) }
    var route by rememberSaveable { mutableStateOf("") }
    var libraryFilter by remember(route) { mutableStateOf<String?>(null) }
    var profile by rememberSaveable { mutableStateOf(false) }
    var nickname by rememberSaveable { mutableStateOf(page.getString("nick","").orEmpty()) }
    var avatar by rememberSaveable { mutableStateOf(page.getString("avatar","").orEmpty()) }
    var greet by rememberSaveable { mutableStateOf(page.getBoolean("greet",false)) }
    var fromSources by rememberSaveable { mutableStateOf(false) }
    fun navigate(to: String) {
        // A deliberate visit outranks an old player request still awaiting its queue.
        if (!showExpanded) expanded = false
        fromSources = route == "管理来源" && to in libraryRoutes
        val mode = when (to) {
            "我的歌单" -> "歌单"
            "我的收藏" -> "收藏"
            "最近播放" -> "最近"
            "歌手","专辑" -> to
            else -> "全部"
        }
        if (to in libraryRoutes || to.startsWith("list:")) {
            page.edit {
                putString("mode",mode.takeUnless { to.startsWith("list:") } ?: "歌单")
                putString("source",if(to=="本机音乐") "local" else if(fromSources) model.libraryScope.value else scopeId)
                putString("search","")
                putString("sort",if(to=="最近添加") to else "标题")
                for (m in listOf("全部","歌单","专辑","歌手","收藏","最近"))
                    for (key in listOf("artist","album","albumOwner","albumSource","playlist"))
                        putString("detail-$m-$key","")
                if(to.startsWith("list:")) putString("detail-歌单-playlist",to.removePrefix("list:"))
            }
        }
        fromAlbums = route=="挖掘专辑" && to.startsWith("discover:")
        route = to
    }
    // Consume once, only after finishing setup. Replays never set this preference.
    LaunchedEffect(page, model) {
        val destination = page.getString("firstStop",null) ?: return@LaunchedEffect
        page.edit { remove("firstStop") }
        when (destination) {
            FirstStop.DEVICE.name -> navigate("本机音乐")
            else -> {
                val kind = FirstStop.entries.find { it.name == destination }?.server
                if (kind != null || destination == FirstStop.SERVER.name) {
                    navigate("管理来源")
                    openSourceForm()
                    initialKind = kind
                }
            }
        }
    }
    val qqSession = qqModel?.screen?.collectAsStateWithLifecycle()?.value
    val gateway = qqSession?.gateway
    val closeFocus by rememberUpdatedState(focus.close)
    val kgOwner = kgLogin?.profile?.id
    var kgSearchParent by rememberSaveable(kgOwner) { mutableStateOf("") }
    val kgTrail = remember(kgOwner) { KgTrail() }
    val explorer = remember(kgOwner, model) {
        kgOwner?.let {
            KgExplorer(model.app.kugou, model) { target, art, origin ->
                val entry = kgTrail.push(target, route, showExpanded, art, origin)
                if (entry != null) {
                    closeFocus()
                    expanded = false
                    navigate(entry.route)
                }
            }
        }
    }
    val qqPages = key(gateway) { rememberSaveableStateHolder() }
    val hub = remember(qqModel, gateway, qqPages) {
        if (qqModel != null && gateway != null) QqHub(qqModel, gateway, qqPages::removeState, visit = { next ->
            closeFocus()
            expanded = false
            navigate(next)
        }, playerOrigin = {
            if (showExpanded) QqPlayerOrigin(route, fromSources, fromAlbums) else null
        }) else null
    }
    val likedId = qqSession?.shelf?.lists?.firstOrNull { it.dirId == 201 }?.id
    LaunchedEffect(hub, likedId) {
        if (hub != null && likedId == null) hub.likedArtwork = ""
    }
    val openedArt = qqSession?.takeIf { it.gateway === gateway && it.opened?.dirId == 201 && it.opened?.id == likedId }
        ?.songs?.firstOrNull()?.takeIf { it.sourceId == gateway?.owner }?.cover
    LaunchedEffect(hub, openedArt) {
        if (hub != null && !openedArt.isNullOrBlank()) hub.likedArtwork = openedArt
    }
    // Saved numeric routes are useful only while their account's in-memory trail exists.
    LaunchedEffect(hub, route) {
        if (route.startsWith("qq:") && hub?.here(route) == null) route = ""
    }
    LaunchedEffect(route, kgLogin?.profile?.id) {
        if (route.startsWith(KG_DETAIL) && kgTrail.current?.route != route ||
            route.startsWith("kg:list:") && route != kgLogin?.visit?.route ||
            route.startsWith("kg:") && route != "kg:catalog" && kgLogin?.profile == null) route = ""
    }
    fun openTab(destination: Int) {
        if (!showExpanded) expanded = false
        if (destination != tab) {
            kgLogin?.dismiss()
            kgLogin?.closeTracks()
        }
        if (tab != destination && qqSession?.step == io.github.lizhongpin167.nightwave.provider.qq.QqStep.PHONE)
            qqModel?.cancelCode()
        hub?.clear()
        kgTrail.clear()
        explorer?.back()
        fromSources=false
        fromAlbums=false
        route = ""
        if (tab == destination) return
        history = history.filter { it != destination } + tab
        tab = destination
    }
    val mainPager = rememberNavigationPager(tab, ROOT_TAB_COUNT, appearance.motion, ::openTab)
    val homeHeader = rememberHomeHeader()
    fun artistTravel(from: String, to: String): Boolean =
        hub?.playlistArtist(from, to) == true ||
            kgArtistTravel(kgTrail.here(from), to) || kgArtistTravel(kgTrail.here(to), from)
    fun coveredRoute(from: String, to: String): Boolean =
        from.startsWith("list:") || to.startsWith("list:") ||
            kgLogin?.visit?.covers(from, to) == true || hub?.playlistCover(from, to) == true
    fun focusedArtwork(key: String): String? {
        kgLogin?.visit?.takeIf { it.route == key }?.let { return it.key }
        val place = hub?.here(key) ?: return null
        return place.list?.let { qqPlaylistKey(place.fromPage, it.id.value) } ?: place.albumTravelKey
    }
    fun searchRoute(key: String): Boolean = key == "搜索" || key == "kg:search" ||
        hub?.here(key)?.let { it.kind == null && it.list == null && it.section == null } == true

    val renderedRoute = route
    val renderedTab = tab
    val qqRoute = renderedRoute.startsWith("qq:") && hub != null
    val kgPlace = kgTrail.here(renderedRoute)
    val playerOrigin = hub?.here(renderedRoute)?.playerOrigin ?:
        kgPlace?.takeIf { it.fromPlayer }?.let { QqPlayerOrigin(it.parent, false, false) }
    val returnToPlayer = playerOrigin != null && !showExpanded && current != null
    val parentRoute = when {
        renderedRoute in managementPages -> managementParent(renderedRoute)
        qqRoute -> hub?.parent().orEmpty()
        kgPlace != null -> kgPlace.parent
        renderedRoute == "kg:search" -> kgSearchParent
        renderedRoute == kgLogin?.visit?.route -> kgLogin?.visit?.parent.orEmpty()
        fromSources -> "管理来源"
        fromAlbums && renderedRoute.startsWith("discover:") -> "挖掘专辑"
        else -> ""
    }
    fun goUp() {
        if (showExpanded || tab != renderedTab || route != renderedRoute) return
        val parent = if (qqRoute) hub?.pop(renderedRoute).orEmpty() else parentRoute
        if (qqRoute && parent == renderedRoute) return
        if (kgPlace != null) kgTrail.pop(renderedRoute)
        // The player's background may be a settings subpage outside the QQ stack.
        route = playerOrigin?.route ?: parent
        fromSources = playerOrigin?.fromSources ?: false
        fromAlbums = playerOrigin?.fromAlbums ?: false
        expanded = returnToPlayer
    }

    val art = current?.cover.orEmpty()
    NightWaveTheme(appearance, art) { coverAccent, prepared, libraryBlur ->
        val miuix = LocalMiuix.current
        val predictive = LocalPredictiveBack.current
        val depth = LocalSheetFrost.current
        val sheetBack = LocalSheetBackAmount.current
        val libraryScheme = MaterialTheme.colorScheme
        val sourceLayer = rememberSourceLayer(sourceDialog)
        val previousTab = history.lastOrNull() ?: 0
        val fromTab = tab
        val tabBack = remember(fromTab, previousTab, predictive, showExpanded, route) { Animatable(0f) }
        NightBackHandler(!showExpanded && route.isEmpty() && previousTab != tab,
            { fraction, sign -> tabBack.snapTo(fraction * sign) },
            { tabBack.animateTo(0f, spring(stiffness = 480f)) },
            { tabBack.animateTo(kotlin.math.sign(tabBack.value), tween(155)) }) {
            if (tab != fromTab || (history.lastOrNull() ?: 0) != previousTab || showExpanded || route.isNotEmpty())
                return@NightBackHandler
            if (tabBack.value != 0f) mainPager.requestScrollToPage(previousTab)
            expanded = false
            tab = previousTab
            history = history.dropLast(1)
        }
        CompositionLocalProvider(LocalQqHub provides hub, LocalKgExplorer provides explorer) {
            if (explorer != null && kgOwner != null)
                KgArtistPicker(explorer, model.app.kugou, kgOwner)
        hub?.Dialogs(model)
        AlternateDialog(model)
        Box(Modifier.fillMaxSize().then(sourceLayer.backdrop())
            .then(if(sourceLayer.present) Modifier.clearAndSetSemantics {} else Modifier)) {
            PlayerStage(current?.cover,showExpanded,appearance,playing.playing,!focus.active && orbit?.deviceSheet != true,{expanded=false},prepared,
                expand = if (current != null) ({ expanded = true }) else null,
                backToPlayer = if (returnToPlayer) ::goUp else null){showPlayer,links->
            if(showPlayer && current != null) {
                focus.Display(showExpanded, current, playing, appearance, port) {
                    pageStates.SaveableStateProvider(if (orbit == null) "expanded-player" else "expanded-spotify") {
                        ExpandedPlayer(current, playing, appearance, port, coverAccent, links,
                            active = showExpanded && !focus.active, onFocus = focus.open,
                            queue = when {
                                orbit == null -> { close -> PlayQueue(model, playing, close) }
                                playing.queueOwner == QueueOwner.NIGHTWAVE -> { close -> QueuePane(orbit, close = close) }
                                else -> null
                            }) { expanded = false }
                    }
                }
            } else if (!showPlayer) LibrarySurface(art, appearance, libraryBlur) {
                // Keep the outgoing detail under the rising player until it covers the
                // browser. Don't flash the underlying tab during a committed back.
                var lastVisible by remember { mutableStateOf(renderedRoute) }
                if (!showExpanded) SideEffect { lastVisible = renderedRoute }
                val browserRoute = if (showExpanded) lastVisible else renderedRoute
                val collection = hub?.here(browserRoute)?.takeIf { it.list != null }
                val kgVisit = kgLogin?.visit?.takeIf { it.route == browserRoute }
                val localFilter = remember(browserRoute, tab) {
                    if (!qq && !kugou && (browserRoute in libraryRoutes ||
                            browserRoute.startsWith("list:"))) PlaylistFilter() else null
                }
                val activeLocal = localFilter?.takeIf { it.attached }
                val filter = collection?.filter ?: kgVisit?.filter ?: activeLocal
                val filtering = filter?.expanded == true
                androidx.activity.compose.BackHandler(!showExpanded && filtering) { filter?.close() }
                val canReturn = !showExpanded && !returnToPlayer && !filtering
                val playlistImage = rememberPlaylistImage(kgVisit?.cover ?: if (collection?.list?.dirId == 201) hub?.likedArtwork.orEmpty() else collection?.list?.realCover.orEmpty())
                if (hub != null || kugou) PlaylistAtmosphere(collection, playlistImage,
                    kgVisit?.compact)
                WaveFrame(current, playing, port, appearance, links,
                    tab, tab + (previousTab - tab) * kotlin.math.abs(tabBack.value), ::openTab, { expanded = true }) { dock ->
                val overlayDock = LocalActiveRail.current == Rail.Bottom && !miuix && appearance.liquidNavigation &&
                    Build.VERSION.SDK_INT >= 31 && androidx.compose.ui.platform.LocalView.current.isHardwareAccelerated
                val masks = if (overlayDock) remember { DockMasks() } else null
                val routeClock = rememberPageClock(browserRoute, parentRoute, canReturn, ::goUp,
                    LocalNightMotion.current.decorative, ::coveredRoute, ::artistTravel, ::searchRoute)
                    .withScaffoldArtwork(::focusedArtwork, ::coveredRoute)
                val flight = routeClock.trip
                Scaffold(modifier=(if(depth.intValue>0 && Build.VERSION.SDK_INT>=31) Modifier.graphicsLayer {
                    val amount = if (depth.intValue > 1) 1f else 1f - (sheetBack?.floatValue ?: 0f)
                    val px = 12.dp.toPx() * amount.coerceIn(0f, 1f)
                    renderEffect = if (px < .5f) null else androidx.compose.ui.graphics.BlurEffect(
                        px, px, androidx.compose.ui.graphics.TileMode.Clamp)
                } else Modifier).then(flight?.scaffoldOverlay ?: Modifier),containerColor=Color.Transparent,
                snackbarHost={ SnackbarHost(snack) },
                bottomBar={ CompositionLocalProvider(LocalDockMasks provides masks) { dock() } }, topBar={
                    val headerMotion = LocalNightMotion.current
                    val heading = routeClock.pages
                    val swipe by routeClock.direction
                    val pageMs = headerMotion.duration(if (routeClock.searching) NightMotion.PEER else NightMotion.PAGE)
                    heading.AnimatedContent(modifier = Modifier.fillMaxWidth().statusBarsPadding().then(links.header),
                        transitionSpec = {
                            if (swipe != 0f) return@AnimatedContent predictivePagePop(swipe, pageMs).using(
                                SizeTransform(clip = false) { _, _ -> tween(pageMs, easing = LinearEasing) })
                            val pop = targetState.isEmpty() || routeClock.returning
                            val resize = SizeTransform(clip = false) { _, _ -> tween(pageMs, easing = LinearEasing) }
                            if (headerMotion.light) return@AnimatedContent pageFade(pop, pageMs).using(resize)
                            if (routeClock.searching) return@AnimatedContent searchPageTransition(pop, pageMs).using(resize)
                            // A translating row would drag the takeoff point of the compact cover.
                            // Keep both rows anchored and let the shared clock move the image.
                            if (flight != null) {
                                val ms = headerMotion.duration(NightMotion.ART)
                                val fade = ms * 3 / 5
                                return@AnimatedContent (fadeIn(tween(fade, ms - fade, easing = LinearEasing)) togetherWith
                                    fadeOut(tween(fade, easing = LinearEasing))).using(
                                    SizeTransform(clip = false) { _, _ ->
                                        tween(ms, easing = Easing { playlistCoverProgress(it, routeClock.returning) })
                                    })
                            }
                            val sign = if (pop) -1 else 1
                            val slide = tween<androidx.compose.ui.unit.IntOffset>(pageMs, easing = LinearEasing)
                            val fade = pageMs * 3 / 4
                            val enter = fadeIn(tween(fade, pageMs - fade, easing = LinearEasing)) +
                                slideInHorizontally(slide) { sign * it / 8 }
                            val exit = fadeOut(tween(fade, easing = LinearEasing)) +
                                slideOutHorizontally(slide) { -sign * it / 8 }
                            (enter togetherWith exit).using(resize)
                        }) { route ->
                    val headingArt = headingArtwork(routeClock, route)
                    val headingPlace = hub?.here(route)?.takeIf { it.list != null }
                    val rootHome = tab == 0 && route.isEmpty()
                    val headerSlide = if (swipe != 0f) {
                        val hidden = transition.animateFloat({ tween(pageMs, easing = LinearEasing) }, label = "heading back") {
                            if (it == EnterExitState.Visible) 0f else 1f
                        }
                        Modifier.predictivePageDepth(route == heading.targetState, swipe) { hidden.value }.pageInput(false)
                    } else Modifier.pageInput(route == browserRoute && flight == null && !routeClock.searching)
                    Row(Modifier.fillMaxWidth().then(headerSlide).padding(horizontal = 16.dp)
                        .then(if (rootHome) homeHeader.inset else Modifier.padding(vertical = 10.dp)),
                        verticalAlignment=Alignment.CenterVertically) {
                        val title = when {
                            route.startsWith(KG_DETAIL) -> kgTrail.here(route)?.target?.heading().orEmpty()
                            route == "kg:search" -> word(R.string.search)
                            kugou && route.startsWith("kg:") -> kgTitle(route, kgLogin?.visit)
                            route.startsWith("qq:") -> hub?.here(route)?.label() ?: word(R.string.qq_title)
                            route.startsWith("discover:") -> displayLabel("挖掘专辑")
                            route in libraryRoutes || route.startsWith("list:") ->
                                displayLabel(libraryHeading(route, libraryFilter))
                            route.isNotEmpty() -> displayLabel(route)
                            tab==1 -> displayLabel("音乐库")
                            tab==2 -> displayLabel("管理")
                            greet -> welcomeTitle(if (qq || kugou) "" else nickname)
                            else -> homePrompt()
                        }
                        val backAction: () -> Unit = {
                            if (filtering) filter?.close()
                            else (hostActivity as? androidx.activity.ComponentActivity)?.onBackPressedDispatcher?.onBackPressed()
                                ?: goUp()
                        }
                        val qqShelf = qqSession?.takeIf {
                            it.step == io.github.lizhongpin167.nightwave.provider.qq.QqStep.LIBRARY
                        }?.shelf
                        val kgAccount = kgLogin?.profile
                        when {
                            rootHome && kgAccount != null ->
                                io.github.lizhongpin167.nightwave.provider.kugou.KgHeading(
                                    requireNotNull(kgLogin), greet, Modifier.weight(1f).then(homeHeader.identity))
                            rootHome && qqShelf != null && gateway != null ->
                                HomeIdentity(qqShelf.name, qqShelf.avatar, greet, Modifier.weight(1f).then(homeHeader.identity), gateway.owner)
                            rootHome && !qq && !kugou && (nickname.isNotBlank() || avatar.isNotBlank()) ->
                                HomeIdentity(nickname, avatar, greet, Modifier.weight(1f).then(homeHeader.identity), "local")
                            rootHome -> WavePageTitle(title, false, Modifier.weight(1f).padding(start = 6.dp)
                                .heightIn(min = 48.dp).then(homeHeader.identity))
                            else -> BrowserHeading(title, route.isNotEmpty(), leading = {
                                CompositionLocalProvider(LocalTabArtwork provides headingArt, LocalPlaylistImage provides playlistImage) {
                                    PlaylistTitleArt(headingPlace)
                                    KgTitleArt(kgLogin?.visit?.takeIf { it.route == route })
                                }
                            }, back = backAction)
                        }
                        // Keep each header's own icon through a back preview, not the target page's filter.
                        PlaylistFilterButton(headingPlace?.filter ?: kgLogin?.visit?.takeIf { it.route == route }?.filter
                            ?: activeLocal?.takeIf { route == browserRoute }, hint = R.string.qq_filter)
                        if (kugou && tab != 2 && (route.isEmpty() || route == "kg:catalog") && kgAccount != null) {
                            WaveIconButton({ kgSearchParent = route; navigate("kg:search") }) {
                                Icon(Icons.Default.Search, word(R.string.kg_search))
                            }
                        }
                        if (route=="下载管理" && downloadTasksAvailable) {
                            WaveIconButton({showDownloadTasks=true}) { Icon(Icons.Default.Download,displayLabel("下载任务")) }
                        }
                        if (hub != null && tab != 2 && (route.isEmpty() || hub.here(route)?.section != null)) {
                            WaveIconButton(hub::search) { Icon(Icons.Default.Search, word(R.string.q4_search)) }
                        }
                        if((route=="" && !qq && !kugou) || route=="管理来源") {
                            val add = tab==2 || route=="管理来源"
                            val headerTouch = LocalTouch.current
                            val circle = androidx.compose.foundation.shape.CircleShape
                            Box(Modifier.size(48.dp).surfacePull(circle).clip(circle).actionGlass()
                                .background(if (miuix) Color.Transparent else libraryScheme.onBackground.copy(alpha=.10f))
                                .clickable(interactionSource=null, indication=if (miuix) LocalIndication.current else null,
                                    role=androidx.compose.ui.semantics.Role.Button) {
                                    headerTouch.play()
                                    if(add) openSourceForm() else navigate("搜索")
                                }, contentAlignment = Alignment.Center) {
                                Icon(if(add) Icons.Default.Add else Icons.Default.Search,if(add) displayLabel("添加音乐来源") else displayLabel("搜索"))
                            }
                        } else if(route=="本机音乐") WaveIconButton({scanPhone()}) { Icon(Icons.Default.Refresh,displayLabel("扫描本机")) }
                    }
                    }
                                     }) { padding ->
                val direction = LocalLayoutDirection.current
                Box(Modifier.fillMaxSize().frostBehindDock(masks, appearance.navigationBlur)) {
                    // Solid docks (including pre-31 fallback) reserve their height once.
                    val dockHeight = padding.calculateBottomPadding()
                    CompositionLocalProvider(LocalPlaylistImage provides playlistImage,
                        LocalSearchHostActive provides !showExpanded,
                        LocalDockMasks provides masks, LocalLibraryBottomPadding provides (if (overlayDock) dockHeight else 0.dp)) {
                    val returning = tabBack.value != 0f && tab == mainPager.currentPage
                    RootTabPager(state = mainPager, selected = tab, previous = previousTab.takeIf { returning },
                        userScrollEnabled = !returning && route.isEmpty() && mainPager.settledPage != 0,
                        modifier = Modifier.fillMaxSize().padding(
                        start = padding.calculateStartPadding(direction), top = padding.calculateTopPadding(),
                        end = padding.calculateEndPadding(direction),
                        bottom = if (overlayDock) 0.dp else dockHeight
                    ).clip(RoundedCornerShape(0.dp))) { selectedTab ->
                        val parent = selectedTab == previousTab
                        val rtl = if (direction == androidx.compose.ui.unit.LayoutDirection.Rtl) -1 else 1
                        val sign = kotlin.math.sign(tabBack.value)
                        val previewPage = if (!returning) Modifier else Modifier.zIndex(if (parent) 0f else 1f).graphicsLayer {
                            alpha = if (parent || selectedTab == tab) 1f else 0f
                            val shift = tabBack.value - if (parent) sign else 0f
                            translationX = size.width * ((tab - selectedTab) * rtl + shift)
                        }.predictivePageDepth(parent, sign) {
                            val p = kotlin.math.abs(tabBack.value)
                            if (parent) 1f - p else p
                        }
                        Box(Modifier.fillMaxSize().then(previewPage)) {
                        pageStates.SaveableStateProvider(selectedTab) {
                            val activeTab = selectedTab==tab
                            val rootScroll = if (selectedTab == 0) homeHeader.list else androidx.compose.foundation.lazy.rememberLazyListState()
                            // Keep nested horizontal shelves (not just the outer column) at the tapped card.
                            val homeState = rememberSaveableStateHolder()
                            ArtworkPage(if(activeTab) browserRoute else "", parentRoute, activeTab && canReturn,
                                ::goUp, anchored = { from, to ->
                                from.startsWith("discover:") || to.startsWith("discover:")
                            }, playlistCover = ::coveredRoute, artistLift = ::artistTravel,
                                clock = if (activeTab) routeClock else null) { screen ->
                            CompositionLocalProvider(LocalSearchHostActive provides
                                (LocalSearchHostActive.current && activeTab && screen == browserRoute && !returning)) {
                            Box(if (selectedTab == 0 && screen.isEmpty()) homeHeader.content else Modifier) {
                            when {
                                screen.startsWith(KG_DETAIL) -> {
                                    val detail = kgTrail.here(screen)
                                    if (detail != null && explorer != null && kgOwner != null)
                                        KgEntityPage(detail, explorer, kgOwner, activeTab && screen == route && !showExpanded, playKg)
                                }
                                screen == "kg:search" && kgOwner != null -> {
                                    homeState.SaveableStateProvider("kg-search:" + kgOwner) {
                                        KgSearchPage(kgOwner, activeTab && route == screen && !showExpanded, playKg)
                                    }
                                }
                                kg != null && screen == "kg:catalog" && selectedTab in 0..1 ->
                                    io.github.lizhongpin167.nightwave.provider.kugou.KugouBrowse(
                                        kg, activeTab && route == screen && !showExpanded, kgLogin?.profile?.id, playKg)
                                kgLogin != null && (screen.isEmpty() || screen.startsWith("kg:")) ->
                                    homeState.SaveableStateProvider(screen.ifEmpty { "kgroot" }) {
                                    io.github.lizhongpin167.nightwave.provider.kugou.KugouLibrary(
                                        kgLogin, selectedTab, activeTab && route == screen && !showExpanded, rootScroll, greet,
                                        {greet=it;page.edit { putBoolean("greet",it) }}, ::navigate,
                                        {sleep=true}, {openTab(1)}, playKg, screen)
                                    }
                                qqModel != null && (screen.isEmpty() || screen.startsWith("qq:")) ->
                                    qqPages.SaveableStateProvider(screen.ifEmpty { "root-$selectedTab" }) {
                                        val origin = remember(hub, screen) { hub?.here(screen)?.fromPage.orEmpty() }
                                        CompositionLocalProvider(LocalCardPage provides screen, LocalCardParent provides origin) {
                                            QqPage(qqModel, selectedTab, screen, rootScroll, model, ::navigate,
                                                greet,{greet=it;page.edit { putBoolean("greet",it) }},{sleep=true},
                                                activeTab && screen == route && !showExpanded)
                                        }
                                    }
                                screen.isEmpty() -> homeState.SaveableStateProvider("home") {
                                    VoyageRoot(rootScroll,selectedTab,scoped,tracks,sources,scopeLists,model,
                                        nickname,avatar,greet,{profile=true},{greet=it;page.edit { putBoolean("greet",it) }},
                                        ::navigate,{playlistTrack=it},{sleep=true})
                                }
                                screen in libraryRoutes || screen.startsWith("list:") -> if (loadedTracks != null && loadedLists != null)
                                    LibraryPager(libraryTracks,sources + libraryTracks.filter { it.cloud }.distinctBy { it.sourceId }.map { Source(it.sourceId,it.metadataKey,"PLUGIN") },lists,model,page,!showExpanded && mainPager.settledPage == selectedTab && screen==route,appearance.motion,{playlistTrack=it},{scanPhone()},::addLocalFolder,
                                        screen.takeIf { it.startsWith("list:") }?.removePrefix("list:"), ::goUp,
                                        toolbarFilter = localFilter?.takeIf { screen == browserRoute && selectedTab == tab }) { libraryFilter = it }
                                screen=="下载管理" -> DownloadsPage(downloads, tracks, model,
                                    showDownloadTasks, { showDownloadTasks = false }, { downloadTasksAvailable = it },
                                    { if (Build.VERSION.SDK_INT >= 33) notifications.launch(Manifest.permission.POST_NOTIFICATIONS) })
                                screen=="管理来源" -> SourcesPage(sources,libraryTracks,model,::openSourceForm,::addLocalFolder,::scanPhone,::navigate)
                                screen=="下载目录" -> MusicDirectory(model)
                                screen=="文件夹" || screen=="风格" -> GroupBrowser(activeTab && !showExpanded && screen==route,screen,scoped,model,{playlistTrack=it})
                                screen==ABOUT_TITLE -> AboutWave()
                                screen in managementPages -> homeState.SaveableStateProvider(screen) {
                                    ManagementPage(screen, appearance, ::navigate, ::goUp) { value ->
                                        model.action { model.app.preferences.saveEffects(appearance, value) }
                                    }
                                }
                                screen=="挖掘专辑" || screen.startsWith("discover:") -> AlbumBrowser(screen,scoped,model,::navigate,{playlistTrack=it})
                                else -> SettingsPage(appearance,model,screen,coverAccent)
                            }
                            }
                            }
                            }
                        }
                    }
                    }
                }
                }
                }
            }
            }
            }
            if(showExpanded) Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding()) { SnackbarHost(snack) }
        }
        }
        if (orbit != null) SpotifyDockSheets22(orbit)
        if(profile) ProfileEditor(nickname,avatar,{profile=false}) { name, image ->
            nickname=name;avatar=image
            page.edit { putString("nick",name).putString("avatar",image) }
            profile=false
        }
        DownloadPermission(model)
        sourceLayer.Display {
            val editingSource = sources.firstOrNull { it.id == editingId }
            val id = editingId
            if (id == null || editingSource != null) {
                SourceForm(model, editingSource, initialKind) { sourceDialog = false }
            } else {
                // A restored id can precede Room's first emission or refer to a removed source.
                sourceLayer.HandleBack { sourceDialog = false }
                LaunchedEffect(id) {
                    if (model.repo.dao.source(id) == null && editingId == id) sourceDialog = false
                }
            }
        }
        if (sleep) SleepTimerDialog(onSelect = { minutes -> model.sleep(minutes); sleep = false }, close = { sleep = false })
        playlistTrack?.let { track -> VoyageDialog(onDismissRequest={playlistTrack=null},title={Text(word(R.string.add_to_playlist))},text={Column(Modifier.verticalScroll(rememberScrollState())) {
            val choices=lists.filter { it.sourceId==track.sourceId && !it.syncedList }
            if(choices.isEmpty()) Text(word(R.string.start_playlist))
            choices.forEach { list -> WaveTextButton(onClick={model.action { model.repo.playlistTrack(list,track,true) };playlistTrack=null}) { Text(list.name) } }
        }},confirmButton={WaveTextButton(onClick={playlistTrack=null}){Text(word(R.string.back))}}) }
        ftpsConfirmation?.let { (source, certificate) ->
            VoyageDialog(onDismissRequest = { model.ftpsConfirmation.value = null },
                title = { Text(if (certificate.changed) displayLabel("FTPS 证书已变化") else displayLabel("信任 FTPS 证书？")) },
                text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${source.name} · ${certificate.address}")
                    Text(word(R.string.check_ftps))
                    Text(certificate.fingerprint, fontSize = 12.sp)
                } },
                confirmButton = { WaveTextButton(onClick = { model.confirmFtps(source, certificate) }) {
                    Text(word(R.string.trust))
                } },
                dismissButton = { WaveTextButton(onClick = { model.ftpsConfirmation.value = null }) { Text(word(R.string.cancel)) } })
        }
        confirmation?.let { (source,fingerprint) -> VoyageDialog(onDismissRequest={model.confirmation.value=null},title={Text(if(source.hostKey.isBlank()) displayLabel("确认 SFTP 主机") else displayLabel("SFTP 主机指纹已改变"))},
            text={Text(language().res.getString(R.string.confirm_fingerprint, fingerprint))},
            confirmButton={WaveTextButton(onClick={model.confirmHost(source,fingerprint)}){Text(word(R.string.confirm_connect))}},
            dismissButton={WaveTextButton(onClick={model.confirmation.value=null}){Text(word(R.string.cancel))}}) }
    }
}

@Composable
internal fun AnimatedContentScope.headingArtwork(clock: PageClock<String>, route: String): TabArtPage? {
    val trip = clock.trip ?: return null
    val outgoing = route == clock.pages.currentState
    if (!outgoing && route != clock.pages.targetState) return null
    // Keep the outgoing cover recorded past the shorter header fade.
    val duration = LocalNightMotion.current.duration(NightMotion.ART)
    val hidden = transition.animateFloat({ tween(duration, easing = LinearEasing) }, label = "title cover") {
        if (it == EnterExitState.Visible) 0f else 1f
    }
    return remember(trip, outgoing, hidden) { TabArtPage(trip, outgoing, hidden, heading = true) }
}

@Composable
private fun SleepTimerDialog(onSelect: (Int) -> Unit, close: () -> Unit) {
    VoyageDialog(onDismissRequest = close, title = { Text(word(R.string.sleep_timer)) }, text = {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scale = androidx.compose.ui.platform.LocalDensity.current.fontScale
            val columns = if (maxWidth >= 256.dp * scale.coerceAtLeast(1f)) 2 else 1
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(word(R.string.fade_sleep), Modifier.padding(bottom = 4.dp),
                    style = MaterialTheme.typography.bodyMedium, color = LocalContentColor.current.copy(alpha = .8f))
                for (options in listOf(0, 15, 30, 45, 60, 90).chunked(columns)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (minutes in options) {
                            WaveTextButton(onClick = { onSelect(minutes) }, modifier = Modifier.weight(1f)) {
                                Text(if (minutes == 0) displayLabel("关闭定时") else displayLabel("$minutes 分钟"))
                            }
                        }
                    }
                }
            }
        }
    }, confirmButton = { WaveTextButton(close) { Text(word(R.string.back)) } })
}

// Both engines use the same cover painter, shared bounds, gesture and motion clock.
@Composable internal fun PlayerStage(cover:String?,showExpanded:Boolean,appearance:Appearance,
                                    playing:Boolean,active:Boolean,close:()->Unit,
                                    prepared: State<android.graphics.Bitmap?>, expand: (() -> Unit)? = null,
                                    backToPlayer: (() -> Unit)? = null,
                                    content:@Composable AnimatedContentScope.(Boolean,PlayerLinks)->Unit){
    // AnimatedContent disposes the outgoing browser. Keep only its saveable UI state,
    // outside both branches, so returning restores nested pagers and list offsets.
    val browse = rememberSaveableStateHolder()
    val flow = LocalFlowGlass.current
    // A tap, system back and either direction of vertical drag share one transition.
    val pose = remember { SeekableTransitionState(showExpanded) }
    val timing = LocalNightMotion.current
    val duration = timing.duration(appearance.playerTransitionMs)
    // At a player-owned detail, predictive back previews the actual player.
    // backTransition invokes the pop callback only on commit, never on cancel.
    val player = backTransition(showExpanded, backToPlayer != null, active, backToPlayer ?: close,
        tween(duration, easing = NightMotion.Player),
        state = pose, remainder = { remainingPlayerTravel(it, duration) })
    val gate = remember { PlayerPullGate() }
    val pull = playerHeaderPull(pose, showExpanded, active, duration, gate,
        if (showExpanded) close else expand)
    val tilt = rememberCoverTilt(appearance.motion)
    val art = rememberPlayerArt(cover)
    // A new cover must not change the identity of the transition or the source screen.
    // All children consume the same fraction, including an interrupted drag.
    val fade = tween<Float>(duration, easing = LinearEasing)
    val motionProgress = player.animateFloat({ fade }, label="player progress") { if (it) 1f else 0f }
    // A direct pull can be the first transition of this player. After seek settles,
    // the destination owns the frame, even as the old animation resets its fraction.
    val progress = remember(player, motionProgress) {
        derivedStateOf {
            if (player.currentState == player.targetState) {
                if (player.currentState) 1f else 0f
            } else motionProgress.value.coerceIn(0f, 1f)
        }
    }
    val window = if (timing.decorative) remember(progress) { TideWindow(progress) } else null
    // One seekable clock: gesture reversal unwinds every stage without pending delays.
    val navigation = if (!timing.decorative) Modifier else Modifier.graphicsLayer {
        val leaving = motionBand(progress.value, .08f, .52f)
        translationY = 10.dp.toPx() * leaving
        alpha = 1f - leaving
    }
    val flight = if (timing.decorative && appearance.motion) remember(progress, appearance.playerPopIn) {
        PlayerTransportMotion(progress, appearance.playerPopIn)
    } else null
    val travelling by remember(progress) { derivedStateOf { progress.value > 0f && progress.value < 1f } }
    val transport = if (travelling) Modifier.clearAndSetSemantics {} else Modifier
    val labels = if (timing.decorative) remember(progress) { PlayerLabelMotion(progress) } else null
    val path = if (timing.decorative && !appearance.hideArt && !cover.isNullOrBlank())
        remember(progress) { PlayerCoverMotion(progress) } else null
    Box(Modifier.fillMaxSize().onSizeChanged { gate.viewport = it }.then(path?.host ?: Modifier),
        contentAlignment = androidx.compose.ui.AbsoluteAlignment.TopLeft) {
        player.AnimatedContent(modifier=Modifier.fillMaxSize(),transitionSpec={
            if (appearance.motion) {
                // Don't leave a second visibility animation in charge of the window
                // after a drag. The moving mask and the controls use the same clock.
                val enter = if (targetState && window == null) fadeIn(fade) else EnterTransition.None
                // The outgoing mini bar must be disposed when its own fade ends;
                // waiting for every child transition can leave two shared titles alive.
                // Keep the live browser underneath the full-screen player crossfade.
                // The reverse path uncovers the live browser instead of an empty background.
                val exit = fadeOut(fade, targetAlpha = if (targetState && window != null) .9f else 0f)
                ContentTransform(enter, exit, targetContentZIndex = if (targetState) 1f else -1f,
                    sizeTransform = null)
            } else EnterTransition.None togetherWith ExitTransition.None
        }) { showPlayer ->
            val visibility = this
            val coverLink = path?.run { Modifier.anchor(showPlayer) } ?: Modifier
            val links = PlayerLinks(art, coverLink, transport, labels, showPlayer,
                cover, window?.anchor ?: Modifier, player.currentState != player.targetState,
                navigation, tilt, flight, if (showPlayer == showExpanded) pull else Modifier,
                if (showPlayer) window?.playerHeader ?: Modifier else window?.browserHeader ?: Modifier)
            if (showPlayer) {
                // Fade the entire canvas. Cropping either backdrop to the moving bar
                // leaves a hard horizontal edge on phones and a vertical one on rails.
                Box(Modifier.fillMaxSize().then(if (window == null) Modifier else Modifier
                    .graphicsLayer { alpha = if (player.currentState) 1f else progress.value })
                    .background(MaterialTheme.colorScheme.background)) {
                    val plate = if (flow && appearance.liquidNavigation && timing.decorative && appearance.artOpacity > 0f)
                        remember(appearance.artOpacity, appearance.brightness) {
                            PlayerLensPlane(appearance.artOpacity * (.48f + .52f * appearance.brightness))
                        } else null
                    CompositionLocalProvider(LocalPlayerLens provides plate) {
                        if (flow) FlowBackground(cover.orEmpty(),appearance.blur,appearance.brightness,
                            Modifier.matchParentSize().then(plate?.locate ?: Modifier).graphicsLayer {
                                alpha = appearance.artOpacity * if (timing.decorative)
                                    motionBand(progress.value, .38f, .93f) else 1f
                            },
                            appearance.motion && playing,prepared=prepared)
                        Box(Modifier.matchParentSize().then(window?.mask ?: Modifier)) {
                            CompositionLocalProvider(LocalPlayerPullGate provides gate) { content(visibility,true,links) }
                        }
                    }
                }
            } else browse.SaveableStateProvider("browser") {
                CompositionLocalProvider(LocalPlayerPullGate provides gate) { content(visibility,false,links) }
            }
        }
        path?.Overlay(art, labels)
        labels?.Overlay(path)
        flight?.Overlay(labels, path)
        // The animated mask clips pixels, not hit testing. Intercept new downs above the
        // outgoing screen, leaving the ongoing drag and system back untouched.
        if (travelling || player.currentState != player.targetState || player.currentState != showExpanded)
            Box(Modifier.matchParentSize().pageInput(false))
    }
}
