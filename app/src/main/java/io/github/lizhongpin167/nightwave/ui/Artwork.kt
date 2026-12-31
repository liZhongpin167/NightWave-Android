package io.github.lizhongpin167.nightwave.ui

import android.content.Context
import android.app.ActivityManager
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import io.github.lizhongpin167.nightwave.orbit.coverTravel
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.compose.AsyncImage
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Precision
import androidx.core.graphics.scale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.Lifecycle

@Composable fun Cover(value: String, modifier: Modifier = Modifier, alignment: Alignment = Alignment.Center,
                      error: Painter? = null) {
    val context = LocalContext.current
    val motion = LocalNightMotion.current.decorative
    val request = remember(value, context, motion) { ImageRequest.Builder(context).data(value.takeIf { it.isNotBlank() }).crossfade(motion).build() }
    AsyncImage(model = request, error = error, fallback = error,
        contentDescription = null, modifier = modifier.background(Color(0xff30364c)),
        alignment = alignment, contentScale = ContentScale.Crop)
}

// One current-track decode for the hero, transition, palette and both backgrounds.
internal val LocalArtworkPreview = compositionLocalOf<Pair<String, State<Bitmap?>>?> { null }

@Composable
internal fun rememberCurrentArtwork(cover: String, tablet: Boolean): State<Bitmap?> {
    val config = LocalConfiguration.current
    val context = LocalContext.current
    val display = (maxOf(config.screenWidthDp, config.screenHeightDp) * LocalDensity.current.density).roundToInt()
    val lowMemory = remember(context) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        am.isLowRamDevice || am.memoryClass <= 192
    }
    return rememberMaster(cover, context, masterEdge(display, tablet, lowMemory), player = true)
}

private fun Bitmap.bounded(edge: Int): Bitmap {
    val (w, h) = artworkSize(width, height, edge)
    return if (width == w && height == h) this else scale(w, h)
}

// A returning LazyColumn can rebuild its hero before the loader publishes even a
// memory hit. Bridge only matching images within the current music UI.
internal class CoverHandoff<T : Any> {
    private class Frame<T>(val value: T)
    // A glass wash must never replace a sharp cover, even at the same size.
    private data class Key(val url: String, val edge: Int, val blur: Int)
    private val frames = mutableMapOf<Key, MutableList<Frame<T>>>()

    fun read(url: String, edge: Int, blur: Int = 0): T? = frames[Key(url, edge, blur)]?.lastOrNull()?.value

    fun hold(url: String, edge: Int, value: T, blur: Int = 0): () -> Unit {
        val key = Key(url, edge, blur)
        val frame = Frame(value)
        val owners = frames.getOrPut(key) { mutableListOf() }
        owners.add(frame)
        // A stale disposal must not remove a newer owner, even for the same bitmap.
        return { if (owners.remove(frame) && owners.isEmpty()) frames.remove(key) }
    }
}

internal val LocalCoverHandoff = staticCompositionLocalOf<CoverHandoff<Bitmap>?> { null }
internal val LocalCoverScope = staticCompositionLocalOf<kotlinx.coroutines.CoroutineScope?> { null }

@Composable
internal fun transitionFrame(
    url: String, edge: Int, decoded: State<Bitmap?>, blur: Int = 0
): State<Bitmap?> {
    val frames = LocalCoverHandoff.current ?: return decoded
    val scope = LocalCoverScope.current ?: return decoded
    if (url.isBlank()) return decoded
    val ready = decoded.value?.takeUnless { it.isRecycled }
        ?: frames.read(url, edge, blur)?.takeUnless { it.isRecycled }
    DisposableEffect(frames, url, edge, blur, ready) {
        val release = ready?.let { frames.hold(url, edge, it, blur) }
        onDispose {
            // The scope belongs to the host, not the page being removed.
            if (release != null) scope.launch { delay(750); release() }
        }
    }
    return key(url, edge, blur) { rememberUpdatedState(ready) }
}

@Composable
internal fun rememberMaster(
    cover: String, context: Context, edge: Int, failed: MutableState<Boolean>? = null, player: Boolean = false
): State<Bitmap?> = key(cover, context, edge, player) {
    val decoded = produceState<Bitmap?>(null) {
        if (cover.isBlank()) return@produceState
        val upgrade = when {
            player -> playerArtworkUpgrade(cover, edge)
            edge <= 96 -> null
            else -> artworkUpgrade(cover)
        }
        for (url in upgrade?.alternatives.orEmpty() + cover) {
            val request = ImageRequest.Builder(context).data(url).size(edge)
                .scale(coil.size.Scale.FIT).precision(Precision.INEXACT).allowHardware(false)
                .setParameter("nightwave:art", "master-$edge").build()
            val result = context.imageLoader.execute(request) as? SuccessResult ?: continue
            val bitmap = withContext(Dispatchers.Default) { result.drawable.toBitmap().bounded(edge) }
            if (url == cover || upgrade?.improves(bitmap.width, bitmap.height) == true) {
                value = bitmap
                return@produceState
            }
        }
        failed?.value = true
    }
    transitionFrame(cover, edge, decoded)
}

