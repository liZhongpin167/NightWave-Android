package io.github.lizhongpin167.nightwave.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.SourceKind
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.lyrics.*
import io.github.lizhongpin167.nightwave.lyrics.ai.recordingScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.update

// Providers disagree about LRC MIME types. Let the user select a single local
// document and enforce extension, encoding, size and lyric content ourselves.
internal object OpenLocalLyrics : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*").putExtra(Intent.EXTRA_LOCAL_ONLY, true)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}

private fun Context.importDocument(uri: Uri): LyricDocument {
    if (uri.scheme != "content" || uri.authority.isNullOrEmpty()) throw LyricImportError(ImportProblem.FORMAT)
    val name = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
        }
    } catch (_: IllegalArgumentException) { null }
      catch (_: UnsupportedOperationException) { null }
    val supported = acceptsLyricDocument(name, null, uri.lastPathSegment) ||
        ('.' !in name.orEmpty() && acceptsLyricDocument(name, contentResolver.getType(uri)))
    if (!supported) throw LyricImportError(ImportProblem.FORMAT)
    return contentResolver.openInputStream(uri)?.use(::validatedDocument)
        ?: throw LyricImportError(ImportProblem.READ)
}

private val session = LyricImportSession()

private suspend fun NightWaveApp.localKey(track: Track): String? {
    if (!track.path.startsWith("content://")) return null
    val source = repository.dao.source(track.sourceId) ?: throw LyricImportError(ImportProblem.ACCOUNT)
    if (source.kind != SourceKind.LOCAL.name) return null
    val key = localImportKey(track, source) ?: throw LyricImportError(ImportProblem.ACCOUNT)
    val current = repository.dao.track(track.id)
    if (current == null || localImportKey(current, source) != key) throw LyricImportError(ImportProblem.ACCOUNT)
    return key
}

internal suspend fun NightWaveApp.savedLocalLyrics(track: Track): LyricResult.Found? {
    if (!track.path.startsWith("content://")) return null
    return withContext(Dispatchers.IO) {
        val key = localKey(track) ?: return@withContext null
        // A newly written bilingual tag or an attached sidecar takes precedence.
        if (lyricContent(track.lyrics) is LyricResult.Found) null else localLyrics.read(key)
    }
}

