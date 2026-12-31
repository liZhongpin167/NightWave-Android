package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.sync.*
import io.github.lizhongpin167.nightwave.unified.QQPlaylist

@Composable private fun Platform.migrationName() = when (this) {
    Platform.QQ -> word(R.string.sync_qq)
    Platform.KUGOU -> word(R.string.kg_title)
    Platform.SPOTIFY -> "Spotify"
    Platform.LOCAL -> word(R.string.sync_local)
}

@Composable private fun MigrationHint(value: String) {
    Text(value, fontSize = 13.sp, lineHeight = 20.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable private fun MigrationPanel(content: @Composable ColumnScope.() -> Unit) {
    Panel {
        Column(Modifier.fillMaxWidth().padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable private fun MigrationButton(
    title: String, click: () -> Unit, modifier: Modifier = Modifier.fillMaxWidth(),
    enabled: Boolean = true, tonal: Boolean = false
) {
    NightButton(click, modifier.heightIn(min = 48.dp), enabled = enabled, tonal = tonal,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
        Text(title, textAlign = TextAlign.Center)
    }
}

@Composable private fun AccountImage(platform: Platform, account: MigrationAccount?) {
    val size = Modifier.size(36.dp)
    if (account == null || account.avatar.isBlank()) {
        val icon = when (platform) {
            Platform.QQ -> R.drawable.qq_wave
            Platform.KUGOU -> R.drawable.kg_tide
            Platform.SPOTIFY -> R.drawable.spotify_icon
            Platform.LOCAL -> R.drawable.nw_device
        }
        Image(painterResource(icon), null, size.clip(CircleShape))
    } else {
        // Portrait cache namespaces differ from the IDs used for migration requests.
        val owner = when (platform) {
            Platform.QQ -> account.owner
            Platform.KUGOU -> "kugou:native"
            Platform.SPOTIFY -> "spotify:${account.owner}"
            Platform.LOCAL -> "local"
        }
        AccountPortrait(owner, account.avatar, size)
    }
}

@Composable private fun AccountLine(
    platform: Platform, account: MigrationAccount?, selected: Boolean = false,
    collection: String? = null, scanned: Int? = null
) {
    val service = platform.migrationName()
    val name = account?.name.orEmpty()
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        AccountImage(platform, account)
        Column(Modifier.weight(1f)) {
            Text(name.ifBlank { service }, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                maxLines = if (collection == null) 1 else 2, overflow = TextOverflow.Ellipsis)
            val detail = when {
                collection != null -> if (name.isBlank()) collection else "$service · $collection"
                account == null -> word(R.string.migration_offline)
                else -> service.takeIf { name.isNotBlank() }
            }
            if (detail != null) Text(detail, fontSize = 13.sp, lineHeight = 18.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (scanned != null) {
                val status = if (scanned < 0) word(R.string.migration_scanning)
                    else language().res.getString(R.string.migration_scanned, scanned)
                Text(status, color = Accent, fontSize = 13.sp, lineHeight = 18.sp)
            }
        }
        if (selected) Icon(Icons.Outlined.Check, null, Modifier.size(20.dp))
    }
}

@Composable private fun PlatformChoice(state: MigrationState, from: Boolean) {
    val selected = if (from) state.source else state.target
    Text(word(if (from) R.string.migration_from else R.string.migration_to), fontWeight = FontWeight.SemiBold)
    for (platform in migrationPlatforms) {
        if (!from && platform == state.source) continue
        val account = state.accounts[platform]
        val active = selected == platform && account != null
        WaveFilterChip(active, { state.select(platform, from) }, {
            AccountLine(platform, account, selected = active)
        }, Modifier.fillMaxWidth(), enabled = !state.busy && account != null)
    }
}

@Composable private fun ListChoice(list: QQPlaylist?, state: MigrationState) {
    WaveTextButton({ state.choosePlaylist(list) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
        val count = if (list != null && list.count >= 0) " · " + list.count else ""
        Text((list?.name ?: word(R.string.migration_likes)) + count, Modifier.weight(1f),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (list == state.playlist) Icon(Icons.Outlined.Check, null, Modifier.size(20.dp), tint = Accent)
    }
}

@Composable private fun MigrationForm(state: MigrationState) {
    MigrationPanel {
        PlatformChoice(state, true)
        if (state.source == Platform.QQ && Platform.QQ in state.accounts) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(state.playlist?.name ?: word(R.string.migration_likes), Modifier.weight(1f),
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                MigrationButton(word(R.string.migration_lists), state::browse, Modifier.weight(1f),
                    enabled = !state.busy, tonal = true)
            }
        }
        Rule()
        PlatformChoice(state, false)
        MigrationHint(word(R.string.migration_help))
        if (!state.busy) {
            if (state.accounts.size < 2) Text(word(R.string.migration_login), color = Accent, fontSize = 14.sp)
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val cell = Modifier.weight(1f).fillMaxHeight()
                MigrationButton(word(R.string.migration_preview), state::preview, cell, enabled = state.canRead)
                MigrationButton(word(R.string.migration_refresh), state::refresh, cell, tonal = true)
            }
        }
    }
}

private fun MigrationStatus.label(state: MigrationState) = when (this) {
    MigrationStatus.READY -> if (state.ready > 0) R.string.migration_ready else R.string.migration_waiting
    MigrationStatus.ADDED -> R.string.kg_added
    MigrationStatus.PRESENT -> R.string.kg_present
    MigrationStatus.DUPLICATE -> R.string.migration_duplicate
    MigrationStatus.MISSING -> R.string.sync_missing
    MigrationStatus.AMBIGUOUS -> R.string.migration_ambiguous
    MigrationStatus.FAILED -> R.string.migration_failed
    // A request is marked UNKNOWN before dispatch in case cancellation races its receipt.
    MigrationStatus.UNKNOWN -> if (state.operation == R.string.migration_writing) R.string.migration_writing else R.string.sync_unknown
    MigrationStatus.CHANGED -> R.string.migration_changed
}

@Composable private fun MigrationRoute(state: MigrationState) {
    val likes = word(R.string.migration_likes)
    MigrationPanel {
        AccountLine(state.source, state.accounts[state.source],
            collection = state.playlist?.name ?: likes, scanned = state.sourceCount)
        Icon(Icons.Outlined.ArrowDownward, word(R.string.migration_to),
            Modifier.padding(start = 8.dp).size(20.dp), tint = Accent)
        AccountLine(state.target, state.accounts[state.target],
            collection = likes, scanned = state.targetCount)
    }
}

@Composable private fun Summary(state: MigrationState, onBack: () -> Unit) {
    val res = language().res
    val counts = state.rows.groupingBy { it.status }.eachCount()
    MigrationPanel {
        if (state.rows.isEmpty()) MigrationHint(word(R.string.migration_empty))
        else {
            Text(res.getString(R.string.migration_total, state.rows.size), fontWeight = FontWeight.SemiBold)
            for (status in MigrationStatus.entries) {
                val count = counts[status] ?: continue
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(word(status.label(state)), Modifier.weight(1f), fontSize = 14.sp)
                    Text(count.toString(), fontWeight = FontWeight.SemiBold, color = Accent)
                }
            }
        }
        if (state.unavailable > 0) MigrationHint(res.getString(R.string.migration_unavailable, state.unavailable))
        if (!state.busy && !state.paused) {
            if (state.ready > 0) {
                MigrationHint(word(R.string.migration_review))
                val action = if (state.resumedWrite) R.string.migration16_more else R.string.migration_start
                MigrationButton(res.getString(action, state.ready), state::submit)
            }
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val cell = Modifier.weight(1f).fillMaxHeight()
                MigrationButton(word(R.string.migration_reset), state::clearPreview, cell, tonal = true)
                MigrationButton(word(R.string.done), onBack, cell, tonal = true)
            }
        }
    }
}

private fun Recording.detail(): String {
    val time = if (ms > 0L) "%d:%02d".format(ms / 60000L, (ms / 1000L) % 60) else ""
    return listOf(title, artists, album, time).filter { it.isNotBlank() }.joinToString(" · ")
}

@Composable internal fun MigrationPage(onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as NightWaveApp
    val state = app.migrationState
    LaunchedEffect(state) { state.attach() }
    val list = rememberLazyListState()
    val operation = state.operation
    val notice = state.notice
    LaunchedEffect(state.busy, state.reviewed, state.paused) { list.scrollToItem(0) }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(start = 20.dp, end = 20.dp,
        top = 12.dp, bottom = 28.dp + LocalLibraryBottomPadding.current),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (operation != 0) item {
            MigrationPanel {
                // Scanning reports completed libraries; matching and saving report songs.
                val scanning = operation == R.string.migration_scanning
                val total = if (scanning) 2 else state.total
                val processed = if (scanning) {
                    (if (state.sourceCount >= 0) 1 else 0) + (if (state.targetCount >= 0) 1 else 0)
                } else state.processed
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val count = if (total > 0) " · $processed/$total" else ""
                    Text(word(operation) + count, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    if (operation != R.string.migration_reading)
                        WaveTextButton(state::cancel) { Text(word(R.string.migration16_pause)) }
                }
                if (total == 0 || scanning && processed == 0) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { processed.toFloat() / total },
                    modifier = Modifier.fillMaxWidth())
            }
        }
        if (notice != 0) item { Text(word(notice), color = Accent) }
        if (state.paused && !state.busy) item {
            MigrationPanel {
                if (state.total > 0) Text(word(R.string.kg20_paused) + " · " + state.processed + "/" + state.total)
                MigrationButton(word(R.string.migration16_resume), state::resumeSaved)
                MigrationButton(word(R.string.migration16_discard), state::clearPreview, tonal = true)
            }
        }
        if (state.reviewed || operation == R.string.migration_scanning || operation == R.string.migration_matching ||
            operation == R.string.migration16_wait || state.paused && state.sourceCount >= 0) {
            item { MigrationRoute(state) }
        } else if (!state.paused && (!state.busy || state.accounts.isNotEmpty())) item { MigrationForm(state) }
        if (state.reviewed) {
            item { Summary(state, onBack) }
            items(state.rows) { row ->
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(row.source.song.detail(), fontSize = 15.sp)
                    row.target?.let { MigrationHint("→ " + it.song.detail()) }
                    Text(word(row.status.label(state)), fontSize = 13.sp, color = Accent)
                    Rule()
                }
            }
        }
    }
    state.playlists?.let { lists ->
        VoyageDialog({ state.playlists = null }, title = { Text(word(R.string.migration_lists)) }, text = {
            LazyColumn {
                if (state.incomplete) item { MigrationHint(word(R.string.migration_partial)) }
                item { ListChoice(null, state) }
                items(lists) { ListChoice(it, state) }
            }
        }, confirmButton = {
            WaveTextButton({ state.playlists = null }) { Text(word(R.string.cancel)) }
        })
    }
}