@Composable
internal fun rememberPlayerArt(cover: String?): Painter {
    if (cover.isNullOrBlank()) return remember { ColorPainter(Color.Transparent) }
    val shared = LocalArtworkPreview.current
    val image = if (shared?.first == cover) shared.second.value
        else rememberMaster(cover, LocalContext.current, 1080).value
    return remember(image) {
        if (image == null) ColorPainter(Color.Transparent) else BitmapPainter(image.asImageBitmap(), filterQuality = FilterQuality.High)
    }
}

// Source-independent portraits use the same image loader and motion settings as local artwork.
@Composable internal fun ArtistPortrait(image: String?, modifier: Modifier) {
    Cover(image.orEmpty(), modifier.clip(CircleShape))
}

@Composable internal fun ArtistHero(name: String, image: String?, origin: String? = null) {
    if (image.isNullOrBlank()) {
        Text(name, Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
            fontSize = 26.sp, fontWeight = FontWeight.Bold)
        return
    }
    Box(Modifier.fillMaxWidth().heightIn(max = 360.dp).aspectRatio(1.24f)) {
        // Fade only the top edge into the same sky as the status bar and title.
        Image(rememberPlayerArt(image), null, Modifier.matchParentSize().coverTravel(origin, shape = RectangleShape).graphicsLayer {
            compositingStrategy=androidx.compose.ui.graphics.CompositingStrategy.Offscreen
        }.drawWithCache {
            val mask=Brush.verticalGradient(0f to Color.Transparent, .22f to Color.Black)
            onDrawWithContent {
                drawContent()
                drawRect(mask,blendMode=androidx.compose.ui.graphics.BlendMode.DstIn)
            }
        }, alignment = BiasAlignment(0f, -.38f), contentScale = ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(
            0f to Color.Transparent, .45f to Color.Transparent, 1f to Color.Black.copy(alpha = .84f))))
        Text(name, Modifier.align(Alignment.BottomStart).padding(horizontal = 20.dp, vertical = 18.dp),
            color = Color.White, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

// Detail header tint only. It never supplies a screen-sized bitmap.
@Composable internal fun rememberSeed(cover: String): State<Bitmap?> = key(cover) {
    val context = LocalContext.current
    val shared = LocalArtworkPreview.current
    if (shared?.first == cover) shared.second else produceState<Bitmap?>(null, context) {
        if (cover.isBlank()) return@produceState
        val request = ImageRequest.Builder(context).data(cover).size(96).allowHardware(false).build()
        val result = context.imageLoader.execute(request) as? SuccessResult ?: return@produceState
        value = withContext(Dispatchers.Default) { result.drawable.toBitmap() }
    }
}

internal fun blurRadius(blur: Float) = if (blur < 1) 0 else (blur / 3).toInt().coerceIn(1, 8)

// Limit concurrent scratch buffers on large tablets. Cancellation releases the slot on track changes.
private val blurSlot = Mutex()

@Composable internal fun rememberBackdrop(
    seed: State<Bitmap?>, radius: Int, edge: Int, physicalRadius: Boolean = false
): State<Bitmap?> = key(seed.value) {
    val image = seed.value
    produceState<Bitmap?>(null, radius, edge, physicalRadius) {
        if (image == null) return@produceState
        value = withContext(Dispatchers.Default) {
            if (radius == 0) return@withContext image.bounded(edge)
            blurSlot.withLock {
                val bitmap = image.bounded(edge)
                val w = bitmap.width
                val h = bitmap.height
                val job = currentCoroutineContext()
                job.ensureActive()
                val pixels = IntArray(w * h)
                bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
                val amount = if (physicalRadius) radius else effectiveRadius(radius, maxOf(w, h))
                blurPixels(pixels, w, h, amount) { job.ensureActive() }
                job.ensureActive()
                Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
            }
        }
    }
}

private fun coverFallback() = Brush.linearGradient(listOf(Color(0xff242849), Color(0xff4b3348), Color(0xff142732)))
private fun coverShade(brightness: Float) = Brush.verticalGradient(listOf(
    Color(0xff121526).copy(alpha = .22f + (1 - brightness) * .28f), Color(0xff10131e).copy(alpha = .52f)))
internal fun libraryShade() = Brush.verticalGradient(listOf(Color(0x80060a16), Color(0x22060912), Color(0x53060a16)))

@Composable fun FlowBackground(
    cover: String,
    blur: Float,
    brightness: Float,
    modifier: Modifier = Modifier,
    motion: Boolean = false,
    prepared: State<Bitmap?>? = null,
    library: Boolean = false
) {
    val tablet = LocalTablet.current
    val shared = LocalArtworkPreview.current
    val source = prepared ?: shared?.takeIf { it.first == cover }?.second ?: rememberCurrentArtwork(cover, tablet)
    // Render the player at the master resolution. The glass lens uses the same
    // source, never a thumbnail, the navigation wash or the library blur.
    val px = playerBlurPixels(blur)
    val hardware = android.os.Build.VERSION.SDK_INT >= 31 &&
        androidx.compose.ui.platform.LocalView.current.isHardwareAccelerated
    val effect = remember(px, hardware, library) {
        if (!library && hardware && px > 0f) BlurEffect(px, px, TileMode.Clamp) else null
    }
    val artwork = if (library || hardware || px == 0f) source.value else {
        // Older devices retain the cancellable software path, without the old
        // second size cut. The bounded master already accounts for low RAM.
        val image = source.value
        val edge = maxOf(image?.width ?: 1, image?.height ?: 1)
        val config = LocalConfiguration.current
        val screen = maxOf(config.screenWidthDp, config.screenHeightDp) * LocalDensity.current.density
        rememberBackdrop(source, softwarePlayerRadius(px, edge, screen), edge, physicalRadius = true).value
    }
    val glass = LocalFlowGlass.current
    val timing = LocalNightMotion.current
    val ready = artwork != null
    // A URI is not proof of an image. Missing files, offline artwork and the
    // first empty library all keep the same sky until a decode actually succeeds.
    val opacity = animateFloatAsState(if (ready) 1f else 0f,
        timing.travel(if (ready) 360 else 0), label="art over stars")
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    // Pause cancels the clock, not the position or the destination. A fresh
    // infinite transition would reset to the left edge on every pause/resume.
    val drift = remember { Animatable(0f) }
    val plate = LocalPlayerLens.current
    if (!library && plate != null) SideEffect {
        plate.image = artwork
        plate.drift = drift.asState()
    }
    val active = motion && timing.decorative && ready && lifecycle.isAtLeast(Lifecycle.State.STARTED)
    if (active) LaunchedEffect(drift) {
        while (true) {
            val end = when (drift.value) {
                0f -> 1f
                1f -> 0f
                else -> drift.targetValue
            }
            val remaining = (18000f * kotlin.math.abs(end - drift.value)).roundToInt()
            drift.animateTo(end, tween(remaining.coerceAtLeast(1), easing = LinearEasing))
            // Yield even if the system animator duration scale just became zero.
            withFrameNanos { }
        }
    }
    val imageModifier = Modifier.fillMaxSize().graphicsLayer {
        renderEffect = effect
        scaleX = 1.04f
        scaleY = 1.04f
        translationX = (drift.value - .5f) * size.width * .015f
    }
    val showSky by remember(ready) { derivedStateOf { !ready || opacity.value < 1f } }
    Box(modifier) {
        if (glass && showSky) NightSky(Modifier.matchParentSize())
        if (!glass) Spacer(Modifier.matchParentSize().background(coverFallback()))
        if (!library && glass && cover.isNotBlank()) {
            TideBackdrop(cover, artwork, imageModifier, timing)
            Spacer(Modifier.matchParentSize().background(coverShade(brightness)))
        } else if (artwork != null) {
            val layer = if (glass && showSky) Modifier.graphicsLayer { alpha=opacity.value } else Modifier
            Box(Modifier.matchParentSize().then(layer)) {
                Image(remember(artwork) { artwork.asImageBitmap() }, null, imageModifier, contentScale = ContentScale.Crop,
                    filterQuality = if (library) FilterQuality.Low else FilterQuality.High)
                Spacer(Modifier.matchParentSize().background(coverShade(brightness)))
                if (library) Spacer(Modifier.matchParentSize().background(libraryShade()))
            }
        }
    }
}

/** Extract a representative chromatic color from a small decode, away from the draw path. */
@Composable
internal fun rememberCoverAccent(seed: State<Bitmap?>): Color? = rememberCoverTones(seed)?.accent

@Composable
internal fun rememberCoverTones(seed: State<Bitmap?>): CoverTones? = key(seed.value) {
    val image = seed.value
    val tones by produceState<CoverTones?>(null) {
        if (image == null) return@produceState
        value = withContext(Dispatchers.Default) {
            val bitmap = image.scale(48, 48)
            val pixels = IntArray(48 * 48)
            bitmap.getPixels(pixels, 0, 48, 0, 0, 48, 48)
            val counts = FloatArray(12)
            val hues = FloatArray(3)
            var visible = 0
            for (pixel in pixels) {
                if (android.graphics.Color.alpha(pixel) < 192) continue
                visible++
                android.graphics.Color.colorToHSV(pixel, hues)
                if (hues[1] < .20f || hues[2] < .20f) continue
                val bin = (hues[0] / 30).toInt().coerceIn(0, 11)
                counts[bin] += hues[1] * (.45f + .55f * hues[2])
            }
            coverTones(counts, visible)
        }
    }
    tones
}
