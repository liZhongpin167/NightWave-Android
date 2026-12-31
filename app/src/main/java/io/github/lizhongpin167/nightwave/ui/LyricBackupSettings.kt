package io.github.lizhongpin167.nightwave.ui

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.os.ParcelFileDescriptor
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.LyricBackups
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private object SaveAudioCopy : ActivityResultContracts.CreateDocument("application/octet-stream") {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true).apply {
            type = when (input.substringAfterLast('.').lowercase()) {
                "flac" -> "audio/flac"
                "mp3" -> "audio/mpeg"
                "m4a" -> "audio/mp4"
                "ogg" -> "audio/ogg"
                "opus" -> "audio/opus"
                else -> "application/octet-stream"
            }
        }
}

// Remains accessible with both AI and tag writing disabled. Do not reopen the
// original URI: it may now identify a different recording.
@Composable internal fun LyricBackupSettings() {
    val app = LocalContext.current.applicationContext
    val home = remember(app) { app.noBackupFilesDir.resolve("lyrics-write") }
    val revision by LyricBackups.revision.collectAsStateWithLifecycle()
    var entries by remember { mutableStateOf(emptyList<LyricBackups.Item>()) }
    var open by rememberSaveable { mutableStateOf(false) }
    var id by rememberSaveable { mutableStateOf("") }
    var digest by rememberSaveable { mutableStateOf("") }
    var notice by remember { mutableIntStateOf(0) }
    var working by remember { mutableStateOf(false) }
    val busy = working || id.isNotEmpty()
    val scope = rememberCoroutineScope()

    LaunchedEffect(home, revision) {
        try {
            entries = withContext(Dispatchers.IO) { LyricBackups.list(home) }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { notice = R.string.lyric_backup_error }
    }

    fun perform(block: suspend () -> Unit) {
        working = true
        notice = R.string.lyric_backup_busy
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                id = ""
                digest = ""
                notice = R.string.lyric_backup_error
            } finally { working = false }
        }
    }
    val picker = rememberLauncherForActivityResult(SaveAudioCopy) { uri ->
        val selection = id
        val sha = digest
        id = ""
        digest = ""
        notice = 0
        if (uri != null && selection.isNotEmpty() && sha.isNotEmpty()) perform {
            withContext(Dispatchers.IO) {
                require(uri.scheme == ContentResolver.SCHEME_CONTENT && !uri.authority.isNullOrBlank())
                val resolver = app.contentResolver
                LyricBackups.export(home, selection, sha, writeNew = { stream ->
                    // "rw" never requests truncation. Refuse an existing nonempty
                    // document or a provider that cannot verify the destination.
                    val fd = checkNotNull(resolver.openFileDescriptor(uri, "rw"))
                    ParcelFileDescriptor.AutoCloseOutputStream(fd).use { output ->
                        check(fd.statSize == 0L && output.channel.size() == 0L)
                        stream.copyTo(output, 65536)
                        output.channel.force(true)
                    }
                }, readBack = { checkNotNull(resolver.openInputStream(uri)) })
            }
            notice = R.string.lyric_backup_saved
        }
    }
    if (entries.isEmpty() && !open && notice == 0) return
    Rule()
    Entry(Icons.Outlined.Restore, word(R.string.lyric_backup_title), entries.size.toString()) {
        open = true
    }
    if (!open) return
    VoyageDialog(onDismissRequest = { if (!busy) open = false }, denseGlass = true,
        title = { Text(word(R.string.lyric_backup_title)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth()) {
                item {
                    Text(word(R.string.lyric_backup_detail), style = MaterialTheme.typography.bodyMedium)
                    if (notice != 0) Text(word(notice), Modifier.padding(top = 8.dp),
                        color = if (notice == R.string.lyric_backup_error) MaterialTheme.colorScheme.error else Accent)
                }
                items(entries, key = { it.id }) { item ->
                    Spacer(Modifier.height(14.dp))
                    Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(word(if (item.interrupted) R.string.lyric_backup_pending else R.string.lyric_backup_last) +
                        " · " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(item.date)),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    WaveTextButton({
                        if (!working && id.isEmpty()) perform {
                            digest = withContext(Dispatchers.IO) { LyricBackups.pin(home, item) }
                            id = item.id
                            picker.launch("Restore-" + item.name)
                        }
                    }, Modifier.testTag("lyric-backup-save"), enabled = !busy) {
                        Text(word(R.string.lyric_backup_export))
                    }
                }
            }
        }, confirmButton = {
            WaveTextButton({ open = false; notice = 0 }, enabled = !busy) { Text(word(R.string.done)) }
        })
}
