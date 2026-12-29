package io.github.lizhongpin167.nightwave.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private object OpenLocalFont : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>) =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

@Composable internal fun DisplayFontPanel(fonts: FontSettings) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var writing by remember { mutableStateOf(false) }
    var message by remember { mutableIntStateOf(0) }
    var target by rememberSaveable { mutableStateOf<FontScript?>(null) }
    var confirm by remember { mutableStateOf(false) }

    fun save(script: FontScript?, choice: FontChoice = FontChoice.DEFAULT, uri: Uri? = null) {
        if (writing) return
        writing = true
        message = 0
        scope.launch {
            try {
                changeFont(app, script, choice, uri)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                message = if (uri != null) R.string.font_import_failed else R.string.font_save_failed
            } finally {
                writing = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(OpenLocalFont) { uri ->
        val script = target
        target = null
        if (uri != null && script != null) save(script, uri = uri)
    }
    fun pick(script: FontScript) {
        target = script
        message = 0
        try {
            // Some document providers use a generic binary MIME for TTF/OTF.
            picker.launch(arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/x-font-otf",
                "application/x-font-truetype", "application/x-font-opentype", "application/vnd.ms-opentype",
                "application/font-sfnt", "application/octet-stream"))
        } catch (_: RuntimeException) {
            target = null
            message = R.string.font_picker_failed
        }
    }

    PreferenceGroup(word(R.string.font_display)) {
        Text(word(R.string.font_preview), Modifier.padding(vertical = 10.dp),
            fontSize = 21.sp, lineHeight = 29.sp, fontWeight = FontWeight.Medium)
        val choices = LocalDisplayFonts.current
        FontRow(FontScript.CHINESE, fonts.chinese, !writing, { save(FontScript.CHINESE, it) }) {
            pick(FontScript.CHINESE)
        }
        FontRow(FontScript.ENGLISH, fonts.english, !writing, { save(FontScript.ENGLISH, it) }) {
            pick(FontScript.ENGLISH)
        }
        val warning = if (message != 0) message else if (choices.unavailable) R.string.font_unavailable else 0
        if (warning != 0) Text(word(warning), color = MaterialTheme.colorScheme.error,
            fontFamily = FontFamily.SansSerif, fontSize = 13.sp, lineHeight = 18.sp)
        Text(word(R.string.font_hint), fontSize = 12.sp, lineHeight = 18.sp,
            color = MaterialTheme.colorScheme.onBackground.copy(alpha = .65f))
        WaveTextButton({
            if (fonts.chinese.localId.isEmpty() && fonts.english.localId.isEmpty()) save(null)
            else confirm = true
        }, enabled = !writing && fonts != FontSettings()) {
            // Always leave a readable escape route even with an unusual symbol font installed.
            Text(word(R.string.font_reset), fontFamily = FontFamily.SansSerif)
        }
    }
    if (confirm) CompositionLocalProvider(LocalDisplayFonts provides DisplayFonts()) {
        VoyageDialog({ confirm = false },
            title = { Text(word(R.string.font_reset)) },
            text = { Text(word(R.string.font_reset_confirm)) },
            confirmButton = { WaveTextButton({ confirm = false; save(null) }) { Text(word(R.string.font_reset)) } },
            dismissButton = { WaveTextButton({ confirm = false }) { Text(word(R.string.cancel)) } })
    }
}

@Composable private fun FontRow(
    script: FontScript, selection: FontSelection, enabled: Boolean, select: (FontChoice) -> Unit, onImport: () -> Unit
) {
    var open by remember { mutableStateOf(false) }
    val chinese = script == FontScript.CHINESE
    val res = language().res
    val options = buildList {
        add(FontChoice.DEFAULT to res.getString(R.string.font_default))
        add(FontChoice.SYSTEM to res.getString(R.string.font_system))
        add(FontChoice.SERIF to res.getString(R.string.font_serif))
        if (!chinese) {
            add(FontChoice.UBUNTU to "Ubuntu")
            add(FontChoice.MONO to res.getString(R.string.font_mono))
        }
        if (selection.localId.isNotEmpty()) add(FontChoice.LOCAL to
            selection.label.ifBlank { res.getString(R.string.font_local) })
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween) {
        Text(word(if (chinese) R.string.font_chinese else R.string.font_english),
            Modifier.weight(.4f), fontWeight = FontWeight.Medium)
        Box(Modifier.weight(.6f, fill = false)) {
            WaveTextButton({ open = true }, enabled = enabled) {
                Text(options.firstOrNull { it.first == selection.choice }?.second ?: options.first().second,
                    Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                MenuArrow(open)
            }
            WaveMenu(open, { open = false }) {
                options.forEach { (face, label) ->
                    MenuChoice({ Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        { open = false; select(face) }, checked = face == selection.choice)
                }
                MenuChoice({ Text(word(R.string.font_import)) }, { open = false; onImport() })
            }
        }
    }
}
