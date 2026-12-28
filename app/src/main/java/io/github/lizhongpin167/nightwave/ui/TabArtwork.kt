package io.github.lizhongpin167.nightwave.ui

import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned

// A pager can place a prefetched lazy page before a nested LookaheadScope has
// placed its children. Keep shared artwork in the draw pass only. Each route
// transition owns its endpoints; no per-cover layers remain during normal scrolling.
internal val LocalTabArtwork = compositionLocalOf<TabArtPage?> { null }

internal class TabArtPage(val trip: TabArtTrip, val outgoing: Boolean, val hidden: State<Float>) {
    var root: LayoutCoordinates? = null
}

internal class TabArtSlot(val key: String, val page: TabArtPage, val layer: GraphicsLayer?) {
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

internal class TabArtTrip {
    val slots = mutableStateListOf<TabArtSlot>()
    // Duplicate entries, off-screen sources and text-only links use the normal page transition.
    fun pair(key: String): Pair<TabArtSlot,TabArtSlot>? {
        val a = slots.singleOrNull { it.key == key && it.page.outgoing && it.bounds != null } ?: return null
        val b = slots.singleOrNull { it.key == key && !it.page.outgoing && it.bounds != null } ?: return null
        if (!a.recorded || a.page.hidden.value !in 0.00001f..0.99999f) return null
        val from = a.bounds ?: return null
        val to = b.bounds ?: return null
        if (!compatibleArtFrames(from.width, from.height, to.width, to.height)) return null
        return a to b
    }

    val overlay = Modifier.drawWithContent {
        drawContent()
        for (slot in slots) {
            val layer = slot.layer ?: continue
            val (a,b) = pair(slot.key) ?: continue
            val frame = lerp(a.bounds ?: continue, b.bounds ?: continue, a.page.hidden.value)
            val pixels = layer.size
            if (pixels.width == 0 || pixels.height == 0) continue
            val zoom = minOf(frame.width / pixels.width, frame.height / pixels.height)
            withTransform({
                translate(frame.center.x - pixels.width * zoom / 2f, frame.center.y - pixels.height * zoom / 2f)
                scale(zoom, zoom, Offset.Zero)
            }) { drawLayer(layer) }
        }
    }
}

@Composable
internal fun Modifier.tabArtwork(key: String): Modifier {
    val page = LocalTabArtwork.current ?: return this
    val layer = if (page.outgoing) rememberGraphicsLayer() else null
    val slot = remember(page,key,layer) { TabArtSlot(key,page,layer) }
    DisposableEffect(slot) {
        page.trip.slots.add(slot)
        onDispose { page.trip.slots.remove(slot) }
    }
    return this.onGloballyPositioned { child ->
        val root = page.root
        slot.bounds = if (root != null && root.isAttached && child.isAttached) {
            // Measured in each page's own space, before slide and depth transforms.
            val r = root.localBoundingBoxOf(child, clipBounds = false)
            r.takeIf { !it.isEmpty && it.right > 0f && it.bottom > 0f &&
                it.left < root.size.width && it.top < root.size.height }
        } else null
    }.drawWithContent {
        if (layer != null && size.width >= 1f && size.height >= 1f) {
            // Warm up on the outgoing page even when the target has no bounds yet.
            // Never hide both endpoints until the host can actually draw the layer.
            val visibleHere = page.trip.pair(key) == null
            layer.record { this@drawWithContent.drawContent() }
            if (visibleHere) drawLayer(layer)
            if (!slot.recorded) slot.recorded = true
        } else if (page.trip.pair(key) == null) drawContent()
    }
}
