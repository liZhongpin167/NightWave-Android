package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.provider.SourceNote
import io.github.lizhongpin167.nightwave.provider.qq.*

@Composable internal fun QqPage(vm: QqLibrary, tab: Int, route: String, root: LazyListState,
    player: PlayerModel, open: (String) -> Unit, greet: Boolean, welcome: (Boolean) -> Unit, sleep: () -> Unit, activeTab: Boolean) {
    val state by vm.screen.collectAsStateWithLifecycle()
    val pad = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = LocalLibraryBottomPadding.current + 24.dp)
    val picker = LocalModePicker.current
    val loggedIn = state.step == QqStep.LIBRARY
    var qualityOpen by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf(false) }
    val hub = LocalQqHub.current
    // Rapid consecutive pops can leave more than one old page animating at once.
    // Retain only this composition's destination so an exiting page never flashes Home.
    val dest = remember(hub, route) { hub?.here(route) }
    if (route.startsWith("qq:") && dest == null) return
    when {
        dest != null && hub != null -> when {
            dest.section != null -> QqLibrarySectionPage(state, dest.section, pad, hub)
            dest.list != null -> CompositionLocalProvider(LocalQqList provides dest.list) {
                // The VM exposes one open list. A predictive preview must never show another
                // list's tracks or replace the departing visit's scroll anchor with a short header.
                val previous = remember(dest) { mutableStateOf<QqScreen?>(null) }
                val current = state.takeIf { it.opened?.id == dest.list.id }
                if (current != null) SideEffect { previous.value = current }
                val shown = current ?: previous.value ?: state.copy(opened = dest.list,
                    songs = emptyList(), loading = true, trackError = false)
                QqTracks(shown, player, pad, vm, dest)
            }
            dest.kind != null -> QqDiscover(hub.gateway, dest.kind, dest.card, player, pad, hub::open, hub::playlist,
                albumTravelKey = dest.albumTravelKey) {
                hub.Controls(dest.kind, it)
            }
            else -> QqSearch(hub.gateway, player, pad, hub::open, hub::playlist)
        }
        tab == 2 -> LazyColumn(Modifier.fillMaxSize(), root, pad, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            item { Panel {
                if (loggedIn) state.gateway?.let { current ->
                    AccountSummary(current.owner, state.shelf.name, state.shelf.avatar, word(R.string.qq_title))
                    Rule()
                    QqBenefits(state.shelf, state.syncing)
                    Rule()
                }
                Entry(Icons.Outlined.Headphones, word(R.string.switch_provider), word(R.string.qq_title), picker)
                if (loggedIn) {
                    Rule()
                    Entry(Icons.Outlined.GraphicEq, word(R.string.qq_quality_label)) { qualityOpen = true }
                    Rule()
                    Entry(Icons.Outlined.Refresh, word(R.string.qq_refresh), action = vm::refresh)
                    Rule()
                    Entry(Icons.AutoMirrored.Outlined.Logout, word(R.string.qq_logout)) { confirming = true }
                }
            } }
            item { Panel {
                CloudHomeEntry("qq"); Rule(); CommonPreferences(greet, welcome, { open("外观与动效") })
                Rule(); Entry(Icons.Outlined.Bedtime, "睡眠定时", action = sleep)
            } }
            item { Panel { AboutEntry({ open(ABOUT_TITLE) }) } }
        }
        else -> {
            // Pager prefetch must not duplicate the phone verification dialog or cancel another tab.
            if (!activeTab && !loggedIn) return
            val motion = LocalNightMotion.current
            // Do not transition on each page of songs, refresh or a restored login.
            val panel = when {
                !loggedIn -> state
                state.justConnected && motion.enabled -> QqScreen(QqStep.LIBRARY)
                else -> null
            }
            LibraryLanding(tab == 1) {
            AnimatedContent(panel, modifier = Modifier.fillMaxSize(), contentKey = { screen ->
                when (screen?.step) {
                    null -> "library"
                    QqStep.LIBRARY -> "connected"
                    else -> "sign-in"
                }
            }, transitionSpec = {
                // Phone/QR steps share the seekable page below. Only crossfade
                // between sign-in, confirmation and the connected library here.
                val enter = fadeIn(motion.transition(245)) + slideInVertically(motion.transition(260)) { it / 24 }
                val leave = fadeOut(motion.transition(145)) + scaleOut(motion.transition(165), targetScale = .95f)
                ContentTransform(enter, leave, sizeTransform = null)
            }, label = "QQ sign-in") { screen ->
                when {
                    screen == null -> if (hub != null) QqHome(state, tab, root, pad, hub, player, activeTab)
                    screen.step == QqStep.LIBRARY -> Column(Modifier.fillMaxSize().padding(pad),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Box(contentAlignment = Alignment.BottomEnd) {
                            Image(painterResource(R.drawable.qq_wave), null, Modifier.size(82.dp))
                            Icon(Icons.Outlined.CheckCircle, null, Modifier.size(34.dp)
                                .background(Color.White, RoundedCornerShape(50)), tint = Color(0xff12aa79))
                        }
                        Spacer(Modifier.height(16.dp))
                        Text(word(R.string.qq_connected), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    }
                    else -> QqWelcome(screen, vm, pad, picker)
                }
            }
            }
        }
    }
    if (qualityOpen) QqQualitySheet { qualityOpen = false }
    if (confirming) VoyageDialog(onDismissRequest = { confirming = false },
        title = { Text(word(R.string.qq_logout_title)) },
        text = { Text(word(R.string.qq_logout_detail)) },
        confirmButton = { WaveTextButton({ confirming = false; vm.signOut(player::disconnectQq) }) {
            Text(word(R.string.qq_logout))
        } },
        dismissButton = { WaveTextButton({ confirming = false }) { Text(word(R.string.cancel)) } })
}

