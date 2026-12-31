package io.github.lizhongpin167.nightwave.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.sync.*

@Composable private fun Platform.label() = when (this) {
    Platform.QQ -> word(R.string.sync_qq)
    Platform.KUGOU -> word(R.string.kg_title)
    Platform.SPOTIFY -> "Spotify"
    Platform.LOCAL -> word(R.string.sync_local)
}

@Composable private fun LikeToggle(title: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f).padding(end = 8.dp))
        WaveSwitch(checked, onChange, Modifier.semantics { contentDescription = title })
    }
}

@Composable internal fun LikeSyncEntry(openSync: () -> Unit) {
    val sync = (LocalContext.current.applicationContext as NightWaveApp).likeSync
    val on by sync.enabled.collectAsState()
    val selected by sync.targets.collectAsState()
    val info = when {
        !on -> word(R.string.sync_off)
        selected.isEmpty() -> word(R.string.likes13_none)
        else -> word(R.string.sync_active)
    }
    Entry(Icons.Outlined.Sync, word(R.string.like_sync), info, openSync)
}

@Composable internal fun LikeSyncPage(openMigration: () -> Unit) {
    val sync = (LocalContext.current.applicationContext as NightWaveApp).likeSync
    val on by sync.enabled.collectAsState()
    val selected by sync.targets.collectAsState()
    val history by sync.history.collectAsState()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(
        start = 20.dp, top = 12.dp, end = 20.dp, bottom = 24.dp + LocalLibraryBottomPadding.current
    )) {
        item(key = "auto") {
            PreferenceGroup(null) {
                LikeToggle(word(R.string.likes13_auto), on, sync::switch)
                Text(word(R.string.sync_help), Modifier.padding(bottom = 4.dp), fontSize = 13.sp,
                    lineHeight = 19.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (on) item(key = "targets") {
            PreferenceGroup(word(R.string.likes13_targets)) {
                for (target in listOf(Platform.QQ, Platform.SPOTIFY, Platform.KUGOU)) {
                    LikeToggle(target.label(), target in selected) { sync.select(target, it) }
                }
                if (selected.isEmpty()) Text(word(R.string.likes13_none), fontSize = 13.sp, color = Accent)
            }
        }
        // A one-time migration is independent of the automatic sync switch.
        item(key = "migration") {
            Spacer(Modifier.height(16.dp))
            val migration = sync.app.migrationState
            val progress = when {
                migration.busy -> word(migration.operation) + if (migration.total > 0)
                    " " + migration.processed + "/" + migration.total else ""
                migration.paused -> word(R.string.migration16_paused) + if (migration.total > 0)
                    " " + migration.processed + "/" + migration.total else ""
                migration.ready > 0 -> word(R.string.migration_ready) + " · " + migration.ready
                migration.notice != 0 -> word(migration.notice)
                migration.reviewed -> language().res.getString(R.string.migration_total, migration.rows.size)
                else -> ""
            }
            Panel { Entry(Icons.Outlined.SwapHoriz, word(R.string.migration_title), progress, openMigration) }
        }
        if (on && history.isNotEmpty()) {
            item(key = "status") {
                Text(word(R.string.sync_status), Modifier.padding(start = 14.dp, top = 20.dp, bottom = 8.dp),
                    fontSize = 14.sp, fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = .6f))
            }
            items(history, key = { it.id }) { task ->
                PreferenceGroup(null) { LikeSyncRecord(task, sync) }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

private fun SyncTask.statusLabel() = when (result) {
    LikeResult.RUNNING -> if (removing) R.string.likes13_removing else R.string.sync_running
    LikeResult.ADDED -> R.string.kg_added
    LikeResult.REMOVED -> R.string.likes13_removed
    LikeResult.PRESENT -> R.string.kg_present
    LikeResult.ABSENT -> R.string.kg_already_absent
    LikeResult.CHOOSE -> R.string.sync_choose
    LikeResult.MISSING -> if (removing) R.string.likes13_remove_missing else R.string.sync_missing
    LikeResult.PERMISSION -> R.string.sync_permission
    LikeResult.FAILED -> if (removing) R.string.likes13_remove_failed else R.string.sync_failed
    LikeResult.UNKNOWN -> if (removing) R.string.likes13_remove_unknown else R.string.sync_unknown
    LikeResult.CHANGED -> R.string.sync_changed
}

@Composable private fun LikeSyncRecord(task: SyncTask, sync: LikeSync) {
    Text(task.song.title + " · " + task.song.artists, fontWeight = FontWeight.Medium)
    Text(task.source.label() + " → " + task.target.label(), Modifier.padding(vertical = 3.dp),
        fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(word(task.statusLabel()), fontSize = 13.sp, color = Accent)
    // A delayed second removal could undo a like the user has since restored.
    if (task.removing) return
    when (task.result) {
        LikeResult.CHOOSE -> {
            if (task.options.isEmpty()) return
            var expanded by remember(task) { mutableStateOf(false) }
            WaveTextButton({ expanded = !expanded }) {
                Text(word(if (expanded) R.string.cancel else R.string.likes19_optional))
            }
            if (!expanded) return
            for (option in task.options) {
                WaveTextButton({ sync.retry(task, option) }, Modifier.fillMaxWidth()) {
                    LikeVersion(option.song)
                }
            }
        }
        LikeResult.FAILED, LikeResult.UNKNOWN, LikeResult.PERMISSION, LikeResult.MISSING ->
            WaveTextButton({ sync.retry(task) }) { Text(word(R.string.kg_retry)) }
        else -> Unit
    }
}

@Composable private fun LikeVersion(song: Recording) {
    val duration = if (song.ms <= 0) "" else "%d:%02d".format(song.ms / 60000, song.ms / 1000 % 60)
    val detail = listOf(song.album, duration).filter { it.isNotBlank() }.joinToString(" · ")
    Column(Modifier.fillMaxWidth()) {
        Text(song.title + " · " + song.artists)
        if (detail.isNotBlank()) Text(detail, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
