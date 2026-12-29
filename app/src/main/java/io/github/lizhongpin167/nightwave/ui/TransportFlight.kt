package io.github.lizhongpin167.nightwave.ui

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import kotlin.math.abs

internal enum class TransportRole { PLAY, PREVIOUS, NEXT }

private fun Float.seekFraction() = if (isNaN()) 0f else coerceIn(0f, 1f)
private fun Rect.measured() = width.isFinite() && height.isFinite() && width > 0f && height > 0f

internal fun transportAlpha(role: TransportRole, hasMini: Boolean, progress: Float): Float =
    if (hasMini || role == TransportRole.PLAY) 1f else motionBand(progress.seekFraction(), .28f, .76f)

/** Crossfade the two drawings of a shared button, not the opacity of the moving group. */
internal fun transportMix(progress: Float): Float = motionBand(progress.seekFraction(), .36f, .84f)

/**
 * All bounds are measured in the same pixel space. PlayerStage already supplies an eased or
 * finger-controlled fraction; reversing it retraces the exact same path, including the small dip.
 */
internal fun transportFrame(
    role: TransportRole, mini: Rect?, full: Rect, playMini: Rect, playFull: Rect,
    progress: Float, popIn: Boolean, density: Float
): Rect {
    val t = progress.seekFraction()
    val main = role == TransportRole.PLAY
    val from = mini?.takeIf { it.measured() } ?: playMini.takeIf { main && it.measured() }
    val to = full.takeIf { it.measured() } ?: playFull.takeIf { main && it.measured() }
        ?: return from ?: Rect.Zero
    if (t == 1f) return to
    if (t == 0f && from != null) return from
    val a = if (main) from ?: to else playMini
    val b = if (main) to else playFull
    if (!a.measured() || !b.measured()) return if (from != null) lerp(from, to, t) else to

    val px = density.takeIf { it.isFinite() && it > 0f } ?: 1f
    val travel = maxOf(abs(b.center.x - a.center.x), abs(b.center.y - a.center.y))
    val dip = minOf(7f * px, travel * .12f) * 4f * t * (1f - t)
    val pulse = if (popIn) 1f + .035f * motionBand(t, .56f, .86f) * (1f - motionBand(t, .86f, 1f)) else 1f
    val base = lerp(a, b, t)
    val extraX = base.width * (pulse - 1f) * .5f
    val extraY = base.height * (pulse - 1f) * .5f
    val play = Rect(base.left - extraX, base.top + dip - extraY, base.right + extraX, base.bottom + dip + extraY)
    if (!play.measured()) return from ?: to
    if (main) return play

    // Stagger only the *gap* and size. Delaying the whole screen-space translation would let
    // play overtake next when crossing a wide tablet from the rail. The measured side handles RTL.
    val right = to.center.x > b.center.x
    fun gap(button: Rect, anchor: Rect) =
        (if (right) button.left - anchor.right else anchor.left - button.right).coerceAtLeast(0f)
    val spread = if (from != null) t - .32f * t * (1f - t) else motionBand(t, .24f, .96f)
    fun blend(start: Float, end: Float) = start + (end - start) * spread
    val space = blend(if (from != null) gap(from, a) else 0f, gap(to, b))
    val width = blend(from?.width ?: (to.width * .5f), to.width) * pulse
    val height = blend(from?.height ?: (to.height * .5f), to.height) * pulse
    val cy = play.center.y + blend(if (from != null) from.center.y - a.center.y else 0f, to.center.y - b.center.y)
    val edge = if (right) play.right + space else play.left - space
    val frame = if (right) Rect(edge, cy - height / 2f, edge + width, cy + height / 2f)
        else Rect(edge - width, cy - height / 2f, edge, cy + height / 2f)
    return if (frame.measured()) frame else from ?: to
}