private suspend fun NightWaveApp.storeImport(track: Track, owner: String, document: LyricDocument) {
    val key = localKey(track)
    if (key == null) {
        // Never persist remote or account-scoped lyrics.
        session.set(owner, document.found)
        lyricImportRevision.update { it + 1 }
        return
    }
    withContext(Dispatchers.IO) {
        try {
            localLyrics.save(key, document)
            lyricImportRevision.update { it + 1 }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { throw LyricImportError(ImportProblem.SAVE) }
    }
}

// Reuse the playback/account identity, not the file name or just title + artist.
private suspend fun NightWaveApp.scopeForImport(track: Track): String = try {
    withContext(Dispatchers.IO) { recordingScope(track) }
} catch (e: CancellationException) { throw e }
catch (_: Exception) { throw LyricImportError(ImportProblem.ACCOUNT) }

@Composable internal fun ImportedLyrics22(
    track: Track, result: LyricResult?, content: @Composable (LyricResult?, (@Composable () -> Unit)?) -> Unit
) {
    val app = LocalContext.current.applicationContext as? NightWaveApp
    if (app == null || track.sourceId == "spotify" || (result != LyricResult.None && result != LyricResult.Unavailable)) {
        content(result, null)
        return
    }
    key(track.sourceId, track.id, track.remoteId, track.duration, track.metadataKey, track.lyricRevision,
        track.size, track.modified, track.scan.takeIf { track.modified <= 0 }) {
        val scope = rememberCoroutineScope()
        val lifecycle = LocalLifecycleOwner.current
        var imported by remember { mutableStateOf<LyricResult.Found?>(null) }
        var pending by remember { mutableStateOf<String?>(null) }
        var busy by remember { mutableStateOf(false) }
        var prompt by remember { mutableStateOf(false) }
        var problem by remember { mutableStateOf<ImportProblem?>(null) }

        val revision by lyricImportRevision.collectAsStateWithLifecycle()
        LaunchedEffect(lifecycle, revision) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                try {
                    if (session.hasEntry) {
                        val owner = app.scopeForImport(track)
                        imported = session.read(owner)
                    }
                    awaitCancellation()
                } catch (_: LyricImportError) {
                    // A signed-out profile may not reuse a previous import.
                } finally {
                    imported = null
                }
            }
        }

        fun applyDocument(expected: String?, read: suspend () -> LyricDocument) {
            busy = true
            scope.launch {
                try {
                    val owner = app.scopeForImport(track)
                    if (expected != null && expected != owner) throw LyricImportError(ImportProblem.ACCOUNT)
                    val document = read()
                    if (owner != app.scopeForImport(track)) throw LyricImportError(ImportProblem.ACCOUNT)
                    app.storeImport(track, owner, document)
                    imported = document.found
                } catch (e: CancellationException) { throw e }
                catch (e: LyricImportError) { problem = e.problem }
                catch (_: Exception) { problem = ImportProblem.READ }
                finally { busy = false }
            }
        }
        // A picker result delivered after a track change or screen recreation
        // has no pending request in the new session and is intentionally ignored.
        val picker = rememberLauncherForActivityResult(OpenLocalLyrics) { uri ->
            val expected = pending
            pending = null
            if (expected != null && uri != null) applyDocument(expected) {
                runInterruptible(Dispatchers.IO) { app.importDocument(uri) }
            }
        }
        fun choose() {
            prompt = false
            if (busy || pending != null) return
            busy = true
            scope.launch {
                try {
                    pending = app.scopeForImport(track)
                    picker.launch(Unit)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    pending = null
                    problem = (e as? LyricImportError)?.problem ?: ImportProblem.READ
                } finally { busy = false }
            }
        }
        val importer: @Composable () -> Unit = {
            Spacer(Modifier.height(12.dp))
            WaveTextButton({ prompt = true }, Modifier.testTag("lyrics-import"),
                enabled = !busy && pending == null) {
                Text(word(if (busy) R.string.import22_loading else R.string.import22_action))
            }
        }
        content(imported ?: result, if (imported == null) importer else null)
        if (prompt) {
            // A URI-only record from an earlier build might belong to a replaced
            // file. Only a deliberate user selection may bind it to this version.
            val legacy by produceState<LyricDocument?>(null) {
                value = try {
                    withContext(Dispatchers.IO) {
                        if (app.localKey(track) == null) null else app.localLyrics.legacyDocument(track.id)
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { null }
            }
            VoyageDialog(onDismissRequest = { prompt = false },
                title = { Text(word(R.string.import22_action)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(word(R.string.import22_explain))
                        legacy?.let { old ->
                            val first = old.found.lines.firstOrNull { it.text.isNotBlank() }?.text
                                ?: old.found.plain.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
                            Text(first, maxLines = 1)
                            WaveTextButton({
                                prompt = false
                                applyDocument(null) {
                                    if (app.localKey(track) == null) throw LyricImportError(ImportProblem.ACCOUNT)
                                    old
                                }
                            }, Modifier.testTag("lyrics-relink-legacy"), enabled = !busy && pending == null) {
                                Text(word(R.string.import22_relink))
                            }
                        }
                    }
                },
                confirmButton = { WaveTextButton({ choose() }) { Text(word(R.string.import22_pick)) } },
                dismissButton = { WaveTextButton({ prompt = false }) { Text(word(R.string.cancel)) } })
        }
        problem?.let { failure ->
            VoyageDialog(onDismissRequest = { problem = null },
                title = { Text(word(R.string.import22_failed)) },
                text = { Text(word(when (failure) {
                    ImportProblem.FORMAT -> R.string.import22_format
                    ImportProblem.SIZE -> R.string.import22_size
                    ImportProblem.EMPTY -> R.string.import22_empty
                    ImportProblem.ACCOUNT -> R.string.import22_account
                    ImportProblem.READ -> R.string.import22_read
                    ImportProblem.SAVE -> R.string.import22_save_failed
                })) },
                confirmButton = { WaveTextButton({ problem = null }) { Text(word(R.string.close_action)) } })
        }
    }
}

// An explicit, per-recording undo belongs in settings, not below the scrolling lyrics.
@Composable internal fun ImportedLyricSettings(model: PlayerModel) {
    val now by model.state.collectAsStateWithLifecycle()
    val rows by model.tracks.collectAsStateWithLifecycle()
    val track = rows?.firstOrNull { it.id == now.id } ?: return
    val app = model.app
    val revision by lyricImportRevision.collectAsStateWithLifecycle()
    key(track.id, track.sourceId, track.path, track.size, track.modified,
        track.scan.takeIf { track.modified <= 0 }, revision) {
        val scope = rememberCoroutineScope()
        var owner by remember { mutableStateOf<String?>(null) }
        var local by remember { mutableStateOf<String?>(null) }
        var prompt by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(false) }
        var failed by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            try {
                val key = app.localKey(track)
                if (key == null && !session.hasEntry) return@LaunchedEffect
                val id = app.scopeForImport(track)
                val present = if (key != null) withContext(Dispatchers.IO) { app.localLyrics.read(key) != null }
                    else session.read(id) != null
                if (present) { local = key; owner = id }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Nothing to offer if the library is unavailable. */ }
        }
        // Avoid a labelled return from Compose's inline key block (invalid R8 bytecode).
        val expected = owner
        if (expected != null) {
            PreferenceGroup(word(R.string.import22_action)) {
                Text(track.title, maxLines = 2)
                WaveTextButton({ prompt = true }, Modifier.testTag("lyrics-remove-import"), enabled = !busy) {
                    Text(word(R.string.import22_remove))
                }
                if (failed) Text(word(R.string.import22_remove_failed))
            }
            if (prompt) VoyageDialog(onDismissRequest = { prompt = false },
                title = { Text(word(R.string.import22_remove)) },
                text = { Text(track.title + "\n" + word(R.string.import22_remove_hint)) },
                dismissButton = { WaveTextButton({ prompt = false }) { Text(word(R.string.cancel)) } },
                confirmButton = { WaveTextButton({
                    prompt = false
                    busy = true
                    scope.launch {
                        try {
                            val key = local
                            if (model.state.value.id != track.id || expected != app.scopeForImport(track) ||
                                app.localKey(track) != key) throw LyricImportError(ImportProblem.ACCOUNT)
                            if (key == null) session.remove(expected)
                            else withContext(Dispatchers.IO) { app.localLyrics.remove(key) }
                            lyricImportRevision.update { it + 1 }
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { failed = true }
                        finally { busy = false }
                    }
                }) { Text(word(R.string.remove)) } })
        }
    }
}
