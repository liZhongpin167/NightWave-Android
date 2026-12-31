package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.sync.recording
import io.github.lizhongpin167.nightwave.sync.Platform as LikePlatform
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.orbit.CatalogLine
import io.github.lizhongpin167.nightwave.orbit.Row as CardRow
import io.github.lizhongpin167.nightwave.provider.qq.*
import kotlinx.coroutines.CancellationException

internal val LocalCardPage = staticCompositionLocalOf { "" }
internal val LocalCardParent = staticCompositionLocalOf { "" }
internal fun qqArtKey(page: String, artist: Boolean, id: String): String? =
    if (id.isBlank()) null else "qq-art:$page:" + (if (artist) "artist:" else "album:") + id

internal fun qqPlaylistKey(page: String, id: String): String? =
    if (id.isBlank()) null else "qq-art:$page:playlist:$id"

internal val LocalQqHub = staticCompositionLocalOf<QqHub?> { null }

internal data class QqPlayerOrigin(val route: String, val fromSources: Boolean, val fromAlbums: Boolean)

internal data class QqPlace(val key: String, val kind: QqKind?, val card: QqCard, val list: MusicPlaylistSummary?,
                            val section: QqLibrarySection? = null, val fromPage: String = "",
                            val albumTravelKey: String? = null) {
    val filter = PlaylistFilter()
    // A preview of the previous visit can be composed while the child is still on screen.
    // Collapse the title for that visit only.
    var compact by mutableStateOf(false)
        private set
    fun updateCompact(current: QqPlace?, restoring: Boolean, collapsed: Boolean) {
        // The same playlist can have multiple visits. A preview or an exiting
        // page keeps its last real cover until that exact visit becomes active.
        if (current === this && !restoring) compact = collapsed
    }
    // Belongs to this visit, not to the artist id or the whole account.
    var playerOrigin: QqPlayerOrigin? = null
    @Composable fun label() = when {
        section != null -> word(section.label)
        list != null && compact -> list.displayName()
        list != null -> word(R.string.qq_playlist)
        kind != null -> qqDiscoveryTitle(kind)
        else -> word(R.string.q4_search)
    }
}
internal sealed interface QqPrompt {
    data class Artist(val credits: List<QqCard>) : QqPrompt
    data class Comments(val track: Track) : QqPrompt
    data class Pick(val track: Track) : QqPrompt
    data class Like(val track: Track) : QqPrompt
    data class Name(val list: MusicPlaylistSummary?) : QqPrompt
    data class Confirm(val title: Int, val text: String, val affected: MusicPlaylistSummary? = null,
                       val submit: suspend QqEdits.() -> Unit) : QqPrompt
}