@Composable internal fun QqWelcome(state: QqScreen, vm: QqLibrary, pad: PaddingValues, picker: (() -> Unit)?) {
    val challenge = state.step in setOf(QqStep.PHONE, QqStep.REQUESTING, QqStep.WAITING, QqStep.SCANNED)
    // QR scan updates do not create new visits. During a preview the account is
    // still live; show the method chooser without resetting the login session.
    SlidePage(challenge, false, challenge, vm::cancelCode) { showingChallenge ->
        var last by remember { mutableStateOf(QqScreen(QqStep.SIGNED_OUT)) }
        val shown = if (showingChallenge == challenge) state else last
        if (showingChallenge == challenge) SideEffect { last = state }
        QqWelcomeContent(shown, vm, pad, picker, showingChallenge)
    }
}

@Composable private fun QqWelcomeContent(state: QqScreen, vm: QqLibrary, pad: PaddingValues,
                                         picker: (() -> Unit)?, active: Boolean) {
    val busy = state.step == QqStep.RESTORING
    val wide = LocalPageWidth.current >= 710
    val mint = Color(0xff24be8a)
    val head: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Image(painterResource(R.drawable.qq_wave), null, Modifier.size(if (wide) 92.dp else if (active) 48.dp else 64.dp))
            if (wide || !active) Text(word(R.string.qq_connect), fontWeight = FontWeight.Bold, fontSize = if (wide) 29.sp else 23.sp,
                textAlign = TextAlign.Center, lineHeight = 32.sp)
            if (wide || !active) Text(word(R.string.qq_intro_long), textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 314.dp), color = LocalContentColor.current.copy(alpha = .76f))
        }
    }
    val card: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
            GlassGroup(26.dp, MaterialTheme.colorScheme.surface, PaddingValues(18.dp)) {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when {
                        busy -> CircularProgressIndicator(Modifier.size(32.dp))
                        state.step == QqStep.PHONE -> QqPhoneForm(vm, state.sms, mint, state.issue)
                        active -> {
                            val image = state.code
                            Box(Modifier.sizeIn(maxWidth = 210.dp).fillMaxWidth().aspectRatio(1f)
                                .background(Color.White, RoundedCornerShape(16.dp)).padding(14.dp),
                                contentAlignment = Alignment.Center) {
                                if (image == null) CircularProgressIndicator(Modifier.size(36.dp), color = mint)
                                else Image(remember(image) { image.asImageBitmap() }, word(R.string.qq_qr), Modifier.fillMaxSize())
                            }
                            Crossfade(state.step, animationSpec = LocalNightMotion.current.transition(180), label = "scan") {
                                Text(word(when (it) {
                                    QqStep.REQUESTING -> R.string.qq_generating
                                    QqStep.SCANNED -> R.string.qq_approve
                                    else -> if (state.weChat) R.string.qq_wx_scan else R.string.qq_qq_scan
                                }), textAlign = TextAlign.Center)
                            }
                            if (image != null && state.step == QqStep.WAITING)
                                QqQrActions(image, state.weChat, vm)
                            WaveTextButton(vm::cancelCode) { Text(word(R.string.cancel)) }
                        }
                        else -> {
                            val status = when (state.step) {
                                QqStep.DECLINED -> R.string.qq_declined
                                QqStep.EXPIRED -> R.string.qq_expired
                                QqStep.FAILED -> R.string.qq_failed
                                else -> R.string.qq_choose
                            }
                            Text(word(status), fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                            QqMethods(vm, mint)
                        }
                    }
                }
            }
            if (picker != null && (wide || !active)) {
                Spacer(Modifier.height(10.dp))
                WaveTextButton({ vm.cancelCode(); picker() }) { Text(word(R.string.switch_provider)) }
            }
        }
    }
    // Exclude the dock from the viewport, not just the end of the scroll range.
    // The keyboard replaces the dock; on compact forms the back action leads to the picker.
    val inset = PaddingValues(bottom = LocalLibraryBottomPadding.current + 4.dp)
    BoxWithConstraints(Modifier.fillMaxSize().padding(inset).consumeWindowInsets(inset).imePadding()) {
        val available = (maxHeight - pad.calculateTopPadding()).coerceAtLeast(0.dp)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding()).heightIn(min = available),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            if (wide) Row(Modifier.widthIn(max = 970.dp).fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(36.dp), verticalAlignment = Alignment.CenterVertically) {
                head(Modifier.weight(1f)); card(Modifier.weight(1.1f))
            } else {
                val fit = Modifier.widthIn(max = 432.dp).fillMaxWidth()
                head(fit.padding(top = 8.dp)); Spacer(Modifier.height(14.dp))
                card(fit)
            }
        }
    }
}

