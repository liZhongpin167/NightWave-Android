package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp

// A recorded thumbnail scales with its corners. Keep the same fraction at both
// endpoints, including the frame where a larger recorded layer takes over.
private val ArtworkCorners = RoundedCornerShape(percent = 10)
internal fun artworkShape() = ArtworkCorners
internal fun artworkRadius(size: Size, density: Density) = ArtworkCorners.topStart.toPx(size, density)

// A pager can place a prefetched lazy page before a nested LookaheadScope has
// placed its children. Keep shared artwork in the draw pass only. Each route
// transition owns its endpoints; no per-cover layers remain during normal scrolling.
internal val LocalTabArtwork = compositionLocalOf<TabArtPage?> { null }

internal class TabArtPage(val trip: TabArtTrip, val outgoing: Boolean, val hidden: State<Float>,
                          val heading: Boolean = false) {
    var root: LayoutCoordinates? = null
    // Only the overlay needs the exact fraction. A tile should not re-record its
    // contents on every frame just to check whether the flight is still active.
    val inFlight by derivedStateOf { hidden.value in 0.00001f..0.99999f }
}

internal class TabArtSlot(
    val key: String, val page: TabArtPage, val layer: GraphicsLayer?, val face: GalleryFace? = null
) {
    var bounds by mutableStateOf<Rect?>(null)
    // Subtree drawing can be deferred until after the parent has drawn. A layer's
    // size alone is not observable. Publish readiness to invalidate the host.
    var recorded by mutableStateOf(false)
}

// A recorded layer already contains the source crop and clip. A portrait and a
// banner should follow their own pages, not morph a clipped circle into an oval.
internal fun compatibleArtFrames(w: Float, h: Float, targetW: Float, targetH: Float): Boolean {
    if (minOf(w, h, targetW, targetH) <= 0f) return false
    val a = w * targetH
    val b = targetW * h
    return minOf(a, b) >= .98f * maxOf(a, b)
}

// The artwork moves throughout the transition, reversing the exact same curve. Never launch
// item animations: a reverse gesture seeks the same timeline, including partially visible rows.
internal fun playlistCoverProgress(progress: Float, returning: Boolean): Float =
    if (returning) 1f - playlistCoverProgress(1f - progress, false)
    else progress.coerceIn(0f, 1f).let { it + .5f * it * (1f - it) }

internal fun playlistArrivalProgress(progress: Float, order: Int): Float =
    motionBand(progress, .44f + order.coerceIn(0, 6) * .055f, .98f)

// Shelf = 1 at the library and 0 at the detail page in either direction.
// Start restoring contrast before bringing the type back over the image.
internal fun galleryShadeAlpha(shelf: Float) = motionBand(shelf, .12f, .95f)
internal fun galleryLabelAlpha(shelf: Float) = motionBand(shelf, .36f, .98f)

private fun DrawScope.drawGalleryFace(face: GalleryFace, frame: Rect, shelf: Float, card: Rect) {
    // Brush.verticalGradient defaults to the DrawScope height, which would be
    // the whole viewport here. Restore the card's own coordinate system first.
    // A returning shelf can still have zero page opacity; its shade doesn't
    // need to wait for the first label recording.
    val pixels = if (face.recorded) face.label.size else null
    val w = pixels?.width?.toFloat() ?: card.width
    val h = pixels?.height?.toFloat() ?: card.height
    if (w <= 0f || h <= 0f) return
    withTransform({
        inset(0f, 0f, size.width - w, size.height - h)
        translate(frame.left, frame.top)
        scale(frame.width / w, frame.height / h, Offset.Zero)
    }) {
        drawRect(face.shade, alpha = galleryShadeAlpha(shelf))
        val opacity = galleryLabelAlpha(shelf)
        if (opacity > 0f && pixels != null) {
            face.label.alpha = opacity
            drawLayer(face.label)
        }
    }
}

internal fun Modifier.playlistArrival(page: TabArtPage?, order: Int): Modifier {
    if (page == null || page.trip.playlistReturn != page.outgoing) return this
    return graphicsLayer {
        // If the user left the header far above the viewport there is no cover to lead
        // the transition. Let the regular page fade carry the rows instead of a blank beat.
        val visible = if (page.trip.hasPair) playlistArrivalProgress(1f - page.hidden.value, order) else 1f
        alpha = visible
        translationY = (1f - visible) * 14.dp.toPx()
    }
}

internal class TabArtTrip(val playlistReturn: Boolean? = null, val focusedKey: String? = null) {
    // A compact cover lives in Scaffold's top bar, not in the inset pager. Record both
    // ends in the same enclosing surface instead of guessing the status bar/rail offsets.
    var surface: LayoutCoordinates? = null
        private set
    val scaffoldOverlay by lazy(LazyThreadSafetyMode.NONE) { Modifier.onPlaced { surface = it }.then(overlay) }
    val slots = mutableStateListOf<TabArtSlot>()
    // Match visible endpoints when their placement changes, not once per tile on
    // every frame. Ambiguous or off-screen pairs keep the ordinary page transition.
    private val endpoints by derivedStateOf {
        slots.filter { it.bounds != null }.groupBy { it.key }.mapNotNull { (key, group) ->
            val a = group.endpoint(true) ?: return@mapNotNull null
            val b = group.endpoint(false) ?: return@mapNotNull null
            val from = a.bounds ?: return@mapNotNull null
            val to = b.bounds ?: return@mapNotNull null
            if (compatibleArtFrames(from.width, from.height, to.width, to.height)) key to (a to b) else null
        }.toMap()
    }
    val hasPair by derivedStateOf { endpoints.keys.any { pair(it) != null } }
    fun carries(face: GalleryFace): Boolean = endpoints.keys.any { key ->
        val (a, b) = pair(key) ?: return@any false
        a.face === face || b.face === face
    }
    fun pair(key: String): Pair<TabArtSlot,TabArtSlot>? {
        val match = endpoints[key] ?: return null
        val a = match.first
        if (!a.recorded || !a.page.inFlight) return null
        return match
    }