internal class QqHub(val vm: QqLibrary, val gateway: QqGateway, private val release: (String) -> Unit,
                     private val visit: (String) -> Unit,
                     private val playerOrigin: () -> QqPlayerOrigin? = { null }) {
    var likedArtwork by mutableStateOf("")
    val homeArtwork = QqHomeArtwork(gateway)
    private var serial = 0L
    private val path = mutableStateListOf<QqPlace>()
    var prompt by mutableStateOf<QqPrompt?>(null)
    private var leaving by mutableStateOf<QqPlace?>(null)
    fun here(key: String) = path.lastOrNull { it.key == key } ?: leaving?.takeIf { it.key == key }
    fun parent() = path.getOrNull(path.lastIndex - 1)?.key.orEmpty()
    val current get() = path.lastOrNull()
    fun playlistCover(from: String, to: String): Boolean {
        fun QqPlace.coverFrom(parent: String) =
            fromPage == parent && (list != null || albumTravelKey != null)
        return here(from)?.coverFrom(to) == true || here(to)?.coverFrom(from) == true
    }

    fun playlistArtist(from: String, to: String): Boolean {
        val a = here(from) ?: return false
        val b = here(to) ?: return false
        return (a.list != null && b.kind == QqKind.ARTIST && b.fromPage == from) ||
            (b.list != null && a.kind == QqKind.ARTIST && a.fromPage == to)
    }
    fun clear() {
        leaving = path.lastOrNull()
        path.forEach { release(it.key) }
        path.clear()
        prompt = null
    }
    fun pop(rendered: String): String {
        // Two callbacks can arrive before the header and the back handler recompose.
        // A back event belongs to its rendered visit, never the parent it just revealed.
        val top = path.lastOrNull() ?: return ""
        if (top.key != rendered || vm.screen.value.gateway !== gateway) return top.key
        leaving = path.removeLastOrNull()?.also { release(it.key) }
        val next = path.lastOrNull()
        next?.list?.let { if (it.id != vm.screen.value.opened?.id) vm.open(it) }
        return next?.key.orEmpty()
    }
    private fun push(kind: QqKind?, card: QqCard, list: MusicPlaylistSummary? = null,
                     section: QqLibrarySection? = null, albumTravelKey: String? = null) {
        if (vm.screen.value.gateway !== gateway) return
        prompt = null
        // Resolve only after a multi-artist choice is confirmed. Opening the same
        // artist from the player still needs its own visit above the original one.
        val origin = playerOrigin()
        if (origin == null && path.lastOrNull()?.let {
            it.section == section && it.kind == kind && it.card.id == card.id && it.list?.id == list?.id
        } == true) {
            visit(path.last().key); return
        }
        val dest = QqPlace("qq:" + (++serial), kind, card, list, section, path.lastOrNull()?.key.orEmpty(),
            albumTravelKey)
        dest.playerOrigin = origin
        if (path.size >= 18) release(path.removeAt(0).key)
        path.add(dest)
        if (list != null) vm.open(list)
        visit(dest.key)
    }
    fun open(kind: QqKind, card: QqCard) = push(kind, card)
    fun explore(kind: QqKind) = open(kind, QqCard("", ""))
    fun search() = push(null, QqCard("", ""))
    fun library(section: QqLibrarySection) = push(null, QqCard("", ""), section = section)
    fun playlist(item: MusicPlaylistSummary) = push(null, QqCard(item.id.value, item.title),
        item.forVisit(vm.screen.value.shelf.lists))
    fun artists(track: Track) {
        val rows = track.qqRefs().artists
        if (rows.size == 1) open(QqKind.ARTIST, rows.first())
        else if (rows.isNotEmpty()) prompt = QqPrompt.Artist(rows)
    }
    fun openAlbum(album: QqCard, albumTravelKey: String?) =
        push(QqKind.ALBUM, album, albumTravelKey = albumTravelKey)
}

@Composable internal fun QqHub.Controls(kind: QqKind, item: QqCard) {
    val state by vm.screen.collectAsStateWithLifecycle()
    val shelf = state.shelf
    val artist = kind == QqKind.ARTIST
    if (!artist && (kind != QqKind.ALBUM || item.numericId <= 0L)) return
    if ((if (artist) QqGroup.ARTISTS else QqGroup.ALBUMS) in shelf.missing || state.syncing) return
    val saved = if (artist) shelf.artists.any { it.id == item.id }
        else shelf.albums.any { it.id == item.id || it.numericId == item.numericId }
    val action = if (artist) { if (saved) R.string.q4_unfollow else R.string.q4_follow }
        else if (saved) R.string.q4_unalbum else R.string.q4_savealbum
    WaveTextButton({
        prompt = QqPrompt.Confirm(action, item.title) {
            if (artist) follow(item.id, !saved) else album(item.numericId, !saved)
        }
    }) { Text(word(action)) }
}

@Composable internal fun QqHub.ListControls(original: MusicPlaylistSummary) {
    val state by vm.screen.collectAsStateWithLifecycle()
    val shelf = state.shelf
    val mine = shelf.lists.firstOrNull { it.id == original.id }
    if (mine != null) {
        if (mine.isEditable == true) WaveTextButton({ prompt = QqPrompt.Name(mine) }) { Text(word(R.string.q4_rename)) }
    } else if (!state.syncing && !state.syncError && QqGroup.SAVED !in shelf.missing) {
        val id = original.id.value.toLongOrNull() ?: return
        val saved = shelf.saved.any { it.id == original.id }
        val action = if (saved) R.string.q4_unsave else R.string.q4_save
        WaveTextButton({ prompt = QqPrompt.Confirm(action, original.title) { saveList(id, !saved) } }) {
            Text(word(action))
        }
    }
}

