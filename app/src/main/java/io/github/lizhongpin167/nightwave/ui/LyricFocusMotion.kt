package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.data.LyricLine
import kotlin.math.abs
import kotlin.math.roundToInt

// Empty timing markers around a notice don't make it a seekable sequence.
internal fun hasLyricTimeline(lines: List<LyricLine>): Boolean {
    var first: Long? = null
    for (line in lines) {
        if (line.text.isBlank()) continue
        if (first == null) first = line.time else if (line.time != first) return true
    }
    return false
}

// On a short landscape pane, the active row can already need two wrapped lines
// plus translation and phonetics. Don't spend its top third on a neighbour.
internal fun lyricSideRows(heightDp: Float): Int = when {
    heightDp >= 430f -> 2
    heightDp >= 168f -> 1
    else -> 0
}

// LazyList offsets exclude before-content padding. A taller cue needs to travel
// a little farther, but a cue taller than the viewport must keep its start visible.
internal fun lyricCenterInset(height: Int, viewport: Int, before: Int): Int =
    ((height - viewport) / 2 + before).coerceIn(0, before)

// The list's before-content padding places offset zero at the singing slot. A wrapped
// line may be several slots tall, so advance by its measured height, not the minimum.
internal fun lyricScrollCursor(first: Int, scrolled: Int, measuredHeight: Int): Float =
    first + if (measuredHeight > 0) (scrolled.toFloat() / measuredHeight).coerceIn(0f, 1f) else 0f

internal fun shouldBlurLyric(index: Int, active: Int, browsing: Boolean, enabled: Boolean): Boolean =
    enabled && !browsing && active >= 0 && index != active

internal data class LyricFocusFrame(val alpha: Float, val scale: Float, val xDp: Float, val yDp: Float)

internal fun densePitch(compact: Boolean, translated: Boolean, phonetic: Boolean): Int =
    (if (compact) 36 else 42) + (if (translated) 17 else 0) + (if (phonetic) 16 else 0)

internal val denseSizeRange = 12..28

// Preserve the adaptive layout until the listener picks an absolute sp value.
internal class DenseMetrics(compact: Boolean, spacious: Boolean, chosen: Int?) {
    private val base = if (compact) 16 else if (spacious) 21 else 18
    val size = chosen?.coerceIn(denseSizeRange) ?: base
    private val scale = size.toFloat() / base
    fun scaled(value: Int, minimum: Int = 1) = (value * scale).roundToInt().coerceAtLeast(minimum)
    val line = scaled(if (compact) 21 else if (spacious) 27 else 24)
    val translation = scaled(13, 11)
    val translatedLine = scaled(17, translation + 3)
    val romanization = scaled(if (compact) 12 else 13, 11)
    val romanizedLine = scaled(18, romanization + 3)
}

// No travelling highlight on adjacent words during a seek. Leave every row
// readable again while the user is manually browsing the timeline.
internal fun LyricFocusFrame.denseFocus(index: Int, active: Int, manual: Boolean): LyricFocusFrame {
    if (manual) return this
    if (index == active) return copy(scale = 1f, xDp = 0f, yDp = 0f)
    val limit = when (abs(index - active)) {
        1 -> .57f
        2 -> .46f
        else -> .37f
    }
    return LyricFocusFrame(minOf(alpha, limit), .92f, 0f, 0f)
}

/** Two existing clocks: the player's reversible reveal and the list's actual scroll position. */
internal fun lyricFocusFrame(
    index: Int, active: Int, cursor: Float, reveal: Float, decorative: Boolean, browsing: Boolean
): LyricFocusFrame {
    val relative = (index - active.coerceAtLeast(0)).coerceIn(-3, 3)
    val lag = if (browsing) 0f else .11f * abs(relative)
    val arrival = if (decorative) motionBand(reveal, lag, lag + .66f) else 1f
    if (browsing) return LyricFocusFrame(arrival * .91f, 1f, 0f, 0f)
    if (!decorative) return LyricFocusFrame(if (index == active) 1f else .68f, 1f, 0f, 0f)

    // A long seek must not light up every line that passes through the centre.
    val distance = abs(index - cursor)
    val focus = if (active < 0 || abs(relative) > 1) 0f else 1f - motionBand(distance, 0f, 1f)
    val edge = if (active < 0) 0f else motionBand(distance, 1f, 3f)
    val folded = 1f - arrival
    return LyricFocusFrame(
        alpha = arrival * (.68f + .32f * focus - .18f * edge),
        scale = 1f - .042f * (1f - focus) - .026f * folded,
        xDp = 3f * (1f - focus) + 6f * folded,
        yDp = -relative * 7f * folded
    )
}
