package io.github.lizhongpin167.nightwave.ui

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lladlam.melox.core.music.model.AudioQualityTier
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.provider.qq.*
import kotlin.math.roundToInt

private val AudioQualityTier.label: Int get() = when (this) {
    AudioQualityTier.Standard -> R.string.qq_quality_standard
    AudioQualityTier.High -> R.string.qq_quality_high
    AudioQualityTier.Lossless -> R.string.qq_quality_lossless
    else -> R.string.qq_quality_unknown
}

@Composable internal fun QqQualityChip(track: Track, modifier: Modifier = Modifier) {
    if (!track.sourceId.startsWith(QQ_PREFIX)) return
    val app = LocalContext.current.applicationContext as? NightWaveApp ?: return
    val matches by app.qqMusic.quality.matches.collectAsStateWithLifecycle()
    val match = matches[track.id]
    val tier = match?.matched
    var open by rememberSaveable(track.sourceId) { mutableStateOf(false) }
    val badge = when (tier) {
        AudioQualityTier.Standard -> "SD"
        AudioQualityTier.High -> "HQ"
        AudioQualityTier.Lossless -> "SQ"
        else -> word(R.string.qq_quality_button)
    }
    QqQualityBadge(badge, modifier) { open = true }
    if (open) QqQualitySheet(match) { open = false }
}

@Composable internal fun QqQualityBadge(badge: String, modifier: Modifier = Modifier,
                                        actionLabel: String = word(R.string.qq_quality_label), open: () -> Unit) {
    val touch = LocalTouch.current
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val timing = LocalNightMotion.current
    val press = animateFloatAsState(if (pressed) 1f else 0f,
        timing.transition(if (pressed) NightMotion.PRESS else NightMotion.FAST), label = "quality press")
    val ink = MaterialTheme.colorScheme.onBackground
    // waveClick lights up its entire rectangular receiver. Keep the hit box transparent;
    // only the small capsule inside it owns a visible press state.
    Box(modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
        .clickable(interactionSource = interactions, indication = null, role = Role.Button,
            onClickLabel = actionLabel) { touch.play(); open() },
        contentAlignment = Alignment.Center) {
        Crossfade(badge, animationSpec = timing.transition(150), label = "quality badge",
            modifier = Modifier.graphicsLayer {
                val scale = if (timing.decorative) 1f - .05f * press.value else 1f
                scaleX = scale
                scaleY = scale
            }.clip(CircleShape).drawBehind {
                drawRect(ink.copy(alpha = .09f + .12f * press.value))
            }.padding(horizontal = 9.dp, vertical = 3.dp)) {
            Text(it, color = ink.copy(alpha = .88f), maxLines = 1,
                fontWeight = FontWeight.SemiBold, fontSize = 11.sp, lineHeight = 14.sp)
        }
    }
}

@Composable internal fun QqQualitySheet(match: QqQualityMatch? = null, close: () -> Unit) {
    WaveSheet(close, frost = true) {
        val colors = MaterialTheme.colorScheme
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp)
            .padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(word(R.string.qq_quality_label), Modifier.weight(1f), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                WaveIconButton(close) { Icon(WaveIcons.Down, word(R.string.close_action)) }
            }
            if (match != null) {
                val res = language().res
                val report = if (match.matched == null) word(R.string.qq_quality_unknown)
                else if (match.requested != match.matched)
                    res.getString(R.string.qq_quality_fallback, word(match.requested.label), word(match.matched.label))
                else res.getString(R.string.qq_quality_matched, word(match.matched.label))
                Text(report, color = colors.primary, style = MaterialTheme.typography.bodyMedium)
            }
            QualityChoices(QqNetwork.Wifi, word(R.string.qq_quality_wifi))
            QualityChoices(QqNetwork.Mobile, word(R.string.qq_quality_mobile))
            Text(word(R.string.qq_quality_note), Modifier.padding(top = 18.dp),
                style = MaterialTheme.typography.bodySmall, color = colors.onSurface.copy(alpha = .72f))
        }
    }
}

@Composable private fun QualityChoices(network: QqNetwork, title: String) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var selected by remember(network, context) { mutableStateOf(network.read(context)) }
    Text(title, Modifier.padding(top = 18.dp, bottom = 8.dp), fontWeight = FontWeight.Medium)
    val pick: (AudioQualityTier) -> Unit = { tier ->
        if (selected != tier) {
            network.save(context, tier)
            selected = tier
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Keep the labels legible in split screen or at accessibility font scales.
        val narrow = maxWidth.value / LocalDensity.current.fontScale < 280f
        val shape = if (narrow) waveShape(20.dp) else CircleShape
        val slot = maxWidth / qqTiers.size - 2.dp
        val position = animateFloatAsState(qqTiers.indexOf(selected).toFloat(),
            LocalNightMotion.current.transition(230), label = "quality selection")
        Box(Modifier.fillMaxWidth().background(colors.onSurface.copy(alpha = .07f), shape)
            .padding(3.dp).selectableGroup()) {
            if (!narrow) Box(Modifier.matchParentSize()) {
                Box(Modifier.offset { IntOffset((slot.toPx() * position.value).roundToInt(), 0) }
                    .width(slot).fillMaxHeight()
                    .then(if (LocalMiuix.current) Modifier.clip(shape).background(colors.primary.copy(alpha = .22f))
                        else Modifier.dockLens(shape, 1f, 0f)))
            }
            val choices: @Composable (Modifier) -> Unit = { item ->
                qqTiers.forEach { tier ->
                    val active = selected == tier
                    val fill = if (active && narrow) Modifier.background(colors.primary.copy(alpha = .22f), shape) else Modifier
                    val button = item.then(fill).clip(shape).fluid().selectable(
                        active, role = Role.RadioButton, onClick = tapped { pick(tier) }
                    ).heightIn(min = 48.dp).padding(horizontal = 6.dp, vertical = 6.dp)
                    val format = when (tier) {
                        AudioQualityTier.High -> "320 kbps"
                        AudioQualityTier.Lossless -> "FLAC"
                        else -> "128 kbps"
                    }
                    Column(button, horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center) {
                        Text(word(tier.label), fontSize = 14.sp, lineHeight = 18.sp,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                        Text(format, fontSize = 11.sp, lineHeight = 15.sp,
                            color = colors.onSurface.copy(alpha = .75f))
                    }
                }
            }
            if (narrow) Column { choices(Modifier.fillMaxWidth()) }
            else Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) { choices(Modifier.weight(1f).fillMaxHeight()) }
        }
    }
}
