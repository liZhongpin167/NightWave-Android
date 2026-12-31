package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics

// Click callbacks cover keyboard and accessibility actions as well as touch.
// The pressure animation must never buzz for disabled or cancelled taps.
@Composable internal fun tapped(action: () -> Unit): () -> Unit {
    val touch = LocalTouch.current
    return { touch.play(); action() }
}

// Material draws its 40dp button / 32dp chip inside the touch target. The glass skin
// spans that full target, so fill its contour here and leave the inner surface clear.
@Composable private fun Modifier.glassSelection(shape: Shape, selected: Boolean, fill: Color) = when {
    selected && isLightGlass() -> background(MaterialTheme.colorScheme.surface, shape)
        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = .16f), shape)
    fill.alpha > 0f -> background(fill, shape)
    else -> this
}

@Composable internal fun WaveTextButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    shape: androidx.compose.ui.graphics.Shape = ButtonDefaults.textShape,
    colors: ButtonColors = ButtonDefaults.textButtonColors(),
    contentPadding: PaddingValues = ButtonDefaults.TextButtonContentPadding,
    selectedGlass: Boolean = false,
    content: @Composable RowScope.() -> Unit
) {
    // Keep the gutter outside the moving surface. Pressing must move the glass
    // and its label as one unit, not move the label inside a stationary rim.
    val miuix = LocalMiuix.current
    val spaced = if (miuix) modifier else modifier.padding(horizontal = 3.dp, vertical = 4.dp)
    val glass = enabled && !miuix
    val surface = if (!glass) spaced else spaced.fluid()
        .glassSelection(shape, selectedGlass, colors.containerColor)
        .actionGlass(shape, intensity = if (LocalSurfacePress.current) .34f else .59f)
    val ink = if (glass && colors.containerColor.alpha > 0f) colors.copy(containerColor = Color.Transparent) else colors
    GlassFeedback(enabled, shape) { state, source ->
        TextButton(tapped(onClick), surface.then(state), enabled = enabled, shape = shape, colors = ink,
            contentPadding = contentPadding, interactionSource = source, content = content)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun GlassFeedback(
    enabled: Boolean, shape: Shape,
    content: @Composable (Modifier, MutableInteractionSource?) -> Unit
) {
    if (LocalMiuix.current || !enabled) {
        content(Modifier, null)
        return
    }
    // The Material state layer is 40dp inside a 48dp glass button. Draw all
    // indications on the glass contour instead, including dark and mono themes.
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val hovered by source.collectIsHoveredAsState()
    val stillPressed = (!LocalNightMotion.current.enabled || LocalSurfacePress.current) &&
        source.collectIsPressedAsState().value
    val tint = MaterialTheme.colorScheme.onSurface
    val state = when {
        focused -> Modifier.border(2.dp, tint.copy(alpha = .78f), shape)
        stillPressed -> Modifier.background(tint.copy(alpha = .14f), shape)
        hovered -> Modifier.background(tint.copy(alpha = .07f), shape)
        else -> Modifier
    }
    CompositionLocalProvider(LocalRippleConfiguration provides null) {
        content(state, source)
    }
}

@Composable internal fun WaveIconButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    quiet: Boolean = false, content: @Composable () -> Unit
) {
    GlassFeedback(enabled, CircleShape) { state, source ->
        val lens = if (source != null && LocalPlayerLens.current != null) {
            val pressed by source.collectIsPressedAsState()
            val force = androidx.compose.animation.core.animateFloatAsState(if (pressed) 1f else 0f,
                LocalNightMotion.current.transition(if (pressed) 80 else 180), label = "icon lens")
            Modifier.playerRefraction(force, enabled)
        } else Modifier
        val surface = if (!enabled || LocalMiuix.current) modifier else modifier.fluid().then(lens)
            .actionGlass(intensity = if (quiet) .16f else if (LocalSurfacePress.current) .46f else .95f)
        IconButton(tapped(onClick), surface.then(state), enabled = enabled,
            interactionSource = source, content = content)
    }
}

// Inset the glass rim, not the hit target. Applies to both ends of a text field.
@Composable internal fun WaveFieldAction(
    onClick: () -> Unit, enabled: Boolean = true, quiet: Boolean = false,
    content: @Composable () -> Unit
) = WaveIconButton(onClick, Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
    enabled = enabled, quiet = quiet, content = content)

// Text-only filters use the same draw order: an opaque selection must not cover the rim.
@Composable internal fun Modifier.filterPill(
    active: Boolean, fill: Color = if (active) Accent else LocalContentColor.current.copy(alpha = .09f)
): Modifier = semantics { selected = active }.clip(CircleShape)
    .background(fill).actionGlass(intensity = if (active) 1f else .62f)

@Composable internal fun WaveFilterChip(
    selected: Boolean, onClick: () -> Unit, label: @Composable () -> Unit,
    modifier: Modifier = Modifier, enabled: Boolean = true
) = GlassFeedback(enabled, CircleShape) { state, source ->
    val scheme = MaterialTheme.colorScheme
    val normal = scheme.onSurface.copy(alpha = .08f)
    val active = scheme.primary.copy(alpha = .21f)
    val glass = enabled && !LocalMiuix.current
    val fill = if (isLightGlass()) Color.Transparent else if (selected) active else normal
    val surface = if (!glass) modifier else modifier.fluid()
        .glassSelection(CircleShape, selected, fill)
        .actionGlass(intensity = if (selected) 1f else .54f)
    FilterChip(
        selected, tapped(onClick), label, surface.then(state),
        enabled = enabled, interactionSource = source, shape = CircleShape, border = null,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = if (glass) Color.Transparent else normal,
            selectedContainerColor = if (glass) Color.Transparent else active,
            selectedLabelColor = scheme.primary
        )
    )
}

@Composable internal fun WaveCheckbox(
    checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true
) {
    val touch = LocalTouch.current
    Checkbox(checked, { touch.play(TouchCue.Tick); onCheckedChange(it) }, modifier, enabled = enabled)
}

// Android dialogs and sheets own a different window from the Activity.
@Composable internal fun WindowTouch(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalTouch provides rememberTouchFeedback(LocalTouchEnabled.current), content = content)
}

/** Shared geometry for both providers. Playback is always owned by the caller. */
@Composable internal fun CollectionButtons(
    play: () -> Unit, shuffle: () -> Unit, modifier: Modifier = Modifier, more: Boolean = false
) {
    Row(modifier.widthIn(max = 380.dp).fillMaxWidth().height(IntrinsicSize.Min),
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val cell = Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp)
        NightButton(play, cell, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
            Text(word(if (more) R.string.s_play else R.string.s_play_all))
        }
        NightButton(shuffle, cell, tonal = true, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
            Text(word(R.string.s_shuffle))
        }
    }
}
