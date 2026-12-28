package io.github.lizhongpin167.nightwave.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.asComposeRenderEffect

// A single filtered lower strip, in sampled pixels. No bitmap readback or album dependency.
// Uniforms are rebuilt only when panel geometry or the blur setting changes.
@RequiresApi(33)
internal class DockOptics {
    private val lens = RuntimeShader(SOURCE)

    fun effect(panes: List<Rect>, radius: Float): androidx.compose.ui.graphics.RenderEffect {
        fun bind(name: String, box: Rect?) {
            val r = box ?: Rect.Zero
            lens.setFloatUniform(name, r.center.x, r.center.y, r.width / 2f, r.height / 2f)
        }
        bind("upper", panes.getOrNull(0))
        bind("lower", panes.getOrNull(1))
        val warp = RenderEffect.createRuntimeShaderEffect(lens, "underlay")
        val result = if (radius > 0f) RenderEffect.createChainEffect(warp,
            RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)) else warp
        return result.asComposeRenderEffect()
    }

    private companion object {
        const val SOURCE = """
uniform shader underlay;
uniform float4 upper;
uniform float4 lower;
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
    return underlay.eval(p - bend(p, upper) - bend(p, lower));
}
"""
    }
}
