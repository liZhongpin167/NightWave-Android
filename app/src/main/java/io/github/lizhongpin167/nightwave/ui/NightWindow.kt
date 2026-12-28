package io.github.lizhongpin167.nightwave.ui

import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import kotlin.math.roundToInt

/** Display capability and current window space are different in split screen. */
internal fun tabletDisplay(swDp: Int, maximumShortPx: Int, density: Float): Boolean {
    val shortDp = if (maximumShortPx > 0 && density.isFinite() && density > 0f)
        (maximumShortPx / density).roundToInt() else 0
    return maxOf(swDp, shortDp) >= 600
}

internal val LocalTablet = staticCompositionLocalOf { false }

@Composable internal fun rememberTabletDisplay(): Boolean {
    val config = LocalConfiguration.current
    val activity = LocalActivity.current
    val density = LocalDensity.current.density
    val sw = config.smallestScreenWidthDp
    return remember(activity, config, sw, density) {
        val shortPx = if (Build.VERSION.SDK_INT >= 30 && activity != null) {
            val bounds = activity.windowManager.maximumWindowMetrics.bounds
            minOf(bounds.width(), bounds.height())
        } else 0
        tabletDisplay(sw, shortPx, density)
    }
}

internal enum class Rail(val width: Int, val largeArt: Boolean) {
    Bottom(0, false), Compact(176, false), Tablet(196, true), Expanded(236, true)
}

internal fun railFor(tablet: Boolean, width: Int, height: Int): Rail = when {
    // Use the actual window, not the device orientation: split-screen can be tall too.
    width <= height -> Rail.Bottom
    tablet && width >= 1000 && height >= 640 -> Rail.Expanded
    tablet && width >= 600 && height >= 600 -> Rail.Tablet
    width >= 540 && width > height -> Rail.Compact
    else -> Rail.Bottom
}
