package io.github.lizhongpin167.nightwave.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.LyricTagFolders
import io.github.lizhongpin167.nightwave.data.MusicFiles
import io.github.lizhongpin167.nightwave.data.TagStatus

private object WriteFolder : ActivityResultContracts.OpenDocumentTree() {
    override fun createIntent(context: Context, input: Uri?): Intent =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
}

@Composable internal fun LyricWriteOption(layers: LyricDisplay) {
    val context = LocalContext.current.applicationContext
    var folders by remember { mutableStateOf(emptyList<String>()) }
    var managing by rememberSaveable { mutableStateOf(false) }
    var pendingEnable by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var denied by remember { mutableStateOf(false) }
    fun refresh() { folders = LyricTagFolders.active(context).keys.sorted() }
    LifecycleResumeEffect(context) {
        refresh()
        onPauseOrDispose { }
    }
    val picker = rememberLauncherForActivityResult(WriteFolder) { uri ->
        val enable = pendingEnable
        pendingEnable = null
        if (uri != null && enable != null && (enable || layers.writeTags)) {
            denied = !LyricTagFolders.add(context, uri)
            refresh()
            if (!denied && folders.isNotEmpty()) {
                (context as? NightWaveApp)?.deferredTags?.lastResult?.compareAndSet(TagStatus.PERMISSION, null)
                if (enable) layers.writeAiTags(true)
            }
        }
    }
    fun choose(enable: Boolean) {
        if (pendingEnable != null) return
        managing = false
        denied = false
        pendingEnable = enable
        try {
            picker.launch(DocumentsContract.buildDocumentUri(MusicFiles.authority, "primary:Music"))
        } catch (_: RuntimeException) {
            pendingEnable = null
            denied = true
        }
    }
    Option(word(R.string.ai_write_tags), layers.writeTags) { enable ->
        (context as? io.github.lizhongpin167.nightwave.NightWaveApp)?.deferredTags?.lastResult?.value = null
        denied = false
        if (!enable) {
            pendingEnable = null
            layers.writeAiTags(false)
        } else {
            refresh()
            if (folders.isEmpty()) choose(true) else layers.writeAiTags(true)
        }
    }
    if (denied) Text(word(R.string.tag_folder_denied), Modifier.padding(vertical = 4.dp),
        fontSize = 13.sp, color = MaterialTheme.colorScheme.error)
    if (!layers.writeTags) return
    Entry(Icons.Outlined.Folder, word(R.string.tag_folders),
        if (folders.isEmpty()) word(R.string.tag_folder_needed) else folders.size.toString()) {
        if (folders.isEmpty()) choose(false) else managing = true
    }
    if (managing) VoyageDialog(
        onDismissRequest = { managing = false },
        title = { Text(word(R.string.tag_folders)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                folders.forEach { id ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(id, Modifier.weight(1f), fontSize = 14.sp)
                        WaveTextButton({
                            LyricTagFolders.remove(context, id)
                            refresh()
                            if (folders.isEmpty()) {
                                layers.writeAiTags(false)
                                managing = false
                            }
                        }) { Text(word(R.string.remove)) }
                    }
                }
            }
        },
        confirmButton = { WaveTextButton({ choose(false) }) { Text(word(R.string.tag_add_folder)) } },
        dismissButton = { WaveTextButton({ managing = false }) { Text(word(R.string.done)) } }
    )
}
