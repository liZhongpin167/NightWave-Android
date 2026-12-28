package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import kotlin.math.sqrt

/** No second clock or gesture handler in the dock; taps belong to the player. */
@Composable internal fun DockGlowProgress(
    position: State<Long>, duration: Long, moving: Boolean, accent: Color, modifier: Modifier
) {
    GlowSeekBar(position.value, duration, moving, {}, accent, modifier,
        canSeek = false, compact = true, dock = true)
}

internal fun progressFraction(position: Long, duration: Long): Float =
    if (duration <= 0) 0f else (position.toDouble() / duration).toFloat().coerceIn(0f, 1f)

/** The motion gate is per pointer; TouchFeedback separately limits time between pulses.
 * Do not count movement past the ends, vertical jitter, or a held finger as scrubbing. */
internal class ScrubTravel(start: Float, private val width: Float, private val step: Float) {
    private var last = start.coerceIn(0f, width)
    var moved = false
        private set

    fun advance(x: Float): Boolean {
        val next = x.coerceIn(0f, width)
        if (kotlin.math.abs(next - last) < step) return false
        last = next
        moved = true
        return true
    }
}

/** A thin playback track with a separate, full-size touch area. */
@Composable internal fun GlowSeekBar(
    position: Long, duration: Long, moving: Boolean, seek: (Long) -> Unit,
    accent: Color, modifier: Modifier = Modifier,
    onPreview: (Long?) -> Unit = {},
    buffering: Boolean = false,
    canSeek: Boolean = true,
    compact: Boolean = false,
    dock: Boolean = false
) {
    val total = duration.coerceAtLeast(1)
    val fraction = progressFraction(position, duration)
    var drag by remember { mutableStateOf<Float?>(null) }
    val timing = LocalNightMotion.current
    // A snap animation still updates *after* composition. Never draw its old frame
    // at finger-up; start a fresh clock animation only after seek acknowledgement.
    val smooth = if (!compact && timing.enabled && moving && drag == null) {
        animateFloatAsState(fraction, tween(250, easing = LinearEasing), label = "progress")
    } else null
    val thickness by animateFloatAsState(if (dock) 3f else if (drag == null) 4f else 7f,
        timing.transition(160), label = "seek thickness")
    val light = MaterialTheme.colorScheme.background.luminance() > .5f
    val track = if (dock) MaterialTheme.colorScheme.onSurface.copy(alpha = .17f) else if (light) Color(0xffccd2d8) else Color(0xff4e5861)
    val tip = Color.White
    val loading = buffering && drag == null
    val active = timing.enabled && (loading || moving || drag != null)
    val tailEnergy = animateFloatAsState(if (active) 1f else 0f,
        timing.transition(if (active) 90 else 300), label = "comet decay")
    val tailLength = animateFloatAsState(if (drag != null) 85f else if (compact) 36f else 55f,
        timing.transition(100), label = "comet length")
    // The persistent sidebar follows the existing playback clock. Don't keep the whole
    // library drawing at display refresh rate just to move the highlight a few pixels.
    val clockDriven = compact && moving && !loading && drag == null
    val phase = if (active && !clockDriven) {
        val transition = rememberInfiniteTransition(label = "comet flow")
        transition.animateFloat(0f, 1f,
            infiniteRepeatable(tween(if (loading) 1400 else 1100, easing = LinearEasing)),
            label = "comet phase")
    } else remember { mutableFloatStateOf(.5f) }
    val glow = remember(accent) { createSeekGlow(accent) }
    val filledPath = remember { Path() }
    val headJoin = remember(tip) { createSeekHeadJoin(tip) }
    val bodyImage = remember(accent, tip) { createSeekBody(accent, tip) }
    val joinFade = remember { Paint() }
    val touch = LocalTouch.current
    val latestSeek by rememberUpdatedState(seek)
    val latestPreview by rememberUpdatedState(onPreview)
    val positionLabel=displayLabel("歌曲进度")
    val loadingLabel=displayLabel("正在加载")
    Canvas(modifier.fillMaxWidth().height(44.dp)
        .semantics {
            contentDescription=positionLabel
            progressBarRangeInfo=ProgressBarRangeInfo(drag ?: fraction,0f..1f)
            stateDescription = if (buffering) loadingLabel else positionLabel
            if (canSeek) setProgress { value -> touch.play(); latestSeek((value.coerceIn(0f,1f)*total).toLong());true }
        }
        .then(if (!canSeek) Modifier else Modifier.pointerInput(total, touch) {
            awaitEachGesture {
                val down = awaitFirstDown()
                val width = size.width.toFloat().coerceAtLeast(1f)
                fun preview(x: Float): Long {
                    val progress = (x / width).coerceIn(0f, 1f)
                    drag = progress
                    return (progress * total).toLong().also { latestPreview(it) }
                }
                down.consume()
                try {
                    preview(down.position.x)
                    val travel = ScrubTravel(down.position.x, width, 1.dp.toPx())
                    while (true) {
                        val change = awaitPointerEvent().changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        val target = preview(change.position.x)
                        change.consume()
                        if (!change.pressed) {
                            if (!travel.moved) touch.play()
                            latestSeek(target)
                            break
                        }
                        if (travel.advance(change.position.x)) touch.play(TouchCue.Scrub)
                    }
                } finally {
                    drag = null
                    latestPreview(null)
                }
            }
        })) {
        val y = size.height / 2
        val height = thickness.coerceAtLeast(3f).dp.toPx()
        val corner = CornerRadius(height / 2)
        val end = size.width * (drag ?: smooth?.value ?: fraction).coerceIn(0f, 1f)
        drawRoundRect(track, Offset(0f, y - height / 2), Size(size.width, height), corner)

        val sweep = if (clockDriven) (position % 3000L) / 3000f else phase.value
        val head = if (loading) size.width * (if (timing.enabled) sweep else .5f) else end
        val fade = if (loading && timing.enabled)
            minOf(sweep / .12f, (1f - sweep) / .16f).coerceIn(0f, 1f) else 1f
        val energy = if (loading && !timing.enabled) .5f else tailEnergy.value * fade
        val entrance = ((head - 4.dp.toPx()) / 20.dp.toPx()).coerceIn(0f, 1f)
        // Keep the tip clear: only the trailing plume emits light.
        if (energy > .001f && entrance > 0f) {
            // The light follows the same rounded core, with a longer wake only on its left.
            val stretch = tailLength.value / 52f
            val heightScale = height / 4.dp.toPx()
            translate(left = head - 96.dp.toPx() * stretch, top = y - 22.dp.toPx() * heightScale) {
                scale(scaleX = 100.dp.toPx() * stretch / glow.width,
                    scaleY = 44.dp.toPx() * heightScale / glow.height, pivot = Offset.Zero) {
                    drawImage(glow, alpha = energy * entrance)
                }
            }
        }
        if (head > 0f) {
            val body = Rect(0f, y - height / 2, head, y + height / 2)
            val radius = height / 2
            val joinStart = head - radius * 3
            filledPath.reset()
            filledPath.addRoundRect(RoundRect(Rect(0f, body.top, size.width, body.bottom), corner))
            // Build a single transparent core. Its cap must not paint gray over the light below.
            clipPath(filledPath) {
                joinFade.alpha = if (loading) fade else 1f
                drawContext.canvas.saveLayer(Rect(0f, body.top, size.width, body.bottom), joinFade)
                if (head >= size.width - .5f) {
                    drawRect(Brush.horizontalGradient(listOf(accent, tip), endX = size.width),
                        body.topLeft, body.size)
                } else {
                    if (joinStart > 0f) translate(top = body.top) {
                        scale(scaleX = (joinStart + 1.dp.toPx()) / bodyImage.width,
                            scaleY = height / bodyImage.height, pivot = Offset.Zero) {
                            drawImage(bodyImage)
                        }
                    }
                    translate(left = joinStart, top = body.top) {
                        scale(scaleX = radius * 4 / headJoin.width,
                            scaleY = height / headJoin.height, pivot = Offset.Zero) {
                            drawImage(headJoin, blendMode = BlendMode.Src)
                        }
                    }
                }
                drawContext.canvas.restore()
            }
            if (active && !loading) {
                filledPath.reset()
                filledPath.addRoundRect(RoundRect(body, corner))
                val tail = minOf(head, tailLength.value.dp.toPx())
                val band = minOf(10.dp.toPx(), tail / 3f)
                val light = head - tail + band + (tail - band * 2) * sweep
                clipPath(filledPath) {
                    drawRect(Brush.horizontalGradient(listOf(Color.Transparent,
                        tip.copy(alpha = .24f), Color.Transparent),
                        startX = light - band, endX = light + band))
                }
            }
        }
    }
}

