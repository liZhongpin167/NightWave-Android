package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import kotlin.math.*

// Two quadrilaterals meet on the same vertical cut when the play triangle is closed.
// A running tween retargets from the displayed shape; a rapid toggle never queues another icon.
internal fun transportPoints(fraction: Float, points: FloatArray) {
    val t = fraction.coerceIn(0f, 1f)
    fun point(index: Int, x: Float, y: Float, toX: Float, toY: Float) {
        points[index * 2] = x + (toX - x) * t
        points[index * 2 + 1] = y + (toY - y) * t
    }
    point(0, 6f, 3.5f, 5f, 4f)
    point(1, 13f, 7.4667f, 10f, 4f)
    point(2, 13f, 16.5333f, 10f, 20f)
    point(3, 6f, 20.5f, 5f, 20f)
    point(4, 13f, 7.4667f, 14f, 4f)
    point(5, 21f, 12f, 19f, 4f)
    point(6, 21f, 12f, 19f, 20f)
    point(7, 13f, 16.5333f, 14f, 20f)
}

@Composable
internal fun TideTransport(pause: Boolean, tint: Color, diameter: Dp, animate: Boolean, modifier: Modifier = Modifier) {
    val timing = LocalNightMotion.current
    val phase = animateFloatAsState(if (pause) 1f else 0f,
        timing.transition(if (!animate) 0 else if (pause) NightMotion.PLAY else NightMotion.PAUSE),
        label = "transport morph")
    val points = remember { FloatArray(16) }
    val path = remember { Path() }
    Canvas(modifier.size(diameter)) {
        transportPoints(phase.value, points)
        val unit = size.minDimension / 24f
        path.reset()
        for (start in 0..8 step 8) {
            if (start == 8 && phase.value <= .001f) break
            path.moveTo(points[start] * unit, points[start + 1] * unit)
            if (phase.value <= .001f) {
                path.lineTo(21f * unit, 12f * unit)
            } else {
                path.lineTo(points[start + 2] * unit, points[start + 3] * unit)
                path.lineTo(points[start + 4] * unit, points[start + 5] * unit)
            }
            path.lineTo(points[start + 6] * unit, points[start + 7] * unit)
            path.close()
        }
        drawPath(path, tint)
    }
}

internal fun heartScale(t: Float): Float = when {
    t <= 0f || t >= 1f -> 1f
    t < .16f -> 1f - .12f * t / .16f
    t < .42f -> .88f + .34f * NightMotion.Smooth.transform((t - .16f) / .26f)
    else -> 1f + .22f * (1f - NightMotion.Standard.transform((t - .42f) / .58f))
}

@Composable
internal fun TideHeart(liked: Boolean, tint: Color, diameter: Dp, animate: Boolean, pendingTap: Boolean) {
    val timing = LocalNightMotion.current
    val fill = animateFloatAsState(if (liked) 1f else 0f,
        timing.transition(if (!animate) 0 else if (liked) 200 else 150), label = "heart ink")
    val phase = remember { Animatable(1f) }
    LaunchedEffect(liked, animate, timing.decorative) {
        if (liked && pendingTap && animate && timing.decorative) {
            phase.snapTo(0f)
            phase.animateTo(1f, tween(NightMotion.HEART, easing = LinearEasing))
        } else phase.snapTo(1f)
    }
    Box(Modifier.size(diameter).drawWithCache {
        val rays = List(7) { i ->
            val angle = i * 2 * PI / 7 - PI / 2
            Offset(cos(angle).toFloat(), sin(angle).toFloat())
        }
        onDrawBehind {
            val t = ((phase.value - .19f) / .81f).coerceIn(0f, 1f)
            if (t > 0f && t < 1f) {
                val energy = sin(PI * t).toFloat()
                rays.forEachIndexed { i, ray ->
                    val r = size.width * (.4f + (.36f + .08f * (i % 2)) * NightMotion.Smooth.transform(t))
                    drawCircle(tint, size.width * .052f * energy, center + ray * r, alpha = .85f * energy)
                }
            }
        }
    }) {
        Box(Modifier.graphicsLayer { scaleX = heartScale(phase.value); scaleY = scaleX }) {
            Icon(WaveIcons.FavoriteBorder, null, Modifier.size(diameter), tint = tint)
            Icon(WaveIcons.Favorite, null, Modifier.size(diameter).drawWithCache {
                val circle = Path()
                onDrawWithContent {
                    val f = fill.value
                    if (f == 1f) drawContent()
                    else if (f > 0f) {
                        circle.reset()
                        circle.addOval(Rect(center, size.minDimension * .68f * f))
                        clipPath(circle) { this@onDrawWithContent.drawContent() }
                    }
                }
            }, tint = tint)
        }
    }
}
