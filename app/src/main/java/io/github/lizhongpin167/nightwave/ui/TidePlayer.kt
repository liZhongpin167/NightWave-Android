package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.*
import android.graphics.Bitmap
import kotlinx.coroutines.delay
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import coil.compose.AsyncImagePainter

/** The mini bar is measured in root pixels, never guessed from the display size.
 * Clip the destination only. Artwork and labels already travel in the host overlay. */
internal class TideWindow(private val progress: State<Float>) {
    private val headerReveal = .78f
    // The two header rows share space, never pixels. The browser leaves first;
    // only reveal the player controls after the expanding mask has cleared them.
    val browserHeader = Modifier.graphicsLayer {
        val departing = motionBand(progress.value, 0f, .58f)
        translationY = -42.dp.toPx() * departing
        alpha = 1f - departing
    }
    val playerHeader = Modifier.graphicsLayer {
        val arriving = motionBand(progress.value, headerReveal, 1f)
        translationY = 18.dp.toPx() * (1f - arriving)
        alpha = arriving
    }
    private var mini by mutableStateOf<Rect?>(null)
    private var origin by mutableStateOf(Offset.Zero)
    val anchor = Modifier.onGloballyPositioned {
        if (!it.size.toSize().isEmpty()) mini = Rect(it.positionInRoot(), it.size.toSize())
    }
    val mask = Modifier.onGloballyPositioned { origin = it.positionInRoot() }.drawWithCache {
        val end = Rect(Offset.Zero, size)
        val path = Path()
        val radius = 24.dp.toPx()
        onDrawWithContent {
            val t = (progress.value / headerReveal).coerceIn(0f, 1f)
            val start = mini?.translate(-origin)
            if (start == null || t >= 1f || !start.overlaps(end)) drawContent()
            else if (t > 0f) {
                val lift = 6.dp.toPx() * 4f * t * (1f - t)
                val frame = lerp(start, end, t).translate(Offset(0f, -lift))
                val corner = minOf(radius, start.minDimension / 2f) * (1f - t)
                path.reset()
                path.addRoundRect(RoundRect(frame, CornerRadius(corner)))
                clipPath(path) { this@onDrawWithContent.drawContent() }
            }
        }
    }
}

/** Keep at most two prepared artwork bitmaps. Do not rerun blur per frame.
 * There is no persistent queue: a new cover cancels the old effect. */
@Composable
internal fun TideBackdrop(source: String, bitmap: Bitmap?, modifier: Modifier, timing: NightMotion) {
    var current by remember { mutableStateOf(bitmap) }
    var shown by remember { mutableStateOf(source.takeIf { bitmap != null }) }
    var under by remember { mutableStateOf<Bitmap?>(null) }
    val opacity = remember { Animatable(1f) }
    LaunchedEffect(source, bitmap, timing) {
        under = null
        if (bitmap == null) {
            // Do not leave stale art behind a failed request.
            if (source.isNotBlank() && timing.decorative && current != null) delay(450)
            current = null
            shown = null
        } else {
            val previous = current
            val fade = previous != null && source != shown && timing.decorative
            shown = source
            current = bitmap
            if (fade) {
                under = previous
                opacity.snapTo(0f)
                opacity.animateTo(1f, timing.transition(NightMotion.AMBIENT))
                under = null
            }
        }
    }
    under?.let { Image(remember(it) { it.asImageBitmap() }, null, modifier, contentScale = ContentScale.Crop,
        filterQuality = androidx.compose.ui.graphics.FilterQuality.High) }
    current?.let { image ->
        Image(remember(image) { image.asImageBitmap() }, null,
            modifier.graphicsLayer { alpha = if (under != null) opacity.value else 1f },
            contentScale = ContentScale.Crop, filterQuality = androidx.compose.ui.graphics.FilterQuality.High)
    }
}

/** Retain only one decoded predecessor, never a previous request or a previous account's loader.
 * A thumbnail -> high resolution replacement for the same URL is not another track change. */
@Composable
internal fun TideSleeve(art: Painter, source: String?, modifier: Modifier, travelling: Boolean) {
    val timing = LocalNightMotion.current
    val surface = modifier.clipToBounds().background(Color(0xff30364c))
    if (source.isNullOrBlank() || !timing.decorative) {
        Image(art, null, surface, contentScale = ContentScale.Crop)
        return
    }
    val decoded = when (art) {
        is AsyncImagePainter -> (art.state as? AsyncImagePainter.State.Success)?.painter
        is ColorPainter -> null
        else -> art
    }
    var lastSource by remember { mutableStateOf<String?>(null) }
    var last by remember { mutableStateOf<Painter?>(null) }
    var previous by remember { mutableStateOf<Painter?>(null) }
    val amount = remember { Animatable(1f) }
    val ready = decoded != null
    SideEffect {
        if (ready && source == lastSource) last = decoded
    }
    // Read the latest painter when a new source finishes loading, not when the request starts.
    val failed = art is AsyncImagePainter && art.state is AsyncImagePainter.State.Error
    LaunchedEffect(source, ready, travelling, failed) {
        previous = null
        if (!ready) {
            // A newly requested full-size bitmap commonly arrives a few frames later.
            // Match TideBackdrop's grace period; never keep stale art after a failed load.
            if (!failed && !travelling && last != null) delay(450)
            last = null
            lastSource = null
            return@LaunchedEffect
        }
        val old = last
        val changed = source != lastSource && old != null && !travelling
        lastSource = source
        last = decoded
        if (changed) {
            amount.snapTo(0f)
            previous = old
            amount.animateTo(1f, timing.travel(NightMotion.COVER))
            previous = null
        }
    }
    Box(surface) {
        val from = previous ?: last.takeIf { (!ready || source != lastSource) && !failed && !travelling }
        if (from != null) Image(from, null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
        // Keep the live painter attached so Coil can start and finish loading.
        Image(art, null, Modifier.matchParentSize().graphicsLayer {
            val t = when {
                previous != null && !travelling -> amount.value
                from != null -> 0f
                else -> 1f
            }
            alpha = t
            scaleX = 1f + .04f * (1f - t)
            scaleY = scaleX
        }, contentScale = ContentScale.Crop)
    }
}