/** A cached, asymmetric diffuse plume with transparent edges on every side. */
internal fun createSeekGlow(accent: Color): androidx.compose.ui.graphics.ImageBitmap {
    val width = 352
    val height = 176
    val pixels = IntArray(width * height)
    val spreadRate = .20f
    val decay = 44f
    val intensity = .48f
    for (x in 0 until width) {
        val behind = 96f - 100f * (x + .5f) / width
        val rear = behind.coerceAtLeast(0f)
        val tail = (rear / 96f).coerceIn(0f, 1f)
        val dissolve = 1f - tail * tail * (3f - 2f * tail)
        val strength = intensity * kotlin.math.exp(-rear / decay) * dissolve *  (1f - kotlin.math.exp(-rear / 6f))
        val spread = 1f + spreadRate * rear
        val rgb = lerp(accent, Color.White, .55f * kotlin.math.exp(-rear / 40f)).toArgb() and 0xffffff
        for (y in 0 until height) {
            val dy = -22f + 44f * (y + .5f) / height
            val capX = (2f - behind).coerceAtLeast(0f)
            val outside = (sqrt(capX * capX + dy * dy) - 2f).coerceAtLeast(0f)
            val edge = ((22f - kotlin.math.abs(dy)) / 5f).coerceIn(0f, 1f)
            val alpha = (255f * strength * kotlin.math.exp(-.5f * outside * outside / (spread * spread)) * edge * edge * (3f - 2f * edge)).toInt()
            pixels[y * width + x] = (alpha shl 24) or rgb
        }
    }
    return android.graphics.Bitmap.createBitmap(pixels, width, height,
        android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}
/** Coverage is transparent outside the rounded core, so the glow remains continuous beneath it. */
internal fun createSeekHeadJoin(tip: Color): androidx.compose.ui.graphics.ImageBitmap {
    val width = 256
    val height = 128
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
        val dy = 2f * (y + .5f) / height - 1f
        for (x in 0 until width) {
            val dx = 4f * (x + .5f) / width - 2f
            val distance = if (dx <= 0f) kotlin.math.abs(dy) - 1f else sqrt(dx * dx + dy * dy) - 1f
            val blend = (.5f - distance / .28f).coerceIn(0f, 1f)
            val smooth = blend * blend * (3f - 2f * blend)
            pixels[y * width + x] = tip.copy(alpha = smooth).toArgb()
        }
    }
    return android.graphics.Bitmap.createBitmap(pixels, width, height,
        android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}

internal fun createSeekBody(accent: Color, tip: Color): androidx.compose.ui.graphics.ImageBitmap {
    val width = 256
    val height = 128
    val pixels = IntArray(width * height)
    for (y in 0 until height) {
        val dy = 2f * (y + .5f) / height - 1f
        val blend = (.5f - (kotlin.math.abs(dy) - 1f) / .28f).coerceIn(0f, 1f)
        val smooth = blend * blend * (3f - 2f * blend)
        for (x in 0 until width) {
            val color = lerp(accent, tip, (x / (width * .9f)).coerceAtMost(1f))
            pixels[y * width + x] = color.copy(alpha = smooth).toArgb()
        }
    }
    return android.graphics.Bitmap.createBitmap(pixels, width, height,
        android.graphics.Bitmap.Config.ARGB_8888).asImageBitmap()
}
