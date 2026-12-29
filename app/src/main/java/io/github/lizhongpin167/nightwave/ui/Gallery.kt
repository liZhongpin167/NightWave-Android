package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs

// Measure the pane, not the screen: a rail, split screen or fold changes the usable width.
// Show the next sleeve on phones and full neighbours on wider displays.
internal fun galleryWidth(available: Float, count: Int, short: Boolean): Float {
    if (count <= 0 || available <= 0f) return 0f
    val cap = if (short) 224f else 336f
    val columns = ((available + 12f) / 278f).toInt().coerceIn(1, count)
    val gap = (columns - 1) * 12f
    val peek = if (count > columns) minOf(available * .13f, 48f) else 0f
    return minOf(cap, (available - gap - peek) / columns)
}

// Owned by the tab above the animated route, not the disposable column item.
internal val LocalGalleryScroll = compositionLocalOf<LazyListState?> { null }

@Composable internal fun GalleryShelf(
    count: Int,
    itemKey: (Int) -> String,
    content: @Composable (Int) -> Unit
) {
    if (count <= 0) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = galleryWidth(maxWidth.value, count, LocalShortWindow.current).dp
        val state = LocalGalleryScroll.current ?: rememberLazyListState()
        val singlePane = count > 1 && width * 2 > maxWidth
        val tail = if (singlePane) maxWidth - width else 0.dp
        val gap = if (singlePane) 8.dp else 12.dp
        val depth = LocalNightMotion.current.decorative && width * count + gap * (count - 1) > maxWidth
        val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
        LazyRow(
            Modifier.fillMaxWidth(), state = state,
            contentPadding = PaddingValues(end = tail),
            horizontalArrangement = Arrangement.spacedBy(gap),
            flingBehavior = rememberSnapFlingBehavior(state,
                snapPosition = SnapPosition.Start)
        ) {
            items(count, key = itemKey) { index ->
                // Read the actual item position in the layer, not composition. No tween
                // trails a reversing finger, and the hit target travels with the cover.
                val motion = if (!depth) Modifier else Modifier.graphicsLayer {
                    val layout = state.layoutInfo
                    val item = layout.visibleItemsInfo.firstOrNull { it.index == index }
                    val center = if (singlePane) size.width * .5f else
                        (layout.viewportStartOffset + layout.viewportEndOffset) * .5f
                    val span = maxOf(size.width + gap.toPx(), layout.viewportSize.width * .5f, 1f)
                    val offset = if (item == null) 0f else
                        ((item.offset + item.size * .5f - center) / span).coerceIn(-1f, 1f)
                    val t = abs(offset)
                    val falloff = t * t * (3f - 2f * t)
                    val shrink = falloff * if (singlePane) .10f else .055f
                    scaleX = 1f - shrink
                    scaleY = scaleX
                    translationX = -direction * offset * size.width * shrink * .5f
                    translationY = size.height * shrink * .25f
                    alpha = 1f - .10f * falloff
                }
                Box(Modifier.width(width).then(motion)) { content(index) }
            }
        }
    }
}

// Song columns share the page's start edge. Only artwork carousels center and scale their cards.
@Composable internal fun HomeSongShelf(
    count: Int, itemKey: ((Int) -> String)? = null, content: @Composable (Int) -> Unit
) {
    if (count <= 0) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val visible = homeTrackColumns(maxWidth, LocalDensity.current.fontScale).coerceAtMost(count)
        val gap = 12.dp
        val peek = if (count > visible) minOf(maxWidth * .13f, 48.dp) else 0.dp
        val width = ((maxWidth - gap * (visible - 1) - peek) / visible).coerceAtLeast(1.dp)
        val state = rememberLazyListState()
        LazyRow(
            Modifier.fillMaxWidth(), state = state, horizontalArrangement = Arrangement.spacedBy(gap),
            flingBehavior = rememberSnapFlingBehavior(state, snapPosition = SnapPosition.Start)
        ) {
            items(count, key = itemKey) { column ->
                Box(Modifier.width(width)) { content(column) }
            }
        }
    }
}

// A record sleeve for collections without artwork. Never borrow the playing track's image.
@Composable internal fun RecordSleeve(base: Modifier) {
    Canvas(base.fillMaxSize().background(Brush.linearGradient(
        listOf(Color(0xff7067bd), Color(0xff2c4679), Color(0xff408b99))))) {
        val radius = size.minDimension
        val origin = Offset(size.width * .76f, size.height * .36f)
        repeat(8) { i ->
            drawCircle(Color.White.copy(alpha = .12f), radius * (.25f + .055f * i), origin,
                style = Stroke((radius * .006f).coerceAtLeast(1f)))
        }
        drawCircle(Color.White.copy(alpha = .22f), radius * .18f, origin)
        drawCircle(Color.White.copy(alpha = .80f), radius * .026f, origin)
    }
}

