package io.github.lizhongpin167.nightwave.ui

import kotlin.math.abs

/** The transport buttons and the sleeve must respect the same local/remote commands. */
internal enum class PlaybackStep {
    NEXT, PREVIOUS, RESTART;

    operator fun invoke(player: PlayerPort) = when (this) {
        NEXT -> player.next()
        PREVIOUS -> player.previous()
        RESTART -> player.seek(0L)
    }
}

internal fun Playing.playbackStep(forward: Boolean): PlaybackStep? {
    if (forward) return PlaybackStep.NEXT.takeIf { capabilities.canNext }
    return when (previousAction) {
        PreviousAction.SKIP -> PlaybackStep.PREVIOUS
        PreviousAction.RESTART -> PlaybackStep.RESTART
        PreviousAction.DISABLED -> null
    }
}

/** Lock the axis and the command once. Never switch devices or turn a restart into a skip on UP. */
internal class ArtworkStep(private val start: Playing, val command: PlaybackStep) {
    fun canCommit(now: Playing, dx: Float, dy: Float, threshold: Float): Boolean =
        abs(dx) >= threshold && horizontal(dx, dy) && (dx < 0f) == (command == PlaybackStep.NEXT) &&
            start.id == now.id && start.device?.id == now.device?.id && start.queueOwner == now.queueOwner &&
            start.remoteLabel == now.remoteLabel && now.playbackStep(dx < 0f) == command

    companion object {
        private fun horizontal(dx: Float, dy: Float) = abs(dx) > 1.4f * abs(dy)

        fun begin(start: Playing, dx: Float, dy: Float): ArtworkStep? {
            if (!horizontal(dx, dy)) return null
            return start.playbackStep(dx < 0f)?.let { ArtworkStep(start, it) }
        }
    }
}
