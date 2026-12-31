package io.github.lizhongpin167.nightwave.provider.kugou

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import io.github.lizhongpin167.nightwave.sync.LikeResult
import io.github.lizhongpin167.nightwave.sync.LikeSync
import io.github.lizhongpin167.nightwave.sync.kgIsLiked
import io.github.lizhongpin167.nightwave.sync.removeKg
import kotlinx.coroutines.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.musicone.source.sdk.*
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text

@Composable private fun KgRemoveDialog(sync: LikeSync, song: SourceTrackDetails, close: () -> Unit) {
    val res = language().res
    val enabled by sync.enabled.collectAsState()
    VoyageDialog(onDismissRequest = close,
        title = { Text(word(R.string.kg_remove_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(song.track.title, fontWeight = FontWeight.SemiBold)
                val details = listOf(song.artistsText, song.album).filter { it.isNotBlank() }
                if (details.isNotEmpty()) Text(details.joinToString(" · "))
                Text(word(if (enabled) R.string.kg_remove_sync else R.string.kg_remove_only))
            }
        },
        confirmButton = {
            WaveTextButton({ close(); sync.removeKg(song, res) }) { Text(word(R.string.kg_remove_confirm)) }
        },
        dismissButton = { WaveTextButton(close) { Text(word(R.string.cancel)) } })
}

// Compose only inside an open menu or the player: scrolling a playlist must not query each row.
@Composable private fun KgLikeAction(sync: LikeSync, song: SourceTrackDetails,
                                     closeMenu: (() -> Unit)? = null, confirmRemoval: () -> Unit) {
    val res = language().res
    val results by sync.kgState.collectAsState()
    val key = kgSongKey(song)
    val state = results[key]
    var checking by remember(key) { mutableStateOf(state == null) }
    LaunchedEffect(key) {
        try {
            if (!com.musicone.source.kugou.Kg19Directory.diagnostics) sync.checkKg(song)
        } finally { checking = false }
    }
    val liked = kgIsLiked(state)
    val busy = checking || state == LikeResult.RUNNING
    val icon = when {
        busy -> WaveIcons.FavoritePending
        liked -> WaveIcons.Favorite
        else -> WaveIcons.FavoriteBorder
    }
    val text = word(when {
        checking -> R.string.kg_check_like
        busy -> R.string.kg_like_pending
        liked -> R.string.kg_remove_action
        else -> R.string.kg_add
    })
    val action: () -> Unit = {
        if (!busy) {
            closeMenu?.invoke()
            if (liked) confirmRemoval() else sync.addKg(song, res)
        }
    }
    if (closeMenu != null) MenuChoice({ Text(text) }, action, icon = icon)
    else WaveIconButton(action, enabled = !busy, quiet = true) {
        Icon(icon, text, tint = if (liked) Accent else LocalContentColor.current)
    }
}

@Composable internal fun KgHeart(song: SourceTrackDetails, sync: LikeSync) {
    var confirming by remember(kgSongKey(song)) { mutableStateOf(false) }
    if (confirming) KgRemoveDialog(sync, song) { confirming = false }
    KgLikeAction(sync, song) { confirming = true }
}

@Composable internal fun KgSongActions(song: SourceTrackDetails, modifier: Modifier = Modifier,
                                        next: (() -> Unit)? = null) {
    val explorer = LocalKgExplorer.current ?: return
    val sync = explorer.model.app.likeSync
    val key = kgSongKey(song)
    var menu by remember(key) { mutableStateOf(false) }
    var confirming by remember(key) { mutableStateOf(false) }
    if (confirming) KgRemoveDialog(sync, song) { confirming = false }
    Box(modifier) {
        WaveIconButton(onClick = { menu = true }, quiet = true) {
            Icon(Icons.Default.MoreVert, displayLabel("歌曲操作"))
        }
        WaveMenu(expanded = menu, onDismissRequest = { menu = false }, songActions = true) {
            KgLikeAction(sync, song, closeMenu = { menu = false }) { confirming = true }
            if (next != null && song.access.playable) MenuChoice({ Text(word(R.string.queue_play_next)) }, {
                menu = false
                next()
            }, icon = Icons.Outlined.PlayArrow)
            if (song.artists.isNotEmpty() || song.artistsText.isNotBlank()) {
                MenuChoice({ Text(word(R.string.kg_artist)) }, {
                    menu = false
                    explorer.artist(song)
                }, icon = Icons.Outlined.Person)
            }
            MenuChoice({ Text(word(R.string.kg_album)) }, {
                menu = false
                explorer.open(kgAlbum(song), song.coverUrl)
            }, icon = Icons.Outlined.Album)
            MenuChoice({ Text(word(R.string.kg_similar)) }, {
                menu = false
                explorer.open(KgTarget.Similar(song))
            }, icon = Icons.Outlined.GraphicEq)
        }
    }
}

@Composable internal fun KgTarget.heading() = when (this) {
    KgTarget.Radio -> word(R.string.kg_radio)
    KgTarget.Recent -> word(R.string.kg_recent)
    is KgTarget.Similar -> word(R.string.kg_similar) + " · " + song.track.title
    is KgTarget.Artists -> word(R.string.artists)
    is KgTarget.Albums -> artist.name + " · " + word(R.string.albums)
    is KgTarget.Playlist -> word(R.string.playlist)
    is KgTarget.Find -> word(if (kind == SourceSearchKind.ARTIST) R.string.artists else R.string.albums) + " · " + term
    is KgTarget.Detail -> word(if (ref.kind == "artist") R.string.qq_disc_artist else R.string.qq_disc_album)
}

@Composable internal fun KgArtistPicker(explorer: KgExplorer, source: KgPlayback, owner: String) {
    val choices = explorer.picker ?: return
    key(choices) {
        VoyageDialog(explorer::back, { Text(word(R.string.kg_artist)) }, {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                choices.choices.forEach { ref ->
                    val match by produceState<SourceEntity?>(null, owner, ref) {
                        value = try {
                            withContext(Dispatchers.IO) {
                                if (source.owner() != owner) return@withContext null
                                val entity = if (ref.kgId() != null) source.account.entity(ref) else
                                    source.account.search(ref.name, SourceSearchKind.ARTIST, null).entities
                                        .singleOrNull { it.reference.kind == "artist" && it.reference.name.equals(ref.name, true) }
                                entity?.takeIf { source.owner() == owner }
                            }
                        } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
                    }
                    Row(Modifier.fillMaxWidth().waveClick {
                        val selected = match?.reference?.takeIf { it.kgId() != null } ?: ref
                        if (selected.kgId() != null) explorer.open(KgTarget.Detail(selected), kgCover(match?.artwork?.url))
                        else explorer.open(KgTarget.Find(ref.name, SourceSearchKind.ARTIST))
                    }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        KgArtwork(kgCover(match?.artwork?.url), "", true)
                        Text(ref.name, Modifier.weight(1f).padding(horizontal = 12.dp), fontWeight = FontWeight.SemiBold)
                        Icon(Icons.Outlined.ChevronRight, null, tint = Accent)
                    }
                }
            }
        }, { WaveTextButton(explorer::back) { Text(word(R.string.cancel)) } })
    }
}
