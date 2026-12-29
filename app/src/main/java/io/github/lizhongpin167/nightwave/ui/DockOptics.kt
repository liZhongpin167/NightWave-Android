package io.github.lizhongpin167.nightwave.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asComposeRenderEffect

// A single filtered lower strip, in sampled pixels. No bitmap readback or album dependency.
// Pressure only updates the lens uniform; the blur and panel bounds stay cached.
@RequiresApi(33)
internal class DockOptics {
    private val lens = RuntimeShader(SOURCE)
    private var blur: RenderEffect? = null

    fun effect(panes: List<Rect>, radius: Float): androidx.compose.ui.graphics.RenderEffect {
        fun bind(name: String, box: Rect?) {
            val r = box ?: Rect.Zero
            lens.setFloatUniform(name, r.center.x, r.center.y, r.width / 2f, r.height / 2f)
        }
        bind("upper", panes.getOrNull(0))
        bind("lower", panes.getOrNull(1))
        blur = if (radius > 0f) RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP) else null
        return pressed(Offset.Zero, 0f, 0f)
    }

    fun pressed(point: Offset, reach: Float, strength: Float): androidx.compose.ui.graphics.RenderEffect {
        lens.setFloatUniform("wave", point.x, point.y, reach, strength)
        val warp = RenderEffect.createRuntimeShaderEffect(lens, "underlay")
        val result = blur?.let { RenderEffect.createChainEffect(warp, it) } ?: warp
        return result.asComposeRenderEffect()
    }

    private companion object {
        const val SOURCE = """
uniform shader underlay;
uniform float4 upper;
uniform float4 lower;
uniform float4 wave;
float2 bend(float2 p, float4 pane) {
    if (pane.w < 1.0 || pane.z < 1.0) return float2(0.0);
    float2 v = p - pane.xy;
    float r = min(pane.z, pane.w);
    float2 edge = v - clamp(v, -pane.zw + r, pane.zw - r);
    float t = length(edge) / r;
    float rim = smoothstep(0.42, 1.0, t);
    return (0.035 * v + edge * (0.04 + 0.24 * rim)) * (1.0 - smoothstep(1.0, 1.08, t));
}
half4 main(float2 p) {
    float2 displacement = bend(p, upper) + bend(p, lower);
    if (wave.w > 0.0) {
        float2 v = p - wave.xy;
        float falloff = 1.0 - smoothstep(0.0, max(1.0, wave.z), length(v));
        displacement += v * (0.17 * wave.w * falloff);
    }
    return underlay.eval(p - displacement);
}
"""
    }
}
