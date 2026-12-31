package io.github.lizhongpin167.nightwave.ui

import android.animation.ValueAnimator
import android.app.ActivityManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.core.CubicBezierEasing
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import kotlin.math.roundToInt

internal val LocalNightMotion = staticCompositionLocalOf { NightMotion(true) }

@Composable
internal fun rememberNightMotion(enabled: Boolean, light: Boolean = false): NightMotion {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value
    val lowRam = remember(context) { context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true }
    val allowed = remember(lifecycle, enabled) { enabled && lifecycle.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) && ValueAnimator.areAnimatorsEnabled() }
    return remember(allowed, lowRam, light) { NightMotion(allowed, lowRam || light) }
}

internal class NightMotion(val enabled: Boolean, val light: Boolean = false) {
    val decorative get() = enabled && !light
    // Peers move a short distance. Parent/detail changes use a longer push;
    // a transient overlay should settle before either of them.
    companion object {
        val Standard = CubicBezierEasing(.2f, 0f, 0f, 1f)
        val Smooth = CubicBezierEasing(.22f, 1f, .36f, 1f)
        // Full-screen artwork needs a slower takeoff than a short tab movement.
        val Player = CubicBezierEasing(.32f, .12f, .24f, 1f)
        // Accelerate sooner than a full-page push, then settle into the search field.
        val Search = CubicBezierEasing(.22f, .06f, .18f, 1f)
        const val PRESS = 80
        const val FAST = 150
        const val GLASS_IN = 110
        const val GLASS_OUT = 185
        const val DAMPING = .79f
        const val STIFFNESS = 445f
        const val PEER = 295
        const val MENU = 255
        const val PAGE = 385
        const val ART = 420
        const val PLAY = 210
        const val PAUSE = 190
        const val HEART = 450
        const val TITLE = 280
        const val BYLINE = 320
        const val COVER = 650
        const val AMBIENT = 1600
    }

    fun <T> transition(durationMs: Int): TweenSpec<T> =
        tween(duration(durationMs), easing = Standard)

    fun duration(ms: Int) = when {
        !enabled -> 0
        light -> minOf(FAST, ms)
        else -> ms
    }

    fun <T> travel(ms: Int): TweenSpec<T> = tween(duration(ms), easing = Smooth)

    // A reversing page travels only the visible part of its original segment.
    // Clamp after scaling so a tiny preview never takes the full light-motion budget.
    fun retraceDuration(fraction: Float): Int {
        if (!enabled || fraction <= 0f) return 0
        val budget = duration(PEER)
        return (budget * fraction.coerceAtMost(1f)).roundToInt().coerceAtLeast(duration(PRESS))
    }
}
