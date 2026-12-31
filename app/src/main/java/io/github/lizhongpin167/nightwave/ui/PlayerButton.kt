package io.github.lizhongpin167.nightwave.ui

import kotlinx.coroutines.launch
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
internal fun PlayerButton(
    icon: ImageVector,
    label: String,
    motion: Boolean,
    onClick: () -> Unit,
    background: Color = Color.Transparent,
    foreground: Color = MaterialTheme.colorScheme.onBackground,
    state: String? = null,
    size: Dp = 48.dp,
    iconSize: Dp = 24.dp,
    enabled: Boolean = true,
    cue: TouchCue = TouchCue.Tap,
    trackKey: Any? = null,
    modifier: Modifier = Modifier,
    transport: PlayerTransportMotion.Link? = null
) {
    val lightGlass = isLightGlass()
    val spokenLabel=displayLabel(label)
    val spokenState=state?.let { displayLabel(it) }
    val glass = !LocalMiuix.current
    val nested = LocalSurfacePress.current
    val touch = LocalTouch.current
    val pulse = rememberWaterTap()
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val focused by interactions.collectIsFocusedAsState()
    val timing = LocalNightMotion.current
    // Do not celebrate initial library sync, a failed request, or a different track.
    val heartTap = remember(trackKey) { longArrayOf(0L) }
    val celebrate = remember(trackKey, icon) {
        icon == WaveIcons.Favorite && android.os.SystemClock.elapsedRealtime() < heartTap[0]
    }
    if (icon == WaveIcons.Favorite) androidx.compose.runtime.SideEffect { heartTap[0] = 0L }
    val press = animateFloatAsState(if (pressed) 1f else 0f,
        timing.transition(if (!motion) 0 else if (pressed) NightMotion.PRESS else 180), label = "button press")

    val face: @Composable () -> Unit = {
        val symbol = transport?.symbol ?: Modifier
        Box(
            Modifier.size(if(glass) size else size - 4.dp).graphicsLayer {
                scaleX = 1f - (if(glass) 0f else .10f) * press.value
                scaleY = scaleX
            }.playerRefraction(press, enabled && glass)
                .actionGlass(enabled = enabled, intensity = if (nested) .69f else 1f).drawBehind {
                val fill=if(glass && !lightGlass && background==Color.Transparent) foreground.copy(alpha=.065f) else background
                drawCircle(lerp(fill, foreground, if (nested) 0f else .14f * press.value))
                if (focused) drawCircle(foreground, radius = this.size.minDimension / 2 - .5.dp.toPx(),
                    style = Stroke(1.dp.toPx()))
            },
            contentAlignment = Alignment.Center
        ) {
            when (icon) {
                WaveIcons.Pause, WaveIcons.PlayArrow ->
                    TideTransport(icon == WaveIcons.Pause, foreground, iconSize, motion, symbol)
                WaveIcons.FavoriteBorder, WaveIcons.Favorite -> androidx.compose.runtime.key(trackKey) {
                    TideHeart(icon == WaveIcons.Favorite, foreground, iconSize, motion, celebrate)
                }
                else -> Crossfade(icon, animationSpec = timing.transition(if (motion) 125 else 0), label = "button symbol") {
                    Icon(it, contentDescription = null, modifier = symbol.size(iconSize), tint = foreground)
                }
            }
        }
    }
    transport?.mirror(size, face)
    Box(
        modifier.then(transport?.surface ?: Modifier).size(size)
            .then(if(enabled) Modifier.fluid() else Modifier).clip(CircleShape).waterTap(pulse, foreground)
            .clickable(interactionSource = interactions, indication = null, enabled = enabled,
                role = Role.Button, onClick = {
                    if (!nested && motion && timing.enabled) scope.launch { pulse.pulse() }
                    if (icon == WaveIcons.FavoriteBorder) heartTap[0] = android.os.SystemClock.elapsedRealtime() + 8000L
                    touch.play(cue)
                    onClick()
                })
            .semantics {
                contentDescription = spokenLabel
                if (spokenState != null) stateDescription = spokenState
            },
        contentAlignment = Alignment.Center
    ) { face() }
}
