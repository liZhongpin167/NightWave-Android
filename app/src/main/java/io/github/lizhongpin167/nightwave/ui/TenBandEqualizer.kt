package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.*
import kotlin.math.roundToInt

@Composable internal fun TenBandEqualizer(appearance: Appearance, save: (Appearance) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(word(R.string.eq13_title), Modifier.weight(1f), fontWeight = FontWeight.Medium)
        WaveTextButton({ save(appearance.resetEq()) }, enabled = appearance != appearance.resetEq()) {
            Text(word(R.string.reset_eq))
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val scale = LocalDensity.current.fontScale
        val wide = maxWidth / scale >= 610.dp
        val stacked = maxWidth / scale < 244.dp
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            for (group in equalizerHz.chunked(if (wide) 5 else 10)) {
                Column(Modifier.weight(1f)) {
                    for (hz in group) key(hz) {
                        EqSlider(hz, appearance.eqGain(hz), stacked) { save(appearance.withEqGain(hz, it)) }
                    }
                }
            }
        }
    }
}

@Composable private fun EqSlider(hz: Int, saved: Int, stacked: Boolean, save: (Int) -> Unit) {
    var value by remember(saved) { mutableIntStateOf(saved) }
    val name = if (hz >= 1000) "${hz / 1000} kHz" else "$hz Hz"
    val db = if (value > 0) "+$value dB" else "$value dB"
    val colors = MaterialTheme.colorScheme
    val scale = LocalDensity.current.fontScale
    val accent = if (value != 0) colors.primary else colors.onSurface.copy(alpha = .7f)
    val slider: @Composable (Modifier) -> Unit = { modifier ->
        PreferenceSlider(value.toFloat(), { value = it.roundToInt() }, { save(value) },
            -9f..9f, steps = 17, modifier = modifier.semantics {
                contentDescription = name
                stateDescription = db
            })
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(name, if (stacked) Modifier.weight(1f) else Modifier.width(58.dp * scale), fontSize = 13.sp)
        if (!stacked) slider(Modifier.weight(1f))
        Text(db, Modifier.width(54.dp * scale), fontSize = 13.sp, color = accent, textAlign = TextAlign.End)
    }
    if (stacked) slider(Modifier.fillMaxWidth())
}