@Composable internal fun QqHub.Menu(track: Track, albumTravelKey: String? = null, close: () -> Unit) {
    if (track.sourceId != gateway.owner) return
    val refs = remember(track) { track.qqRefs() }
    if (refs.artists.isNotEmpty()) MenuChoice({ Text(word(R.string.q4_artist)) }, { close(); artists(track) }, icon = Icons.Outlined.Person)
    refs.album?.let { album ->
        MenuChoice({ Text(word(R.string.q4_album)) }, { close(); openAlbum(album, albumTravelKey) }, icon = WaveIcons.Album)
    }
    if ((track.metadataKey.substringBefore('|').toLongOrNull() ?: 0) <= 0) return
    val state by vm.screen.collectAsStateWithLifecycle()
    if (state.shelf.lists.any { it.dirId == 201 }) MenuChoice({ Text(word(R.string.q4_heart)) },
        { close(); prompt = QqPrompt.Like(track) }, icon = WaveIcons.FavoriteBorder)
    MenuChoice({ Text(word(R.string.q4_add)) }, { close(); prompt = QqPrompt.Pick(track) }, icon = WaveIcons.LibraryMusic)
    val current = LocalQqList.current
    if (current?.isEditable == true) MenuChoice({ Text(word(R.string.q4_remove)) }, {
        close()
        prompt = QqPrompt.Confirm(R.string.q4_remove, track.title + " · " + current.title, current) {
            song(current, track, false)
        }
    })
    MenuChoice({ Text(word(R.string.qq_comments)) }, { close(); prompt = QqPrompt.Comments(track) },
        icon = Icons.Outlined.ChatBubbleOutline)
}

internal val LocalQqList = staticCompositionLocalOf<MusicPlaylistSummary?> { null }

