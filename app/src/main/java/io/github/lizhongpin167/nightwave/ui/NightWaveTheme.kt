package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.unit.IntSize
import kotlin.math.ceil
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.font.*
import androidx.core.view.WindowCompat
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Appearance
import io.github.lizhongpin167.nightwave.data.Track

internal val LocalSeekAccent = compositionLocalOf<Color?> { null }

private val Appearance.lightBars get() = theme == "mono_light" || uiStyle == "miuix" && theme == "flow"
internal val Appearance.flowGlass get() = uiStyle == "glass" && theme == "flow"

internal fun previewColors(appearance: Appearance, accent: Color?): ColorScheme {
    val base = nightColors(appearance)
    return if (appearance.flowGlass) base.withCover(accent ?: Color(0xff9d94dd), appearance.accentIndex) else base
}

/** Sources supply artwork, not their own palette, motion, or navigation material. */
@Composable internal fun NightWaveTheme(
    appearance: Appearance, art: String,
    content: @Composable (accent: Color?, master: State<Bitmap?>, libraryBlur: State<Bitmap?>) -> Unit
) {
    val flow = appearance.flowGlass
    val tablet = rememberTabletDisplay()
    val seed = rememberCurrentArtwork(art, tablet)
    val tones = rememberCoverTones(seed)
    val accent = tones?.accent
    val libraryRadius = blurRadius(appearance.homeBlur)
    val libraryBlur = if (flow && appearance.artOpacity > 0f)
        rememberBackdrop(seed, libraryRadius, backdropEdge(tablet, libraryRadius, true)) else seed
    val view = androidx.compose.ui.platform.LocalView.current
    val window = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window ?: LocalActivity.current?.window
    val light = appearance.lightBars
    LaunchedEffect(window, light) {
        if (window != null) WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = light
            isAppearanceLightNavigationBars = light
        }
    }

    val timing = rememberNightMotion(appearance.motion, appearance.lightMotion)
    val reveal = remember { Reveal() }
    val target = remember(appearance, accent) { previewColors(appearance, accent) }
    val motion = timing.transition<Color>(if (reveal.old != null) 0 else 850)
    val colors = target.copy(
        primary = animateColorAsState(target.primary, motion, label = "accent").value,
        surface = animateColorAsState(target.surface, motion, label = "glass tint").value,
        background = animateColorAsState(target.background, motion, label = "page background").value,
        onBackground = animateColorAsState(target.onBackground, motion, label = "page text").value
    )
    MaterialTheme(colorScheme = colors, typography = waveTypography()) {
        CompositionLocalProvider(
            LocalSheetFrost provides remember { mutableIntStateOf(0) },
            LocalTouchEnabled provides appearance.touchFeedback,
            LocalMiuix provides (appearance.uiStyle == "miuix"),
            LocalTablet provides tablet,
            LocalArtworkPreview provides remember(art, seed) { art to seed },
            LocalFlowGlass provides flow,
            LocalDockLight provides rememberDockLight(art, tones, appearance.dockIntensity(), timing),
            // Use the target, not every intermediate frame of the theme transition.
            // The seek bar caches its plume and core by color.
            LocalSeekAccent provides (accent?.takeIf { appearance.coverSeekColor } ?: target.primary),
            LocalNightMotion provides timing,
            LocalPredictiveBack provides (appearance.predictiveBack && Build.VERSION.SDK_INT >= 34),
            LocalReveal provides reveal,
            LocalContentColor provides colors.onBackground,
            LocalTouch provides rememberTouchFeedback(appearance.touchFeedback)
        ) {
            Box(Modifier.fillMaxSize().background(colors.background)) {
                content(accent, seed, libraryBlur)
                RevealOverlay()
            }
        }
    }
}

// The lens samples artwork for its tint/refraction. Text scrolling beneath the dock
// is a different input: it must be blurred before the controls are composited.
internal class DockMasks {
    var previewDp by mutableStateOf<Float?>(null)
    val panes = mutableStateMapOf<Any, Pair<Rect, Shape>>()
}
internal val LocalDockMasks = compositionLocalOf<DockMasks?> { null }

@Composable internal fun Modifier.dockMask(shape: Shape): Modifier {
    val masks = LocalDockMasks.current ?: return this
    val token = remember { Any() }
    DisposableEffect(masks, token) {
        onDispose { masks.panes.remove(token) }
    }
    return onGloballyPositioned {
        masks.panes[token] = Rect(it.positionInWindow(), it.size.toSize()) to shape
    }
}

