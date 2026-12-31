package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.lizhongpin167.nightwave.R

/** Owned by a visit, not the provider or playlist id. The toolbar outlives lazy item zero. */
@Stable internal class PlaylistFilter {
    // Linked Spotify playlists can show a loading/error page before any rows are mounted.
    private var hosts by mutableIntStateOf(0)
    val attached get() = hosts > 0
    // A returning page may attach before the outgoing composition is released.
    fun attach() { hosts++ }
    fun detach() { if (hosts > 0) hosts-- }
    var editor by mutableLongStateOf(0L)
        private set
    var expanded by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set

    fun toggle() {
        if (expanded) close() else {
            editor++
            expanded = true
        }
    }

    fun change(text: String) {
        // Ignore a final IME edit delivered to the outgoing field after dismissal.
        if (expanded) query = text.take(120).dropLastWhile { it.isHighSurrogate() }
    }

    // Decide from the *rendered* field which list owns the callback. Two IME edits can
    // arrive before the next frame; never reset the user's original, unfiltered position.
    fun edit(owner: Long, rendered: String, next: String): Boolean {
        if (!expanded || editor != owner) return false
        change(next)
        return rendered.isNotBlank() && query.isNotBlank() && rendered.trim() != query.trim()
    }

    fun close() {
        expanded = false
        query = ""
    }
}

@Composable internal fun PlaylistFilterButton(filter: PlaylistFilter?, hint: Int = R.string.qq_filter) {
    if (filter == null) return
    val motion = LocalNightMotion.current
    val expanded = filter.expanded
    val action = word(if (expanded) R.string.cancel else hint)
    WaveIconButton(filter::toggle, Modifier.size(48.dp).semantics { contentDescription = action },
        enabled = filter.attached || expanded) {
        if (!motion.decorative) Icon(if (expanded) Icons.Outlined.Close else Icons.Outlined.Search, null)
        else key(filter) {
            // Keep one hit target and one accessibility description throughout the turn.
            val progress = animateFloatAsState(if (expanded) 1f else 0f,
                motion.transition(if (expanded) 205 else 165), label = "playlist search icon")
            Box {
                Icon(Icons.Outlined.Search, null, Modifier.graphicsLayer {
                    alpha = 1f - progress.value
                    rotationZ = 32f * progress.value
                    scaleX = 1f - .2f * progress.value
                    scaleY = scaleX
                })
                Icon(Icons.Outlined.Close, null, Modifier.graphicsLayer {
                    alpha = progress.value
                    rotationZ = -32f * (1f - progress.value)
                    scaleX = .8f + .2f * progress.value
                    scaleY = scaleX
                })
            }
        }
    }
}

/** Details have one hero; a directory can start at zero. Preserve the unfiltered anchor. */
@Composable internal fun playlistScroll(
    filter: PlaylistFilter?, original: LazyListState, firstResult: Int = 1
): LazyListState =
    if (filter?.query.isNullOrBlank()) original else rememberLazyListState(initialFirstVisibleItemIndex = firstResult)

/** Pinned under the toolbar, outside the lazy list, including when the hero is off-screen. */
@Composable internal fun PlaylistSearchField(
    filter: PlaylistFilter, scroll: LazyListState, hint: Int = R.string.qq_filter, firstResult: Int = 1
) = key(filter) {
    DisposableEffect(filter) {
        filter.attach()
        onDispose { filter.detach() }
    }
    NightSearchReveal(filter.expanded, focusOnOpen = true) { focus ->
        val manager = LocalFocusManager.current
        val owner = filter.editor
        val active = filter.expanded
        // Closing clears the logical filter immediately, but the shrinking field should
        // retain its text instead of flashing an empty placeholder for one transition.
        var lastText by remember { mutableStateOf(filter.query) }
        val input = if (active) filter.query else lastText
        if (active) SideEffect { lastText = input }
        OutlinedTextField(input, { next ->
            if (filter.edit(owner, input, next)) scroll.requestScrollToItem(firstResult)
        }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).then(focus),
            singleLine = true, readOnly = !active, shape = waveShape(22.dp),
            placeholder = { Text(word(hint), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = { Icon(Icons.Outlined.Search, null) },
            trailingIcon = {
                NightSearchClear(input.isNotEmpty(), enabled = active) { filter.edit(owner, input, "") }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = {
                if (filter.expanded && filter.editor == owner) manager.clearFocus()
            }))
    }
}

@Composable internal fun PlaylistFilterFrame(
    cover: String, scroll: LazyListState, host: TabArtPage?, filter: PlaylistFilter?,
    tablet: Boolean = LocalTablet.current, hint: Int = R.string.qq_filter, content: @Composable () -> Unit
) {
    PlaylistCoverFrame(cover, scroll, host) {
        Column(Modifier.fillMaxSize().readingPane(tablet)) {
            if (filter != null) PlaylistSearchField(filter, scroll, hint)
            content()
        }
    }
}
