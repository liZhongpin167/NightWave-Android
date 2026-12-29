package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** One decode per visible playlist. The player keeps its own image, even while changing tracks. */
internal class PlaylistImage(
    val url: String, val bitmap: State<Bitmap?>, val failed: State<Boolean>? = null
)
internal val LocalPlaylistImage = compositionLocalOf<PlaylistImage?> { null }

@Composable internal fun rememberPlaylistImage(cover: String): PlaylistImage? {
    if (cover.isBlank()) return null
    val edge = with(LocalDensity.current) { 248.dp.roundToPx().coerceIn(384, 960) }
    // On pop the root already provides the parent image. Keep this page's own
    // decoded frame for the outgoing leg instead of starting a fresh request.
    val supplied = LocalPlaylistImage.current
    remember(cover, edge) { supplied?.takeIf { it.url == cover } }?.let { return it }
    // The player's preview has no failure signal. Borrow only real pixels, not
    // an empty State that could otherwise leave the playlist blank indefinitely.
    val preview = LocalArtworkPreview.current?.takeIf { it.first == cover }?.second
        ?.takeIf { it.value?.isRecycled == false }
    val context = LocalContext.current
    return key(cover, context, edge) {
        val failure = if (preview == null) remember { mutableStateOf(false) } else null
        val source = if (preview != null) transitionFrame(cover, edge, preview)
            else rememberMaster(cover, context, edge, failure)
        // Descendants pin this visit's owner across pop. Keep its states alive
        // when a late player preview replaces the playlist request or vice versa.
        val pixels = rememberUpdatedState(source.value)
        val failed = rememberUpdatedState(failure?.value == true)
        remember { PlaylistImage(cover, pixels, failed) }
    }
}

/** Keep the list at the same composition position if a late cover appears or disappears. */
@Composable internal fun PlaylistCoverFrame(
    cover: String, scroll: LazyListState, host: TabArtPage?, content: @Composable () -> Unit
) {
    val art = rememberPlaylistImage(cover)
    CompositionLocalProvider(LocalPlaylistImage provides art) {
        Box(Modifier.fillMaxSize()) {
            if (art != null && !LocalMiuix.current) PlaylistCoverWash(art, scroll, host)
            content()
        }
    }
}

/** A low-resolution extension of the same image, not a second hero or a full-screen blur. */
@Composable private fun PlaylistCoverWash(art: PlaylistImage, scroll: LazyListState, host: TabArtPage?) {
    val motion = LocalNightMotion.current
    val radius = 10
    val edge = 112
    // The route can remount at both ends of the shared flight. Reuse the finished
    // blur on its very first draw; having the sharp bitmap alone is one job too early.
    val blurred = rememberBackdrop(art.bitmap, radius, edge)
    val image = transitionFrame(art.url, edge, blurred, blur = radius).value
    val reveal = animateFloatAsState(if (image != null) 1f else 0f, motion.transition(260),
        label = "playlist backdrop")
    if (image != null) PlaylistWashImage(image, scroll, host, reveal, motion.decorative)
}

// The decoded layer enters composition later than its animation state. Give it an
// independent group so draw modifiers stay stable as artwork loads and is replaced.
@Composable private fun PlaylistWashImage(
    image: Bitmap, scroll: LazyListState, host: TabArtPage?, reveal: State<Float>, move: Boolean
) {
    val strength = when {
        MaterialTheme.colorScheme.background.luminance() > .5f -> .28f
        LocalTablet.current -> .44f
        else -> .57f
    }
    Image(remember(image) { image.asImageBitmap() }, null,
        washLayer(scroll, host, reveal, move, strength), contentScale = ContentScale.Crop)
}

private fun washLayer(
    scroll: LazyListState, host: TabArtPage?, reveal: State<Float>, move: Boolean, strength: Float
): Modifier = Modifier.fillMaxWidth()
        .heightIn(max = 510.dp).fillMaxHeight(.82f)
        .graphicsLayer {
            val distance = if (scroll.firstVisibleItemIndex > 0) 1f else
                (scroll.firstVisibleItemScrollOffset / 254.dp.toPx()).coerceIn(0f, 1f)
            val entering = 1f - (host?.hidden?.value ?: 0f)
            alpha = reveal.value * strength * (1f - distance) * entering
            if (move) {
                scaleX = 1f + .06f * (1f - entering)
                scaleY = scaleX
                translationY = -distance * 22.dp.toPx()
            }
            compositingStrategy = CompositingStrategy.Offscreen
        }.drawWithCache {
            val mask = Brush.verticalGradient(0f to Color.Transparent,
                .13f to Color.Black, .4f to Color.Black, 1f to Color.Transparent)
            onDrawWithContent {
                drawContent()
                drawRect(mask, blendMode = BlendMode.DstIn)
            }
        }

@Composable internal fun ImmersivePlaylistCover(cover: String, modifier: Modifier) {
    val art = rememberPlaylistImage(cover)
    val image = art?.bitmap?.value
    Box(modifier.testTag("playlist-full-cover").background(Accent.copy(alpha = .12f)),
        contentAlignment = Alignment.Center) {
        if (image != null) {
            // Keep every edge of the cover. Only the soft background is cropped.
            Image(remember(image) { image.asImageBitmap() }, displayLabel("封面"),
                Modifier.matchParentSize(), contentScale = ContentScale.Fit)
        } else if (art == null || art.failed?.value == true) {
            Icon(WaveIcons.Album, displayLabel("封面"),
                Modifier.testTag("playlist-cover-fallback").fillMaxSize(.38f), tint = Accent)
        }
    }
}
