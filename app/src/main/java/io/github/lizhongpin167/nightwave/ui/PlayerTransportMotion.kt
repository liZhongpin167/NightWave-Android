package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize

/** The overlay only paints the real controls. It owns no player state or input handlers. */
internal class PlayerTransportMotion(private val progress: State<Float>, private val popIn: Boolean) {
    val timeline = PlayerTimelineMotion(progress)
    class Face(val diameter: Dp, val draw: State<@Composable () -> Unit>)
    class Link(val surface: Modifier, val symbol: Modifier, private val slot: MutableState<Face?>) {
        // Share presentation only. Never replay a layer recorded inside an initially clipped
        // player: on the first upward drag its children may not have been drawn yet.
        @Composable fun mirror(diameter: Dp, content: @Composable () -> Unit) {
            val latest = rememberUpdatedState(content)
            DisposableEffect(slot, diameter) {
                slot.value = Face(diameter, latest)
                onDispose { slot.value = null }
            }
        }
    }

    private class Button(
        val role: TransportRole, val full: Boolean, val restart: Boolean,
        val iconRatio: Float
    ) {
        var bounds by mutableStateOf<Rect?>(null)
        val face = mutableStateOf<Face?>(null)
    }

    private val buttons = mutableStateListOf<Button>()
    private val moving by derivedStateOf { progress.value > 0f && progress.value < 1f }

    private fun find(role: TransportRole, full: Boolean) =
        buttons.singleOrNull { it.role == role && it.full == full }

    private fun Button.ready() = face.value != null && bounds != null

    // A phone has no previous button in its mini bar. That one grows out of the play button.
    // Never pair a disabled slot, a device picker or a restart action with a different command.
    private fun linked(role: TransportRole): Boolean {
        val full = find(role, true) ?: return false
        if (!full.ready()) return false
        val mini = find(role, false) ?: return role == TransportRole.PREVIOUS
        return mini.ready() && mini.restart == full.restart
    }

    @Composable
    fun endpoint(role: TransportRole, full: Boolean, restart: Boolean, iconRatio: Float): Link {
        val button = remember(this, role, full, restart, iconRatio) {
            Button(role, full, restart, iconRatio)
        }
        DisposableEffect(button) {
            buttons.add(button)
            onDispose { buttons.remove(button) }
        }
        val surface = Modifier.onGloballyPositioned {
            button.bounds = Rect(it.positionInRoot(), it.size.toSize()).takeUnless { r -> r.isEmpty }
        }.drawWithContent {
            if (!moving || !linked(TransportRole.PLAY) || !linked(role)) drawContent()
        }
        // A step icon is 24dp in the bar and 29dp in the full player, even though both
        // hit targets are 48dp. Match the glyphs as well as the rims before blending.
        val symbol = Modifier.graphicsLayer {
            if (moving && linked(TransportRole.PLAY) && linked(role)) {
                val from = find(role, false)?.iconRatio ?: iconRatio
                val to = find(role, true)?.iconRatio ?: iconRatio
                scaleX = (from + (to - from) * progress.value) / iconRatio
                scaleY = scaleX
            }
        }
        return Link(surface, symbol, button.face)
    }

    /** The outer controls land later; reversing the same fraction makes them leave first. */
    @Composable
    fun landing(side: Float, start: Float): Modifier {
        val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -side else side
        return Modifier.graphicsLayer {
            val arrived = motionBand(progress.value, start, .98f)
            val remaining = 1f - arrived
            alpha = arrived
            translationX = -direction * 16.dp.toPx() * remaining
            translationY = 10.dp.toPx() * remaining
            scaleX = 1f - .14f * remaining
            scaleY = scaleX
        }
    }

    @Composable
    fun Overlay(labels: PlayerLabelMotion?, cover: PlayerCoverMotion?) {
        val controlMask = remember { Path() }
        var origin by remember { mutableStateOf(Offset.Zero) }
        Canvas(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
            if (!moving) return@Canvas
            val t = progress.value
            val bend = labels?.bend(cover, t, railOnly = true) ?: Offset.Zero
            val stageOrigin = origin - bend
            if (!linked(TransportRole.PLAY)) {
                timeline.paint(this, stageOrigin)
                return@Canvas
            }
            val from = find(TransportRole.PLAY, false)?.bounds ?: return@Canvas
            val to = find(TransportRole.PLAY, true)?.bounds ?: return@Canvas
            controlMask.reset()
            for (role in TransportRole.entries) {
                if (!linked(role)) continue
                val mini = find(role, false)
                val full = find(role, true) ?: continue
                val rect = transportFrame(role, mini?.bounds, full.bounds ?: continue, from, to, t, popIn, density)
                    .translate(-stageOrigin)
                val visibility = transportAlpha(role, mini != null, t)
                if (visibility > .08f) controlMask.addOval(rect)
            }
            // Don't let the travelling stroke show through the translucent play/skip keys.
            clipPath(controlMask, ClipOp.Difference) { timeline.paint(this, stageOrigin) }
        }
        if (!moving || !linked(TransportRole.PLAY)) return
        val from = find(TransportRole.PLAY, false)?.bounds ?: return
        val to = find(TransportRole.PLAY, true)?.bounds ?: return
        for (role in TransportRole.entries) {
            if (!linked(role)) continue
            val mini = find(role, false)
            val full = find(role, true) ?: continue
            val end = full.bounds ?: continue
            // Keep layout stable while the pointer moves. Only the transform and opacity change.
            for (button in listOfNotNull(mini, full)) {
                val face = button.face.value ?: continue
                key(button) {
                    Box(Modifier.size(face.diameter).graphicsLayer {
                        val t = progress.value
                        val bend = labels?.bend(cover, t, railOnly = true) ?: Offset.Zero
                        val rect = transportFrame(role, mini?.bounds, end, from, to, t, popIn, density)
                        translationX = rect.center.x - origin.x + bend.x - size.width * .5f
                        translationY = rect.center.y - origin.y + bend.y - size.height * .5f
                        scaleX = rect.width / size.width
                        scaleY = rect.height / size.height
                        val mix = if (mini != null) transportMix(t) else 1f
                        alpha = if (button.full) transportAlpha(role, mini != null, t) * mix else 1f - mix * mix
                    }, contentAlignment = androidx.compose.ui.Alignment.Center) {
                        face.draw.value()
                    }
                }
            }
        }
    }
}