// Record the page once as drawing commands. Only the lower strip gets an offscreen
// blur, shared by both panes. Never capture the dock itself, the player or a dialog.
@Composable internal fun Modifier.frostBehindDock(masks: DockMasks?, blurDp: Float): Modifier {
    if (masks == null || Build.VERSION.SDK_INT < 31) return this
    val page = rememberGraphicsLayer()
    val strip = rememberGraphicsLayer()
    val motion = LocalNightMotion.current
    val light = motion.light
    val optics = if (Build.VERSION.SDK_INT >= 33 && motion.decorative)
        remember { runCatching { DockOptics() }.getOrNull() } else null
    var origin by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { origin = it.positionInWindow() }.drawWithCache {
        val strength = (masks.previewDp ?: blurDp).coerceIn(0f, 32f)
        if (strength == 0f && !motion.decorative) return@drawWithCache onDrawWithContent { drawContent() }
        val sample = when {
            strength == 0f -> 1f
            light || strength >= 16f -> .25f
            else -> .5f
        }
        val contours = mutableListOf<Pair<Rect, Path>>()
        val mask = Path()
        var first = size.height
        for ((bounds, shape) in masks.panes.values) {
            if (bounds.isEmpty) continue
            val offset = bounds.topLeft - origin
            first = minOf(first, offset.y)
            val contour = Path().apply {
                addOutline(shape.createOutline(bounds.size, layoutDirection, this@drawWithCache))
            }
            contour.translate(offset)
            mask.addPath(contour)
            contours += Rect(offset, bounds.size) to contour
        }
        if (first >= size.height || size.width < 1f || size.height < 1f) {
            return@drawWithCache onDrawWithContent { drawContent() }
        }
        val px = strength.dp.toPx()
        val top = (first - px * 2f).coerceAtLeast(0f)
        val stripSize = IntSize(ceil(size.width * sample).toInt().coerceAtLeast(1),
            ceil((size.height - top) * sample).toInt().coerceAtLeast(1))
        val radius = if (px == 0f) 0f else (px * sample).coerceAtLeast(.5f)
        val effect = if (Build.VERSION.SDK_INT >= 33 && optics != null && contours.size <= 2) {
            val panes = contours.map { (box, _) ->
                Rect(box.left * sample, (box.top - top) * sample, box.right * sample, (box.bottom - top) * sample)
            }
            runCatching { optics.effect(panes, radius) }.getOrNull()
        } else null
        strip.renderEffect = effect ?: if (radius > 0f) BlurEffect(radius, radius, TileMode.Clamp) else null
        strip.clip = true
        onDrawWithContent {
            page.record { this@onDrawWithContent.drawContent() }
            strip.record(stripSize) {
                scale(sample, sample, Offset.Zero) {
                    translate(top = -top) { drawLayer(page) }
                }
            }
            // Replace the sharp content rather than painting translucent blur over it.
            clipPath(mask, ClipOp.Difference) { drawLayer(page) }
            fun drawStrip() = translate(top = top) {
                scale(1f / sample, 1f / sample, Offset.Zero) { drawLayer(strip) }
            }
            if (effect == null && motion.decorative) {
                // API 31/32: magnify the captured page inside each contour, not the controls.
                for ((rect, path) in contours) clipPath(path) {
                    scale(1.045f, 1.11f, rect.center) { drawStrip() }
                }
            } else clipPath(mask) { drawStrip() }
        }
    }
}

internal data class DockSample(val art: ImageBitmap, val bounds: androidx.compose.ui.geometry.Rect, val opacity: Float)
internal val LocalDockSample = compositionLocalOf<DockSample?> { null }

@Composable internal fun LibrarySurface(
    art: String, appearance: Appearance, blurred: State<Bitmap?>, content: @Composable () -> Unit
) {
    val flow = LocalFlowGlass.current
    val sample = flow && appearance.liquidNavigation && Build.VERSION.SDK_INT >= 31 &&
        appearance.artOpacity > 0f
    var bounds by remember { mutableStateOf(androidx.compose.ui.geometry.Rect.Zero) }
    Box(Modifier.fillMaxSize()) {
        if (flow) {
            Box(Modifier.matchParentSize().onGloballyPositioned {
                bounds = androidx.compose.ui.geometry.Rect(it.positionInWindow(), it.size.toSize())
            }) {
                val opacity = if (appearance.artOpacity == 1f) Modifier else
                    Modifier.graphicsLayer { alpha = appearance.artOpacity }
                if (appearance.artOpacity > 0f) FlowBackground(art, appearance.homeBlur, appearance.brightness,
                    Modifier.matchParentSize().then(opacity), prepared=blurred,
                    library=true)
            }
        }
        val dock = if (sample && !bounds.isEmpty) {
            val bitmap = rememberBackdrop(blurred, blurRadius(appearance.navigationBlur), 320).value
            remember(bitmap, bounds, appearance.artOpacity, appearance.brightness) {
                bitmap?.let { DockSample(it.asImageBitmap(), bounds, appearance.artOpacity * (.25f + .24f * appearance.brightness)) }
            }
        } else null
        CompositionLocalProvider(LocalDockSample provides dock, content = content)
    }
}