// Keep the actual localized label (including its line breaks and badge) above the
// moving artwork. Only the matched card records it, never the whole scrolling shelf.
internal class GalleryFace(trip: TabArtTrip, val shade: Brush, val label: GraphicsLayer) {
    val lifted by derivedStateOf { trip.carries(this) }
    var recorded by mutableStateOf(false)
}

internal val LocalGalleryFace = compositionLocalOf<GalleryFace?> { null }

private fun Modifier.galleryCaption(face: GalleryFace?, shade: Brush): Modifier {
    if (face == null) return background(shade)
    return drawWithContent {
        if (face.lifted && size.minDimension > 0f) {
            face.label.record { this@drawWithContent.drawContent() }
            if (!face.recorded) face.recorded = true
        } else {
            drawRect(shade)
            drawContent()
        }
    }
}

@Composable internal fun GalleryCover(
    title: String, detail: String, liked: Boolean,
    artwork: @Composable (Modifier) -> Unit, open: () -> Unit
) {
    val shape = artworkShape()
    val shade = remember { Brush.verticalGradient(
        0f to Color.Transparent, .32f to Color.Transparent, .76f to Color(0x99090c17), 1f to Color(0xed090c17)) }
    val page = LocalTabArtwork.current
    val face = if (page != null && page.trip.playlistReturn == !page.outgoing) {
        val label = rememberGraphicsLayer()
        remember(page, label, shade) { GalleryFace(page.trip, shade, label) }
    } else null
    // Clip the moving content too, so pressing a card never reveals a square sleeve.
    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(shape).waveClick(onClick = open).clip(shape)) {
        CompositionLocalProvider(LocalGalleryFace provides face) { artwork(Modifier.fillMaxSize()) }
        GalleryCaption(title, detail, liked, Modifier.matchParentSize().galleryCaption(face, shade))
    }
}

@Composable private fun GalleryCaption(title: String, detail: String, liked: Boolean, modifier: Modifier) {
    Box(modifier) {
        if (liked) Icon(WaveIcons.Favorite, null, Modifier.align(Alignment.TopStart)
            .padding(14.dp).background(Color.Black.copy(alpha = .37f), CircleShape)
            .padding(9.dp).size(18.dp), tint = Color.White)
        Row(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(18.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(title, fontWeight = FontWeight.Bold, color = Color.White, fontSize = 23.sp,
                    lineHeight = 29.sp, overflow = TextOverflow.Ellipsis, maxLines = 2)
                if (detail.isNotBlank()) Text(detail, Modifier.padding(top = 3.dp),
                    color = Color.White.copy(alpha = .9f), fontSize = 14.sp,
                    lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null,
                Modifier.background(Color.White.copy(alpha = .21f), CircleShape).padding(7.dp).size(24.dp),
                tint = Color.White)
        }
    }
}

/** Preserve row order within a column, so changing window size doesn't change the list order. */
@Composable internal fun <T> GalleryStrip(
    entries: List<T>, space: Dp, scale: Float,
    keyOf: (T) -> String, content: @Composable (T) -> Unit
) {
    val gap = 10.dp
    val target = if (space >= 540.dp) homeListSide(space, scale) else 146.dp * scale.coerceAtLeast(1f)
    val visible = ((space + gap) / (target + gap)).toInt().coerceIn(1, 6)
    val rows = if (entries.size <= visible) 1 else 2
    val columns = (entries.size + rows - 1) / rows
    val peek = if (columns > visible) 24.dp else 0.dp
    val width = ((space - peek + gap) / visible.coerceAtMost(columns.coerceAtLeast(1)) - gap).coerceIn(1.dp, 280.dp)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(gap)) {
        items(columns, key = { keyOf(entries[it * rows]) }) { column ->
            Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(gap)) {
                repeat(rows) { row ->
                    entries.getOrNull(column * rows + row)?.let { content(it) }
                }
            }
        }
    }
}

@Composable internal fun GalleryShortcut(
    title: String, modifier: Modifier, artwork: @Composable (Modifier) -> Unit, open: () -> Unit
) {
    val shape = waveShape(16.dp)
    Row(modifier.heightIn(min = 64.dp).clip(shape).glassPanel(shape, MaterialTheme.colorScheme.surface)
        .waveClick(onClick = open).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(50.dp).clip(artworkShape())) { artwork(Modifier.fillMaxSize()) }
        Text(title, Modifier.weight(1f).padding(start = 9.dp, end = 4.dp), fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp, lineHeight = 18.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

// Use the same row order and gutters for all providers; the last row never stretches a lone tile.
@Composable internal fun HomeTiles(count: Int, columns: Int, tile: @Composable (Int, Modifier) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        for (start in 0 until count step columns) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(columns) { offset ->
                    val cell = Modifier.weight(1f)
                    if (start + offset < count) tile(start + offset, cell) else Spacer(cell)
                }
            }
        }
    }
}