@Composable internal fun QqHub.Dialogs(player: PlayerModel) {
    val what = prompt ?: return
    val state by vm.screen.collectAsStateWithLifecycle()
    val shelf = state.shelf
    val res = language().res
    val close = { prompt = null }
    fun apply(list: MusicPlaylistSummary?, like: QqLikeChange? = null, block: suspend QqEdits.() -> Unit) {
        if (state.writing || vm.screen.value.writing) return
        val knownAbsent = what is QqPrompt.Like && vm.screen.value.likeStatus(what.track) == false
        val tap = if (like != null) player.app.likeSync.capture(LikePlatform.QQ) else null
        var acknowledged = false
        vm.change(gateway, list, like, {
            if (like?.save == true && what is QqPrompt.Like) {
                player.app.likeSync.beforeSave(LikePlatform.QQ, gateway.owner, what.track.remoteId, what.track.recording())
            }
            block()
            acknowledged = true
        }) { result ->
            if (result == QqWriteResult.CONFIRMED && like != null && tap != null && what is QqPrompt.Like) {
                val sync = player.app.likeSync
                // Retain the MID for matching, but never undo an unverified source add.
                if (like.save) sync.added(LikePlatform.QQ, gateway.owner, what.track.recording(),
                    what.track.remoteId, reversible = knownAbsent && acknowledged, tap = tap)
                else sync.removed(LikePlatform.QQ, gateway.owner, what.track.recording(), what.track.remoteId, tap = tap)
            }
            player.message.value = res.getString(when (result) {
                QqWriteResult.CONFIRMED -> R.string.q4_changed
                QqWriteResult.ACCOUNT -> R.string.qq_panel_account
                QqWriteResult.REJECTED -> R.string.qq_write_rejected
                QqWriteResult.INVALID -> R.string.qq_write_invalid
                QqWriteResult.UNKNOWN -> if (like != null) R.string.qq_like_unverified else R.string.q4_failed
            })
        }
        close()
    }
    when (what) {
        is QqPrompt.Comments -> QqCommentSheet(gateway, what.track, close)
        is QqPrompt.Artist -> VoyageDialog(close, { Text(word(R.string.q4_artist)) }, {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                what.credits.forEach { a -> CatalogLine(a.asRow(true)) { open(QqKind.ARTIST, a) } }
            }
        }, { WaveTextButton(close) { Text(word(R.string.cancel)) } })
        is QqPrompt.Pick -> VoyageDialog(close, { Text(word(R.string.q4_add)) }, {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val choices = shelf.lists.filter { it.isEditable == true }
                if (choices.isEmpty()) Text(word(R.string.q4_no_lists))
                choices.forEach { list ->
                    WaveTextButton({ prompt = if (list.dirId == 201) QqPrompt.Like(what.track) else QqPrompt.Confirm(R.string.q4_add, what.track.title + " · " + list.title, list) {
                        song(list, what.track, true)
                    } }) { Text(list.title) }
                }
            }
        }, { WaveTextButton(close) { Text(word(R.string.cancel)) } })
        is QqPrompt.Name -> {
            val list = what.list
            var input by remember(what) { mutableStateOf(list?.title.orEmpty()) }
            val name = input.trim()
            val action = if (list == null) R.string.q4_create else R.string.q4_rename
            VoyageDialog(close, { Text(word(action)) }, {
                OutlinedTextField(input, { input = it.take(48) }, label = { Text(word(R.string.q4_name)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth())
            }, {
                if (name.isNotEmpty() && name != list?.title && !state.writing) WaveTextButton({
                    apply(list) { if (list == null) create(name) else rename(list, name) }
                }) { Text(word(R.string.done)) }
            }, { WaveTextButton(close) { Text(word(R.string.cancel)) } })
        }
        is QqPrompt.Confirm -> VoyageDialog(close, { Text(word(what.title)) },
            { Text(what.text + "\n\n" + word(R.string.q4_confirm_cloud)) }, {
                if (!state.writing) WaveTextButton({ apply(what.affected, block = what.submit) }) { Text(word(what.title)) }
                else CircularProgressIndicator()
            }, { WaveTextButton(close) { Text(word(R.string.cancel)) } })
        is QqPrompt.Like -> {
            val list = shelf.lists.firstOrNull { it.dirId == 201 }
            var attempt by remember(what) { mutableIntStateOf(0) }
            val liked = state.likeStatus(what.track)
            var failed by remember(what, list?.id, attempt) { mutableStateOf(false) }
            LaunchedEffect(what, list?.id, attempt) {
                try {
                    vm.checkLike(gateway, requireNotNull(list), what.track, retry = attempt > 0)
                    failed = vm.screen.value.likeStatus(what.track) == null
                }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { failed = true }
            }
            // Freeze the intent before showing confirmation. A late page must never
            // turn an Add button under the finger into an immediate Unlike.
            var intent by remember(what, list?.id) { mutableStateOf(liked?.not()) }
            val save = intent
            val action = when (save) { true -> R.string.q4_like; false -> R.string.q4_unlike; null -> R.string.q4_heart }
            val alreadyLiked = save == true && liked == true
            VoyageDialog(close, { Text(word(action)) }, {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(what.track.title)
                    Spacer(Modifier.height(8.dp))
                    when {
                        alreadyLiked || (save == null && liked == true) -> Text(word(R.string.qq_like_present))
                        save != null || liked == false -> Text(word(R.string.q4_confirm_cloud))
                        failed -> Text(word(R.string.qq_like_read))
                        else -> {
                            Text(word(R.string.qq_like_checking))
                            Spacer(Modifier.height(8.dp))
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                }
            }, {
                if (list != null && !state.writing && !alreadyLiked) {
                    if (save == null) {
                        if (failed && liked == null) WaveTextButton({ attempt++ }) { Text(word(R.string.qq_retry)) }
                        WaveTextButton({ intent = liked != true }) {
                            Text(word(if (liked == true) R.string.q4_unlike else R.string.qq_like_add))
                        }
                    } else WaveTextButton({
                        apply(list, QqLikeChange(QqSongKey(what.track), save)) { song(list, what.track, save) }
                    }) { Text(word(action)) }
                }
            }, { WaveTextButton(close) { Text(word(R.string.cancel)) } })
        }
    }
}
internal fun QqCard.asRow(artist: Boolean = false) =
    CardRow(title, subtitle, (if (artist) "qq:artist:" else "qq:album:") + id, cover)