@Composable internal fun NightWaveDock(
    current: Track?, playing: Playing, model: PlayerPort, appearance: Appearance, links: PlayerLinks,
    selected: Int, preview: Float, select: (Int) -> Unit,
    expand: () -> Unit
) {
    val motion = LocalNightMotion.current.transition<Float>(260)
    val floating = animateFloatAsState(if (appearance.floatingNavigation) 1f else 0f, motion, label = "floating navigation")
    val glass = animateFloatAsState(if (!LocalMiuix.current && appearance.liquidNavigation) 1f else 0f, motion, label = "navigation glass")
    // Center the controls in tall tablet windows. A fixed bar keeps its full-width base.
    val tablet = LocalTablet.current
    val base = if (!appearance.floatingNavigation && glass.value == 0f)
        Modifier.background(MaterialTheme.colorScheme.surface) else Modifier
    Box(Modifier.fillMaxWidth().then(base), contentAlignment = Alignment.BottomCenter) {
        Column(if (tablet) Modifier.widthIn(max = 560.dp).fillMaxWidth() else Modifier.fillMaxWidth()) {
            if (current != null) {
                MiniPlayer(current, playing, model, appearance, glass, links, expand)
                Box(Modifier.fillMaxWidth().height(10.dp - 6.dp * floating.value),
                    contentAlignment = Alignment.Center) {
                    if (!appearance.floatingNavigation && glass.value == 0f) {
                        HorizontalDivider(Modifier.padding(horizontal = 18.dp),
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = .10f))
                    }
                }
            }
            NightNavigation(selected, preview, select, appearance, floating, glass, links.navigation)
        }
    }
}

@Composable private fun waveTypography(): Typography = remember {
    val ubuntu = FontFamily(Font(R.font.ubuntu_regular), Font(R.font.ubuntu_medium, FontWeight.Medium), Font(R.font.ubuntu_bold, FontWeight.Bold))
    val b = Typography()
    Typography(titleLarge=b.titleLarge.copy(fontFamily=ubuntu),titleMedium=b.titleMedium.copy(fontFamily=ubuntu),titleSmall=b.titleSmall.copy(fontFamily=ubuntu),bodyLarge=b.bodyLarge.copy(fontFamily=ubuntu),bodyMedium=b.bodyMedium.copy(fontFamily=ubuntu),bodySmall=b.bodySmall.copy(fontFamily=ubuntu),labelLarge=b.labelLarge.copy(fontFamily=ubuntu),labelMedium=b.labelMedium.copy(fontFamily=ubuntu),labelSmall=b.labelSmall.copy(fontFamily=ubuntu))
}

internal fun nightColors(appearance:Appearance): ColorScheme {
    val miuix=appearance.uiStyle=="miuix"
    val light=appearance.lightBars
    val baseScheme = when {
        miuix && light -> lightColorScheme(primary=Color(0xff3482f6),background=Color(0xfff6f6f6),surface=Color.White,onSurface=Color(0xff151515),onBackground=Color(0xff151515),secondaryContainer=Color(0xffe8e8e8),onSecondaryContainer=Color(0xff3482f6))
        miuix -> darkColorScheme(primary=Color(0xff79a9ff),background=Color(0xff080808),surface=Color(0xff1b1b1b),onSurface=Color.White,onBackground=Color.White,secondaryContainer=Color(0xff303030))
        appearance.theme=="mono_light" -> lightColorScheme(primary=Color.Black,secondary=Color(0xff555555),tertiary=Color(0xff555555),secondaryContainer=Color(0xffe7e7e7),onSecondaryContainer=Color.Black,primaryContainer=Color(0xffdddddd),onPrimaryContainer=Color.Black,background=Color(0xffeef1f0),surface=Color.White,onSurface=Color.Black,onBackground=Color.Black)
        appearance.theme=="mono_dark" -> darkColorScheme(primary=Color.White,secondary=Color(0xffcccccc),tertiary=Color(0xffcccccc),secondaryContainer=Color(0xff333333),onSecondaryContainer=Color.White,primaryContainer=Color(0xff333333),onPrimaryContainer=Color.White,background=Color(0xff080808),surface=Color(0xff171717),onSurface=Color.White,onBackground=Color.White)
        else -> darkColorScheme(primary=Color(0xffc5bdff),background=Color(0xff111522),surface=Color(0xff273044),onSurface=Color.White,onBackground=Color.White)
    }
    val custom = accents.getOrNull(appearance.accentIndex)
    return if(custom==null) baseScheme else baseScheme.copy(
        primary=lerp(custom, if(light) Color.Black else Color.White, if(light) .32f else .18f),
        onPrimary=if(light) Color.White else Color.Black)
}

private fun ColorScheme.withCover(flowTint: Color, accentIndex: Int) =
    copy(
        background = lerp(Color(0xff171929), flowTint, .20f),
        surface = lerp(Color(0xff202337), flowTint, .22f),
        primary = accents.getOrNull(accentIndex)?.let { primary } ?: lerp(flowTint, Color.White, .32f),
        primaryContainer = lerp(Color(0xff23263d), flowTint, .28f),
        onPrimaryContainer = Color.White,
        secondaryContainer = lerp(Color(0xff23263d), flowTint, .20f),
        onSecondaryContainer = Color.White
    )
