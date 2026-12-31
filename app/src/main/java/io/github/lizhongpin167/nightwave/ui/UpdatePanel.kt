package io.github.lizhongpin167.nightwave.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import io.github.lizhongpin167.nightwave.BuildConfig
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.Appearance

@Composable private fun UpdateLane.title() = word(when (this) {
    UpdateLane.STABLE -> R.string.release_channel
    UpdateLane.BETA -> R.string.up_beta_channel
    UpdateLane.NIGHTLY -> R.string.up_nightly
})

@Composable internal fun AutomaticUpdateNotice(appearance: Appearance) {
    val client = viewModel<UpdateClient>()
    // MainActivity can stay mounted for days while audio is in the background.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { client.checkFeed(background = true) }
    if (client.automatic && client.update != null) NightWaveTheme(appearance, "") { _, _, _ ->
        UpdateCard(client)
    }
}

@Composable private fun SettingToggle(icon: ImageVector, label: String, value: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 54.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = Accent)
        Text(label, Modifier.weight(1f).padding(start = 13.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), fontSize = 15.sp)
        WaveSwitch(value, change)
    }
}

@Composable internal fun UpdatePanel() {
    val client = viewModel<UpdateClient>()
    var page by rememberSaveable { mutableStateOf("") }
    Column(Modifier.widthIn(max = 490.dp).fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        NightButton({ client.checkFeed(false) }, Modifier.widthIn(min = 196.dp).heightIn(min = 48.dp),
            enabled = !client.busy && client.update == null) {
            Text(word(if (client.busy && client.update == null) R.string.up_checking else R.string.up_check))
        }
        if (client.status != 0 && client.update == null)
            Text(word(client.status), Modifier.padding(top = 10.dp), textAlign = TextAlign.Center, fontSize = 13.sp)
        Spacer(Modifier.height(20.dp))
        Panel {
            Entry(Icons.Outlined.Tune, word(R.string.up_lane), client.lane.title()) {
                if (!client.busy) page = "channel"
            }
            Rule()
            SettingToggle(Icons.Outlined.Sync, word(R.string.up_auto), client.auto, client::automatic)
            Rule()
            SettingToggle(Icons.Outlined.Wifi, word(R.string.up_wifi), client.wifi, client::wireless)
            Rule()
            Entry(Icons.Outlined.History, word(R.string.up_log)) { page = "log" }
        }
    }
    if (!client.automatic && client.update != null) UpdateCard(client)
    if (page == "channel" || page == "log") {
        val back = { page = "" }
        WaveSheet(close = back, frost = true, reading = true) {
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).padding(horizontal = 22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(word(if (page == "channel") R.string.up_lane else R.string.up_log),
                        Modifier.weight(1f), fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    WaveTextButton(back) { Text(word(R.string.done)) }
                }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (page == "channel") {
                        selectableUpdateLanes.forEach { item ->
                            MenuChoice({ Text(item.title()) }, { client.choose(item); back() }, checked = client.lane == item)
                        }
                    } else {
                        ReleaseHistory()
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

@Composable private fun UpdateCard(client: UpdateClient) {
    val item = client.update ?: return
    val verified = client.verifiedApk
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(
        "application/vnd.android.package-archive"), client::export)
    LaunchedEffect(client, client.pendingName) {
        client.launchExport { save.launch(it) }
    }
    WaveSheet(close = client::dismiss, frost = true, reading = true, allowDismiss = { !client.busy }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 12.dp)) {
            Text(word(R.string.up_found), color = Accent, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text("NightWave " + item.version, Modifier.padding(vertical = 6.dp), fontSize = 23.sp,
                lineHeight = 29.sp, fontWeight = FontWeight.Bold)
            Text("Build " + BuildConfig.VERSION_CODE + " → " + item.build + "  ·  " +
                (if (BuildConfig.FORMAL_TRIAL) word(R.string.up_trial) else client.lane.title()) + "  ·  " +
                String.format(java.util.Locale.ROOT, "%.1f MiB", item.bytes / 1048576.0), fontSize = 13.sp)
            Text(if (language().current == Language.ZH) item.notes else item.english,
                Modifier.padding(vertical = 20.dp), lineHeight = 24.sp)
            if (client.status != 0) Text(word(client.status), Modifier.padding(bottom = 12.dp), color = Accent)
            if (verified != null) InstallUpdateButton(verified)
            else NightButton(client::download,
                Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = !client.busy) {
                Text(when {
                    client.progress >= 0 -> client.progress.toString() + "%"
                    client.busy -> word(R.string.up_verifying)
                    else -> word(R.string.up_download)
                })
            }
            Spacer(Modifier.height(12.dp))
            WaveTextButton(client::dismiss, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = !client.busy) {
                Text(word(if (verified != null) R.string.done else R.string.up_later))
            }
        }
    }
}

@Composable private fun ReleaseHistory() {
    val assets = LocalContext.current.assets
    val builtIn = remember(assets) {
        assets.open("release-history.json").bufferedReader().use { releaseNotes(it.readText()) }
    }
    val chinese = language().current == Language.ZH
    val installed = BuildConfig.VERSION_CODE
    val notes = installedNotes(builtIn, installed)
    if (notes.isEmpty()) Text(word(R.string.up_history_empty), Modifier.padding(vertical = 16.dp))
    for (n in notes) {
        val tag = if (n.build == installed) "  ·  " + word(R.string.up_current) else ""
        Text(n.version + "  ·  Build " + n.build + tag, color = Accent,
            fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 16.dp))
        Text(if (chinese) n.zh else n.en, modifier = Modifier.padding(vertical = 10.dp), lineHeight = 23.sp)
    }
}
