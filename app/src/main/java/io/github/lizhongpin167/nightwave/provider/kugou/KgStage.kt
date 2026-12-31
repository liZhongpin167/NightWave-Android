package io.github.lizhongpin167.nightwave.provider.kugou

import io.github.lizhongpin167.nightwave.unified.LocalMixedQueue
import io.github.lizhongpin167.nightwave.unified.unified

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.QueueMusic
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.musicone.source.sdk.*
import com.musicone.source.sdk.SourceLibrarySection.*
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.orbit.coverTravel
import io.github.lizhongpin167.nightwave.orbit.SectionLabel
import io.github.lizhongpin167.nightwave.provider.SourceNote
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text

import androidx.compose.animation.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color

@Composable internal fun RowScope.KgTitleArt(visit: KgVisit?) {
    if (visit == null) return
    val motion = LocalNightMotion.current
    AnimatedVisibility(visit.compact,
        enter = expandHorizontally(motion.transition(220)) + fadeIn(motion.transition(200)),
        exit = shrinkHorizontally(motion.transition(190)) + fadeOut(motion.transition(135))) {
        val image = LocalPlaylistImage.current
        val bitmap = remember(visit) { image?.takeIf { it.url == visit.cover } }?.bitmap?.value
        Box(Modifier.padding(start = 10.dp, end = 4.dp)) {
            val art = Modifier.size(32.dp)
            if (bitmap != null && !bitmap.isRecycled)
                Image(bitmap.asImageBitmap(), null, art.coverTravel(visit.key), contentScale = ContentScale.Crop)
            else KgTile(visit.item, visit.key, art)
        }
    }
}

@Composable internal fun KgSong(song: SourceTrackDetails, action: () -> Unit) {
    val playing = LocalRowPlayback.current
    val explorer = LocalKgExplorer.current
    val active = explorer?.playback?.details(playing.id)?.track?.identity == song.track.identity
    val model = explorer?.model
    val canInsert = song.access.playable && model != null
    var askOrder by remember(song.track.identity, canInsert) { mutableStateOf<Int?>(null) }
    val mixed = LocalMixedQueue.current
    val requestNext: () -> Unit = {
        if (model != null) {
            val state = model.state.value
            val repeatOne = state.repeat == androidx.media3.common.Player.REPEAT_MODE_ONE
            when {
                !canInsert -> Unit
                mixed != null -> mixed.insertNative(song.track.identity.accountId?.let { song.unified(it) })
                state.shuffle && repeatOne -> askOrder = R.string.queue_order_confirm
                state.shuffle -> askOrder = R.string.queue_disable_shuffle
                repeatOne -> askOrder = R.string.queue_disable_repeat
                else -> model.queueKugou(song)
            }
        }
    }
    askOrder?.let { prompt ->
        VoyageDialog({ askOrder = null }, { Text(word(R.string.queue_play_next)) }, { Text(word(prompt)) },
            { WaveTextButton({ askOrder = null; model?.queueKugou(song, true) }) { Text(word(R.string.queue_confirm)) } },
            { WaveTextButton({ askOrder = null }) { Text(word(R.string.cancel)) } })
    }
    QueueSwipe(canInsert, null, requestNext, leftNextId = kgSongKey(song)) {
        KgSongBody(song, action, active, if (canInsert) requestNext else null)
    }
}

@Composable private fun KgSongBody(song: SourceTrackDetails, action: () -> Unit, active: Boolean, requestNext: (() -> Unit)?) {
    val touch = LocalTouch.current
    val shape = RoundedCornerShape(18.dp)
    val colors = MaterialTheme.colorScheme
    val playing = LocalRowPlayback.current
    Row(Modifier.fillMaxWidth().surfacePull(shape).clip(shape)
        .background(if (LocalMiuix.current) colors.surface else Color.Transparent)
        .clickable(interactionSource = null, indication = null, enabled = song.access.playable) {
            touch.play()
            action()
        }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        SurfaceContent {
            KgArtwork(song.coverUrl, song.albumId)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(song.track.title, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    when (song.access.badge) {
                        TrackAccessBadge.MEMBERSHIP -> VipLabel()
                        TrackAccessBadge.PURCHASE -> Text(word(R.string.kg_purchase), fontSize = 11.sp, color = Accent)
                        else -> Unit
                    }
                    if (song.access.trialAvailable) Text(word(R.string.kg_trial), fontSize = 11.sp)
                    Text(song.artistsText.ifBlank { song.album }, Modifier.weight(1f), fontSize = 12.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onBackground.copy(alpha = .55f))
                }
            }
            if (!song.access.playable) Icon(Icons.Outlined.Block, word(R.string.kg_unlinked), Modifier.size(18.dp))
            else if (active && playing.standbyLabel == null) PlayingMark(playing.playing, colors.primary)
            KgSongActions(song, next = requestNext)
        }
    }
}

internal fun kgReveal(progress: Float, order: Int): Float {
    val begin = .06f + order.coerceIn(0, 7) * .043f
    val p = ((progress - begin) / (.92f - begin)).coerceIn(0f, 1f)
    return p * (2f - p)
}

private fun Modifier.kgArrival(host: TabArtPage?, order: Int): Modifier {
    if (host == null || host.trip.playlistReturn != host.outgoing) return this
    return graphicsLayer {
        val reveal = kgReveal(1f - host.hidden.value, order)
        alpha = reveal
        val rest = 1f - reveal
        translationY = rest * (26 + 2 * order.coerceIn(0, 6)).dp.toPx()
        scaleX = 1f - rest * .075f
        scaleY = scaleX
    }
}

