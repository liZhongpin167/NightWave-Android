package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Appearance
import kotlinx.coroutines.launch

@Composable internal fun EffectsEntry() {
    var open by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Entry(Icons.Outlined.GraphicEq, "播放衔接与音效") { open = true }
    if (!open) return
    val prefs = (LocalContext.current.applicationContext as NightWaveApp).preferences
    val settings by prefs.appearance.collectAsStateWithLifecycle<Appearance?>(null)
    WaveSheet(close = { open = false }, frost = true, reading = true) {
        Column(Modifier.fillMaxWidth().heightIn(max = 690.dp).padding(horizontal = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(word(R.string.effects_scope), Modifier.weight(1f), fontSize = 13.sp, lineHeight = 19.sp)
                WaveTextButton({ open = false }) { Text(word(R.string.done)) }
            }
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                settings?.let { current ->
                    PlaybackEffects(current) { value -> scope.launch { prefs.saveEffects(current, value) } }
                }
            }
        }
    }
}
