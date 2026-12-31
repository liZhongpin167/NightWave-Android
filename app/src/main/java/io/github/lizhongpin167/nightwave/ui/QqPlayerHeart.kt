package io.github.lizhongpin167.nightwave.ui

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.provider.qq.*
import kotlinx.coroutines.delay

internal enum class PlayerLikeGate { WAIT, ACCOUNT, SONG, DIRECTORY, READY }

internal fun playerLikeGate(
    source: String, numericId: Long?, owner: String?, restoring: Boolean, syncing: Boolean, hasLikes: Boolean
): PlayerLikeGate = when {
    !source.startsWith(QQ_PREFIX) || source.length == QQ_PREFIX.length -> PlayerLikeGate.ACCOUNT
    numericId == null || numericId <= 0L -> PlayerLikeGate.SONG
    restoring -> PlayerLikeGate.WAIT
    owner != source -> PlayerLikeGate.ACCOUNT
    hasLikes -> PlayerLikeGate.READY
    syncing -> PlayerLikeGate.WAIT
    else -> PlayerLikeGate.DIRECTORY
}

/** The restored queue and the visible library may belong to different services.
 * Show the control immediately. Only a tap may start a QQ directory lookup.
 * No local favourite fallback, and the normal QQ dialog still owns all mutations. */
@Composable internal fun QqPlayerHeart(
    track: Track, player: PlayerModel, host: QqHub?, motion: Boolean,
    fill: Color, accent: Color, muted: Color, modifier: Modifier
) = key(track.sourceId, track.id) {
    val vm = host?.vm ?: viewModel<QqLibrary>()
    val screen by vm.screen.collectAsStateWithLifecycle()
    val gateway = screen.gateway
    val sameOwner = gateway?.owner == track.sourceId
    val liked = if (sameOwner) screen.likeStatus(track) else null
    val gate = playerLikeGate(track.sourceId, QqSongKey(track).numeric, gateway?.owner,
        screen.step == QqStep.RESTORING, screen.syncing, screen.shelf.lists.any { it.dirId == 201 })
    var requested by remember { mutableStateOf(false) }
    var failure by remember { mutableIntStateOf(0) }
    // An off-tab hub only hosts QqPrompt.Like, never changes the visible navigation stack.
    val hub = host ?: remember(vm, gateway, sameOwner) {
        if (gateway != null && sameOwner) QqHub(vm, gateway, release = {}, visit = {}) else null
    }
    if (host == null && hub != null) hub.Dialogs(player)
    if (failure != 0) {
        val close = { failure = 0 }
        VoyageDialog(close, { Text(word(R.string.q4_heart)) }, { Text(word(failure)) },
            { WaveTextButton(close) { Text(word(R.string.cancel)) } })
    }
    LaunchedEffect(requested, gate, hub) {
        if (!requested) return@LaunchedEffect
        when (gate) {
            PlayerLikeGate.WAIT -> { delay(15_000); failure = R.string.qq_panel_network }
            PlayerLikeGate.ACCOUNT -> failure = R.string.qq_panel_account
            PlayerLikeGate.SONG -> failure = R.string.qq_write_invalid
            PlayerLikeGate.DIRECTORY -> failure = R.string.qq_panel_service
            PlayerLikeGate.READY -> {
                if (hub != null && hub.gateway === vm.screen.value.gateway &&
                    hub.gateway.owner == track.sourceId && player.app.qqMusic.owns(track.sourceId)) {
                    hub.prompt = QqPrompt.Like(track)
                } else failure = R.string.qq_panel_account
            }
        }
        requested = false
    }
    PlayerButton(if (liked == true) WaveIcons.Favorite else WaveIcons.FavoriteBorder,
        word(if (liked == null) R.string.qq_like_unknown else R.string.q4_heart),
        motion, {
            if (!requested && !screen.writing) {
                if (gate == PlayerLikeGate.WAIT) vm.enter()
                if (gate == PlayerLikeGate.DIRECTORY) vm.retry(null)
                requested = true
            }
        }, trackKey = track.id, enabled = !requested && !screen.writing,
        background = fill, foreground = if (liked == true) accent else muted, modifier = modifier)
}