@Composable internal fun QqRetry(message: Int, retry: () -> Unit) {
    Panel {
        Spacer(Modifier.height(14.dp))
        SourceNote(word(message))
        WaveTextButton(retry) { Text(word(R.string.qq_retry)) }
    }
}

@Composable private fun QqTracks(state: QqScreen, player: PlayerModel, pad: PaddingValues, vm: QqLibrary, visit: QqPlace) {
    val source = state.opened ?: return
    val list = (visit.list ?: source).forVisit(state.shelf.lists)
    var query by rememberSaveable(list.id.value) { mutableStateOf("") }
    val songs = remember(state.songs, query) {
        val term = query.trim()
        if (term.isEmpty()) state.songs else state.songs.filter {
            it.title.contains(term, true) || it.artist.contains(term, true) || it.album.contains(term, true)
        }
    }
    val waiting = state.loading || (state.trackError && state.songs.isEmpty())
    val scroll = rememberVisitScroll(waiting)
    val host = LocalTabArtwork.current
    val tablet = LocalTablet.current
    // Observe the threshold from composition, not inside SideEffect. The list can
    // scroll without ever recomposing this screen.
    val collapsed = remember(scroll) { derivedStateOf { scroll.firstVisibleItemIndex > 0 } }.value
    val hub = LocalQqHub.current
    // rememberVisitScroll uses a disposable, zero-position list while restoring a
    // deep anchor. Its header isn't the position the user left on this visit.
    val current = hub?.current
    var restoring by remember(scroll) { mutableStateOf(waiting && visit.compact && !collapsed) }
    SideEffect {
        if (!waiting || collapsed) restoring = false
        visit.updateCompact(current, restoring, collapsed)
    }
    val cover = if (list.dirId == 201) hub?.likedArtwork.orEmpty() else list.realCover
    PlaylistCoverFrame(cover, scroll, host) {
        LazyColumn(Modifier.fillMaxSize().readingPane(tablet), state = scroll, contentPadding = pad) {
            item(key = "hero") {
                PlaylistHero(list, state, scroll, query, { query = it }, songs.size, { vm.open(list) }) {
                    songs.firstOrNull()?.let { player.play(it, songs) }
                }
            }
            if (state.trackError && state.songs.isEmpty())
                item("retry") { QqRetry(R.string.qq_track_error) { vm.open(list) } }
            if (songs.isEmpty() && (!state.trackError || state.songs.isNotEmpty()) && !state.loading)
                item("empty") { SourceNote(word(if (query.isNotBlank()) R.string.s_no_matches else R.string.qq_no_songs)) }
            itemsIndexed(songs, key = { index, track -> "$index:" + track.id }) { index, track ->
                SongCell(index, songs.size, Modifier.playlistArrival(host, index + 2), groupMiuix = true) {
                    // Albums and even individual songs can repeat. Match this visit's exact lazy row on return.
                    val origin = if (track.cover.isBlank()) null else "qq-art:${visit.key}:row:$index:${track.id}"
                    TrackRow(track, player, { player.play(track, songs) }, albumTravelKey = origin)
                }
            }
        }
    }
}