    private val coverMask by lazy(LazyThreadSafetyMode.NONE) { Path() }
    val overlay = Modifier.drawWithContent {
        drawContent()
        for (key in endpoints.keys) {
            val (a,b) = pair(key) ?: continue
            // A tiny vector tile magnified to album size looks blurry until the final
            // frame. If the art is deterministic, sample the larger end of the flight.
            // Never substitute a network image: it might still be a placeholder.
            val source = a.layer ?: continue
            val layer = b.layer?.takeIf { b.recorded && it.size.width > source.size.width } ?: source
            val amount = a.page.hidden.value
            val travel = playlistReturn?.let { playlistCoverProgress(amount, it) } ?: amount
            val from = a.bounds ?: continue
            val to = b.bounds ?: continue
            val frame = lerp(from, to, travel)
            val pixels = layer.size
            if (pixels.width == 0 || pixels.height == 0) continue
            val zoom = minOf(frame.width / pixels.width, frame.height / pixels.height)
            val shelf = if (playlistReturn == true) travel else 1f - travel
            // A shelf may clip the parent, outside the recorded layer. Apply the
            // mask in viewport pixels so switching to a sharper layer keeps its shape.
            val mask = coverMask
            mask.reset()
            mask.addRoundRect(RoundRect(frame, CornerRadius(artworkRadius(frame.size, this))))
            clipPath(mask) {
                withTransform({
                    translate(frame.center.x - pixels.width * zoom / 2f, frame.center.y - pixels.height * zoom / 2f)
                    scale(zoom, zoom, Offset.Zero)
                }) { drawLayer(layer) }
                (a.face ?: b.face)?.let {
                    drawGalleryFace(it, frame, shelf, if (playlistReturn == true) to else from)
                }
            }
        }
    }
}

// A lazy list can still have the hero composed just outside its viewport. Prefer
// the visible title thumbnail, but never arbitrarily pick between repeated cards.
internal fun List<TabArtSlot>.endpoint(outgoing: Boolean): TabArtSlot? {
    val side = filter { it.page.outgoing == outgoing }
    return if (side.any { it.page.heading }) side.singleOrNull { it.page.heading } else side.singleOrNull()
}

@Composable
internal fun <T> PageClock<T>.withScaffoldArtwork(
    focusKey: (T) -> String? = { null }, covered: (T, T) -> Boolean
): PageClock<T> {
    val from = pages.currentState
    val to = pages.targetState
    // Predictive back moves both full viewports. Do not start a second flight on release.
    if (!LocalNightMotion.current.decorative || searching || direction.value != 0f || from == to || !covered(from, to)) return this
    val pop = returning
    return remember(this, from, to, pop) { withTrip(TabArtTrip(pop, focusKey(if (pop) from else to))) }
}

@Composable
internal fun Modifier.tabArtwork(key: String, staticArt: Boolean = false): Modifier {
    val page = LocalTabArtwork.current ?: return this
    // A playlist visit already knows the tapped tile. Do not allocate and
    // record a separate layer for every other visible cover on that first frame.
    val focused = page.trip.focusedKey
    if (focused != null && key != focused) return this
    val layer = if (page.outgoing || staticArt) rememberGraphicsLayer() else null
    val face = LocalGalleryFace.current
    val slot = remember(page, key, layer, face) { TabArtSlot(key, page, layer, face) }
    DisposableEffect(slot) {
        page.trip.slots.add(slot)
        onDispose { page.trip.slots.remove(slot) }
    }
    return this.onGloballyPositioned { child ->
        val surface = page.trip.surface
        val root = if (page.heading) surface else page.root
        slot.bounds = if (root != null && root.isAttached && child.isAttached && surface?.isAttached != false) {
            // Reject prefetched and scrolled-off tiles in their own viewport first.
            val r = root.localBoundingBoxOf(child, clipBounds = false)
            r.takeIf { !it.isEmpty && it.right > 0f && it.bottom > 0f &&
                it.left < root.size.width && it.top < root.size.height }?.let {
                surface?.localBoundingBoxOf(child, clipBounds = false) ?: it
            }
        } else null
    }.drawWithContent {
        val match = page.trip.pair(key)
        val visibleHere = match?.first !== slot && match?.second !== slot
        if (layer != null && size.width >= 1f && size.height >= 1f) {
            // Warm up on the outgoing page even when the target has no bounds yet.
            // Never hide both endpoints until the host can actually draw the layer.
            layer.record { this@drawWithContent.drawContent() }
            if (visibleHere) drawLayer(layer)
            if (!slot.recorded) slot.recorded = true
        } else if (visibleHere) drawContent()
    }
}
