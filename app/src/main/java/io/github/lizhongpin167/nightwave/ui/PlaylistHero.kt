package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.orbit.Thumb
import io.github.lizhongpin167.nightwave.orbit.coverTravel
import io.github.lizhongpin167.nightwave.provider.qq.QqScreen

private val Lilac = Color(0xff6658bd)
private val Periwinkle = Color(0xffa4b7fa)

@Composable internal fun MusicPlaylistSummary.displayName(): String =
    if (dirId == 201) word(R.string.q4_liked) else title

// The same id can be present in the saved library and the search results. A library
// refresh must not replace the artwork we just tapped with an empty or unrelated tile.
internal fun MusicPlaylistSummary.forVisit(library: List<MusicPlaylistSummary>): MusicPlaylistSummary {
    val mine = library.firstOrNull { it.id == id } ?: return this
    val art = artworkUrl?.takeIf { it.isNotBlank() } ?: mine.artworkUrl
    val dir = if (dirId == 201) 201 else mine.dirId
    return if (art == mine.artworkUrl && dir == mine.dirId) mine else mine.copy(artworkUrl = art, dirId = dir)
}

internal val MusicPlaylistSummary.realCover: String
    get() = if (dirId == 201) "" else artworkUrl.orEmpty()

// A returning tile can be composed before its 50dp Coil request hits memory.
// Borrow only an existing detail frame, never start a large decode for the grid.
@Composable private fun heldPlaylistFrame(url: String): android.graphics.Bitmap? {
    if (url.isBlank()) return null
    val frames = LocalCoverHandoff.current ?: return null
    val edge = with(LocalDensity.current) { 248.dp.roundToPx().coerceIn(384, 960) }
    return remember(frames, url, edge) { frames.read(url, edge) }?.takeUnless { it.isRecycled }
}

