package io.github.lizhongpin167.nightwave.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.toSize
import kotlin.math.max

/** Reuse the rendered background's prepared bitmap, never read pixels from the screen.
 * Position and pressure are draw inputs; no per-frame recomposition or per-button blur. */
internal class PlayerLensPlane(val opacity: Float) {
    var image by mutableStateOf<Bitmap?>(null)
    var drift by mutableStateOf<State<Float>?>(null)
    var bounds by mutableStateOf(Rect.Zero)
    val locate = Modifier.onGloballyPositioned {
        bounds = Rect(it.positionInWindow(), it.size.toSize())
    }
}

internal val LocalPlayerLens = staticCompositionLocalOf<PlayerLensPlane?> { null }

internal fun lensScale(frame: Size, image: Size): Float =
    if (frame.minDimension <= 0f || image.minDimension <= 0f) 0f
    else max(frame.width / image.width, frame.height / image.height) * 1.04f

internal fun lensSample(center: Offset, frame: Rect, scale: Float, image: Size, drift: Float): Offset {
    val relative = center - frame.center - Offset((drift - .5f) * frame.width * .015f, 0f)
    return Offset(image.width * .5f, image.height * .5f) + relative / scale
}

@Composable internal fun Modifier.playerRefraction(pressure: State<Float>, enabled: Boolean): Modifier {
    val plate = LocalPlayerLens.current ?: return this
    if (!enabled || plate.opacity <= 0f || !LocalView.current.isHardwareAccelerated) return this
    var location by remember { mutableStateOf<Offset?>(null) }
    return onGloballyPositioned {
        location = it.localToWindow(Offset(it.size.width * .5f, it.size.height * .5f))
    }.drawWithCache {
        val bitmap = plate.image
        val frame = plate.bounds
        if (bitmap == null || bitmap.isRecycled || frame.isEmpty || size.minDimension < 2f)
            return@drawWithCache onDrawWithContent { drawContent() }
        val image = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
        val scale = lensScale(frame.size, image)
        val texture = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        // RuntimeShader inputs don't inherit the Paint filter when nested.
        if (Build.VERSION.SDK_INT >= 33) texture.setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
        val matrix = Matrix()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val radius = size.minDimension * .5f
        val warp = if (Build.VERSION.SDK_INT >= 33) runCatching {
            PlayerWarp(texture, Offset(size.width * .5f, size.height * .5f), radius)
        }.getOrNull() else null
        onDrawBehind {
            val at = location ?: return@onDrawBehind
            if (bitmap.isRecycled || scale <= 0f) return@onDrawBehind
            val sample = lensSample(at, frame, scale, image, plate.drift?.value ?: .5f)
            val push = pressure.value.coerceIn(0f, 1f)
            if (Build.VERSION.SDK_INT >= 33 && warp != null) {
                paint.shader = warp.sample(sample, scale, push)
            } else {
                // Older hardware still magnifies the correct patch, without a runtime shader.
                val zoom = scale * (1.14f + push * .12f)
                matrix.setScale(zoom, zoom)
                matrix.postTranslate(center.x - sample.x * zoom, center.y - sample.y * zoom)
                texture.setLocalMatrix(matrix)
                paint.shader = texture
            }
            paint.alpha = ((.43f + .19f * push) * plate.opacity * 255f).toInt().coerceIn(0, 255)
            drawContext.canvas.nativeCanvas.drawCircle(center.x, center.y, radius, paint)
        }
    }
}

@RequiresApi(33)
private class PlayerWarp(image: BitmapShader, center: Offset, radius: Float) {
    private val lens = android.graphics.RuntimeShader(PROGRAM).apply {
        setInputShader("cover", image)
        setFloatUniform("lens", center.x, center.y, radius)
    }

    fun sample(anchor: Offset, scale: Float, push: Float): Shader {
        lens.setFloatUniform("sampleAt", anchor.x, anchor.y, 1f / scale, push)
        return lens
    }

    private companion object {
        const val PROGRAM = """
            uniform shader cover;
            uniform float3 lens;
            uniform float4 sampleAt;
            half4 main(float2 p) {
                float2 d = p - lens.xy;
                float r = clamp(length(d) / lens.z, 0.0, 1.0);
                float edge = smoothstep(0.60, 1.0, r);
                float bend = 0.88 - 0.10 * sampleAt.w + 0.07 * r * r
                             - edge * edge * (0.19 + 0.09 * sampleAt.w);
                return cover.eval(sampleAt.xy + d * bend * sampleAt.z);
            }
        """
    }
}