@Composable internal fun KgTracks(vm: KgAccount, visit: KgVisit, active: Boolean, pad: PaddingValues, play: KgPlay) {
    val scroll = playlistScroll(visit.filter, rememberVisitScroll(vm.loadingTracks))
    val host = LocalTabArtwork.current
    val motion = LocalNightMotion.current
    val collapsed by remember(scroll) { derivedStateOf { scroll.firstVisibleItemIndex > 0 } }
    SideEffect { if (active) visit.compact = collapsed }
    val query = visit.filter.query
    val songs = remember(vm.tracks, query) {
        val term = query.trim()
        if (term.isEmpty()) vm.tracks else vm.tracks.filter {
            it.track.title.contains(term, true) || it.artistsText.contains(term, true) || it.album.contains(term, true)
        }
    }
    val cover = visit.cover
    // Late network rows still animate even after the shared cover has landed.
    val arrival = remember(visit) { androidx.compose.animation.core.Animatable(if (vm.tracks.isEmpty()) 0f else 1f) }
    LaunchedEffect(visit, vm.tracks.isNotEmpty()) {
        if (vm.tracks.isNotEmpty()) {
            if (motion.decorative) arrival.animateTo(1f, motion.transition(270))
            else arrival.snapTo(1f)
        }
    }
    PlaylistFilterFrame(cover, scroll, host, visit.filter) {
        LazyColumn(Modifier.fillMaxSize(), state = scroll, contentPadding = pad) {
            item("hero") {
                CollectionStage(artwork = { side ->
                    val parallax = if (!motion.decorative) Modifier else Modifier.graphicsLayer {
                        val step = if (scroll.firstVisibleItemIndex > 0) 1f else
                            (scroll.firstVisibleItemScrollOffset / side.toPx().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        translationY = step * size.height * .12f
                        scaleX = 1f - .14f * step
                        scaleY = scaleX
                        alpha = 1f - step * step
                    }
                    val bitmap = LocalPlaylistImage.current?.takeIf { it.url == cover }?.bitmap
                    val sharp = cover.isBlank() || bitmap?.value?.isRecycled == false
                    val origin = if (host?.outgoing == true && !sharp) null else visit.key
                    val travel = parallax.coverTravel(origin, staticArt = sharp).size(side)
                    if (cover.isNotBlank()) ImmersivePlaylistCover(cover, travel) else RecordSleeve(travel)
                }) { split, _ ->
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (split) Alignment.Start else Alignment.CenterHorizontally) {
                        Text(visit.item.kgName(), Modifier.kgArrival(host, 0),
                            fontSize = if (split) 27.sp else 23.sp, lineHeight = if (split) 34.sp else 29.sp,
                            fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis,
                            textAlign = if (split) TextAlign.Start else TextAlign.Center)
                        val total = visit.item.count
                        val count = when {
                            vm.displayOnly && query.isBlank() -> quantityLabel(R.plurals.song_count, songs.size)
                            query.isNotBlank() -> quantityLabel(R.plurals.song_count, songs.size)
                            total != null && total > songs.size && (vm.more || vm.loadingTracks || vm.trackFailure) ->
                                language().res.getString(R.string.qq_loaded, songs.size, total)
                            vm.loadingTracks && songs.isEmpty() -> ""
                            else -> quantityLabel(R.plurals.song_count, songs.size)
                        }
                        Box(Modifier.kgArrival(host, 0)) {
                            PlaylistProgress(count, vm.loadingTracks, word(R.string.kg_retry),
                                null, split)
                        }
                        val first = songs.indexOfFirst { it.access.playable }
                        PlaylistHeroActions({ if (first >= 0) play(songs, first) }, first >= 0,
                            Modifier.kgArrival(host, 1))
                    }
                }
            }
            val deferred = vm.migrating && visit.item.accountFavorites
            if (deferred || vm.displayOnly) item("saved") {
                SourceNote(word(if (deferred) R.string.kg21_importing else R.string.kg21_cached))
            }
            if (songs.isEmpty() && !deferred && !vm.loadingTracks && !vm.trackFailure) item {
                SourceNote(word(if (query.isBlank()) R.string.kg_no_items else R.string.s_no_matches))
            }
            itemsIndexed(songs) { index, song ->
                SongCell(index, songs.size, Modifier.kgArrival(host, index + 2).graphicsLayer {
                    val rest = 1f - arrival.value
                    alpha = 1f - rest
                    translationY = rest * 18.dp.toPx()
                    scaleX = 1f - rest * .045f
                    scaleY = scaleX
                }, groupMiuix = true) {
                    KgSong(song) { play(songs, index) }
                }
            }
            if (!deferred && (vm.more || vm.trackFailure)) item {
                if (vm.trackFailure) vm.trackIssue?.let { SourceNote(word(it.label)) }
                if (!vm.checkRequired) WaveTextButton(vm::next, Modifier.fillMaxWidth(), enabled = !vm.loadingTracks) {
                    Text(word(when {
                        vm.loadingTracks -> R.string.kg_loading
                        vm.trackFailure -> R.string.kg_retry
                        else -> R.string.more
                    }))
                }
            }
        }
    }
}