/** The service supplies its own red thumbnail for 201. Never decode it, even during flight. */
@Composable internal fun PlaylistArtwork(list: MusicPlaylistSummary, edge: Dp, modifier: Modifier) {
    val art = if (list.dirId == 201) LocalQqHub.current?.likedArtwork.orEmpty() else list.realCover
    val held = heldPlaylistFrame(art)
    if (held != null) {
        val tile = if (list.dirId == 201) modifier.testTag("liked-cover") else modifier
        Image(held.asImageBitmap(), displayLabel("封面"), tile.size(edge).clip(artworkShape()),
            contentScale = ContentScale.Fit)
        return
    }
    if (list.dirId != 201) {
        Box(modifier) { Thumb(list.artworkUrl, edge) }
        return
    }
    Box(modifier.size(edge).testTag("liked-cover").clip(artworkShape())
        .background(Brush.linearGradient(listOf(Lilac, Periwinkle))), contentAlignment = Alignment.Center) {
        if (art.isNotBlank()) Cover(art, Modifier.fillMaxSize())
        else Icon(WaveIcons.Album, null, Modifier.size(edge * .48f), tint = Color.White)
    }
}
@Composable internal fun RowScope.PlaylistTitleArt(place: QqPlace?) {
    val list = place?.list ?: return
    val motion = LocalNightMotion.current
    AnimatedVisibility(place.compact,
        enter = expandHorizontally(motion.transition(220)) + fadeIn(motion.transition(200)),
        exit = shrinkHorizontally(motion.transition(190)) + fadeOut(motion.transition(135))) {
        val origin = qqPlaylistKey(place.fromPage, list.id.value)
        // Hold this visit's decoded master across pop. Enlarging a fresh 32dp
        // thumbnail makes a blurry card or placeholder flash before landing.
        val url = if (list.dirId == 201) LocalQqHub.current?.likedArtwork.orEmpty() else list.realCover
        val supplied = LocalPlaylistImage.current
        val master = remember(place.key, url) { supplied?.takeIf { it.url == url } }
        val image = master?.bitmap?.value ?: heldPlaylistFrame(url)
        val page = LocalTabArtwork.current
        val emptySource = remember(page, origin, url) {
            page?.outgoing == true && url.isNotBlank() && image == null
        }
        // Padding belongs to the row, never to the square artwork being recorded.
        Box(Modifier.padding(start = 10.dp, end = 4.dp)) {
            Box(Modifier.size(32.dp).testTag("playlist-title-cover").coverTravel(if (emptySource) null else origin)) {
                when {
                    image != null -> Image(image.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else -> PlaylistArtwork(list, 32.dp, Modifier)
                }
            }
        }
    }
}

/** The wash starts behind the status bar and fades into the existing library surface. */
@Composable internal fun PlaylistAtmosphere(place: QqPlace?, art: PlaylistImage?) {
    if (LocalMiuix.current) return
    val list = place?.list
    val light = MaterialTheme.colorScheme.background.luminance() > .5f
    val tint = when {
        list == null -> null
        list.dirId == 201 -> if (light) Periwinkle else Lilac
        else -> art?.let { rememberCoverAccent(it.bitmap) } ?: Accent
    }
    val alpha = when {
        place == null || list == null -> 0f
        place.compact -> if (light) .15f else .24f
        else -> if (light) .4f else .62f
    }
    // Fade the existing hue, not a simultaneous interpolation to transparent black.
    val motion = LocalNightMotion.current
    val opacity = animateFloatAsState(alpha, motion.transition(NightMotion.PAGE), label = "playlist opacity")
    var lastTint by remember { mutableStateOf<Color?>(null) }
    if (tint != null) SideEffect { lastTint = tint }
    val glow = animateColorAsState(tint ?: lastTint ?: return,
        motion.transition(NightMotion.PAGE), label = "playlist light")
    Box(Modifier.fillMaxSize().drawWithCache {
        val color = glow.value.copy(alpha = opacity.value)
        val brush = Brush.radialGradient(listOf(color, color.copy(alpha = color.alpha * .48f),
            color.copy(alpha = 0f)), center = Offset(size.width * .5f, size.height * .12f),
            radius = maxOf(size.width * .60f, size.height * .64f, 1f))
        onDrawBehind { if (color.alpha > 0f) drawRect(brush) }
    })
}

@Composable internal fun PlaylistHero(
    list: MusicPlaylistSummary, state: QqScreen, scroll: LazyListState,
    query: String, setQuery: (String) -> Unit, matches: Int, retry: () -> Unit, play: () -> Unit
) {
    val host = LocalTabArtwork.current
    val motion = LocalNightMotion.current
    val total = list.trackCount?.takeIf { it > 0 }
    val partial = state.trackError || state.loading
    val checked = state.likes?.takeIf { list.dirId == 201 && it.listId == list.id.value &&
        !state.loading && !state.trackError }?.checkedSongIds?.size
    val count = when {
        query.isNotBlank() -> quantityLabel(R.plurals.song_count, matches)
        checked != null && checked > state.songs.size ->
            language().res.getString(R.string.qq_likes_unavailable, state.songs.size, checked - state.songs.size)
        partial && total != null && state.songs.isEmpty() -> quantityLabel(R.plurals.song_count, total)
        partial && total != null && state.songs.size < total ->
            language().res.getString(R.string.qq_loaded, state.songs.size, total)
        state.loading && state.songs.isEmpty() -> word(R.string.qq_reading)
        state.trackError && state.songs.isEmpty() -> ""
        else -> quantityLabel(R.plurals.song_count, state.songs.size)
    }
    CollectionStage(artwork = { side ->
        val parallax = if (!motion.decorative) Modifier else Modifier.graphicsLayer {
            val travel = if (scroll.firstVisibleItemIndex > 0) 1f else
                (scroll.firstVisibleItemScrollOffset / side.toPx().coerceAtLeast(1f)).coerceIn(0f, 1f)
            translationY = travel * size.height * .12f
            scaleX = 1f - .14f * travel
            scaleY = scaleX
            alpha = 1f - travel * travel
        }
        val cover = if (list.dirId == 201) LocalQqHub.current?.likedArtwork.orEmpty() else list.realCover
        val bitmap = LocalPlaylistImage.current?.takeIf { it.url == cover }?.bitmap
        // Don't replace the in-flight art slot when a higher resolution decode arrives.
        val sharp = remember(host, cover, list.dirId) {
            (list.dirId == 201 && cover.isBlank()) || bitmap?.value?.isRecycled == false
        }
        // An outgoing layer is always recorded, even when staticArt is false.
        // Fall back to the page fade instead of flying an empty loading background.
        val origin = if (host?.outgoing == true && cover.isNotBlank() && !sharp) null
            else qqPlaylistKey(LocalCardParent.current, list.id.value)
        val travel = parallax.coverTravel(origin, staticArt = sharp)
        if (cover.isNotBlank()) ImmersivePlaylistCover(cover, travel.size(side))
        else PlaylistArtwork(list, side, travel)
    }) { split, _ ->
        val align = if (split) TextAlign.Start else TextAlign.Center
        Column(Modifier.fillMaxWidth(),
            horizontalAlignment = if (split) Alignment.Start else Alignment.CenterHorizontally) {
            Column(Modifier.fillMaxWidth().playlistArrival(host, 0),
                horizontalAlignment = if (split) Alignment.Start else Alignment.CenterHorizontally) {
                Text(list.displayName(), fontSize = if (split) 27.sp else 23.sp, lineHeight = if (split) 34.sp else 29.sp,
                    fontWeight = FontWeight.Bold, textAlign = align, maxLines = 3, overflow = TextOverflow.Ellipsis)
                val retryLabel = if (state.trackError && state.songs.isNotEmpty())
                    word(if (list.dirId == 201) R.string.qq_continue else R.string.qq_retry) else null
                PlaylistProgress(count, state.loading, retryLabel, retry, split)
                if (list.dirId != 201) LocalQqHub.current?.ListControls(list)
            }
            if (state.songs.isNotEmpty()) {
                PlaylistHeroActions(play, matches > 0, query, setQuery, Modifier.playlistArrival(host, 1))
            }
        }
    }
}

/** Loading takes precedence over retry, even while the previous error is still visible in the model. */
@Composable internal fun PlaylistProgress(
    count: String, loading: Boolean, retryLabel: String? = null, retry: (() -> Unit)? = null,
    split: Boolean = false
) {
    val canRetry = retry != null && !retryLabel.isNullOrBlank()
    if (count.isBlank() && !loading && !canRetry) return
    Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (count.isNotBlank()) Text(count, Modifier.weight(1f, fill = false), fontSize = 14.sp,
            textAlign = if (split) TextAlign.Start else TextAlign.Center,
            color = LocalContentColor.current.copy(alpha = .8f))
        if (loading) {
            CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp)
        } else if (retry != null && !retryLabel.isNullOrBlank()) {
            // Inline action: keep a full tap target without drawing another glass capsule.
            TextButton(tapped(retry), Modifier.heightIn(min = 48.dp),
                contentPadding = PaddingValues(horizontal = 6.dp)) {
                Text(retryLabel, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Providers own the queue and filter. Clearing the field never triggers a network search. */
@Composable internal fun PlaylistHeroActions(
    play: () -> Unit, enabled: Boolean = true, query: String = "", setQuery: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier, playLabel: String = word(R.string.s_play_all)
) {
    val motion = LocalNightMotion.current
    var search by remember { mutableStateOf(false) }
    val visible = search || query.isNotEmpty()
    val focus = remember { FocusRequester() }
    Column(modifier.widthIn(max = 446.dp).fillMaxWidth().padding(top = 12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val padding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
            val label: @Composable RowScope.() -> Unit = {
                Icon(Icons.Default.PlayArrow, null, Modifier.size(22.dp))
                Spacer(Modifier.width(5.dp))
                Text(playLabel, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            }
            if (isLightGlass()) {
                // WaveTextButton adds 4dp gutters above and below its single glass surface.
                val colors = MaterialTheme.colorScheme
                WaveTextButton(play, Modifier.weight(1f).heightIn(min = 58.dp), enabled = enabled,
                    colors = ButtonDefaults.textButtonColors(containerColor = colors.surface.copy(alpha = .88f),
                        contentColor = colors.onSurface), contentPadding = padding, content = label)
            } else {
                NightButton(play, Modifier.weight(1f).heightIn(min = 50.dp), enabled = enabled,
                    contentPadding = padding, content = label)
            }
            if (setQuery != null) WaveIconButton({
                search = !visible
                if (!search) setQuery("")
            }, Modifier.size(50.dp)) {
                Icon(if (visible) Icons.Outlined.Close else Icons.Outlined.Search,
                    word(if (visible) R.string.cancel else R.string.qq_filter))
            }
        }
        if (setQuery != null) AnimatedVisibility(visible,
            enter = expandVertically(motion.transition(215)) + fadeIn(motion.transition(180)),
            exit = shrinkVertically(motion.transition(175)) + fadeOut(motion.transition(125))) {
            OutlinedTextField(query, setQuery, Modifier.fillMaxWidth().padding(top = 10.dp)
                .focusRequester(focus), singleLine = true, shape = RoundedCornerShape(20.dp),
                placeholder = { Text(word(R.string.qq_filter)) },
                leadingIcon = { Icon(Icons.Outlined.Search, null) })
            LaunchedEffect(search) { if (search) focus.requestFocus() }
        }
    }
}
