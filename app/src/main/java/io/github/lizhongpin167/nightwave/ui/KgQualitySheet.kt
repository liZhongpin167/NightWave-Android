package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.provider.kugou.*
import kotlinx.coroutines.CancellationException

@Composable internal fun KgQualityChip(track: Track) {
    val model = androidx.lifecycle.viewmodel.compose.viewModel<PlayerModel>()
    val source = model.app.kugou
    val reports by source.reports.collectAsStateWithLifecycle()
    val choices by source.selected.collectAsStateWithLifecycle()
    val id = track.id
    val report = reports[id]
    var show by rememberSaveable(id) { mutableStateOf(false) }
    QqQualityBadge(kgBadge(report?.tier) ?: word(R.string.qq_quality_button),
        actionLabel = word(R.string.kg_switch)) { show = true }
    if (!show) return
    val close = { show = false }
    var retry by remember(id) { mutableIntStateOf(0) }
    var tiers by remember(id, retry) { mutableStateOf<List<String>?>(null) }
    LaunchedEffect(id, retry) {
        tiers = try { source.available(id) }
        catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
    }
    WaveSheet(close, frost = true) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(word(R.string.kg_switch), Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 20.sp)
                WaveIconButton(close) { Icon(WaveIcons.Down, word(R.string.close_action)) }
            }
            if (report != null) {
                val rate = if (report.rate >= 10000) report.rate / 1000 else report.rate
                Text(listOfNotNull(word(R.string.kg_playing_quality), kgBadge(report.tier),
                    report.format.uppercase().takeIf { it.isNotBlank() },
                    if (rate > 0) "$rate kbps" else null,
                    if (report.trial) word(R.string.kg_trial) else null).joinToString(" · "),
                    color = MaterialTheme.colorScheme.primary)
                if (report.hit != KgHit.NONE)
                    Text(word(if (report.hit == KgHit.FULL) R.string.kg_cached else R.string.kg_partial))
            }
            val selected = choices[id]
            val options = listOf<String?>(null) + tiers.orEmpty()
            options.forEach { tier ->
                val title = when (tier) {
                    "STANDARD" -> word(R.string.qq_quality_standard) + " · SD"
                    "EXHIGH" -> word(R.string.qq_quality_high) + " · HQ"
                    "LOSSLESS" -> word(R.string.qq_quality_lossless) + " · SQ"
                    "HI_RES" -> "Hi-Res"
                    else -> word(R.string.kg_auto)
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).waveClick {
                    if (tier != selected || report == null) model.changeKgQuality(id, tier)
                    close()
                }, verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f))
                    RadioButton(selected == tier, null)
                }
            }
            if (tiers == null) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(word(R.string.kg_probe), Modifier.padding(top = 10.dp))
            } else if (tiers.isNullOrEmpty()) {
                Text(word(R.string.kg_probe_empty))
                WaveTextButton({ retry++ }) { Text(word(R.string.kg_retry)) }
            }
        }
    }
}
