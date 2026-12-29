package io.github.lizhongpin167.nightwave.ui

import android.content.ContentResolver
import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID

private const val FONT_LIMIT = 32 * 1024 * 1024
private val fontWrites = Mutex()
private val Context.fontDirectory get() = File(noBackupFilesDir, "display-fonts")

// SAF providers can omit or misreport both MIME type and size. Enforce the limit on the stream.
internal fun copyFont(input: InputStream, output: OutputStream, limit: Int = FONT_LIMIT) {
    require(limit >= 12)
    val signature = DataInputStream(input).readInt()
    require(signature == 0x00010000 || signature == 0x4f54544f || signature == 0x74727565)
    DataOutputStream(output).writeInt(signature)
    val buffer = ByteArray(32 * 1024)
    var remaining = limit - 4
    while (true) {
        val n = input.read(buffer, 0, minOf(buffer.size, remaining + 1))
        if (n < 0) break
        require(n in 1..remaining)
        output.write(buffer, 0, n)
        remaining -= n
    }
    require(limit - remaining >= 12)
}

private fun ContentResolver.label(uri: Uri): String = try {
    query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }.orEmpty().substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[\\p{Cc}\\p{Cf}]"), "").trim().take(64)
} catch (_: Exception) { "" }

private fun loadFamily(file: File): FontFamily {
    require(file.length() in 12L..FONT_LIMIT.toLong())
    return FontFamily(requireNotNull(Typeface.Builder(file).build()))
}

/** A new file per import keeps the old face usable through validation and the DataStore commit.
 *  Only the random identifier is used for paths. Never retain the granted URI or touch the original. */
internal suspend fun changeFont(
    context: Context, script: FontScript?, choice: FontChoice = FontChoice.DEFAULT, document: Uri? = null
) = withContext(Dispatchers.IO) {
    fontWrites.withLock {
        val directory = context.fontDirectory
        var staging: File? = null
        try {
            val imported = document?.let { uri ->
                require(script != null && uri.scheme == ContentResolver.SCHEME_CONTENT)
                check(directory.isDirectory || directory.mkdirs())
                val id = UUID.randomUUID().toString().replace("-", "")
                val file = File(directory, id)
                check(file.createNewFile())
                staging = file
                val resolver = context.contentResolver
                requireNotNull(resolver.openInputStream(uri)).use { input ->
                    file.outputStream().use { copyFont(input, it) }
                }
                loadFamily(file) // Native parser must accept the file before it can become active.
                FontSelection(FontChoice.LOCAL, id, resolver.label(uri))
            }
            ensureActive()
            withContext(NonCancellable) {
                fun select(old: FontSelection) = imported ?: old.copy(choice = choice)
                val saved = Preferences(context).editFonts { current ->
                    when (script) {
                        FontScript.CHINESE -> current.copy(chinese = select(current.chinese))
                        FontScript.ENGLISH -> current.copy(english = select(current.english))
                        null -> FontSettings() // Reset both, including the app's imported copies.
                    }
                }
                staging = null
                // Also collect interrupted imports, never files outside our own directory.
                directory.listFiles()?.forEach { file ->
                    if (localFontId.matches(file.name) && file.name != saved.chinese.localId &&
                        file.name != saved.english.localId && file.isFile) file.delete()
                }
            }
        } finally {
            staging?.delete()
        }
    }
}

private data class ResolvedFont(val face: FontFamily? = null, val unavailable: Boolean = false)

@Composable private fun resolveFont(selection: FontSelection): ResolvedFont = when (selection.choice) {
    FontChoice.DEFAULT -> ResolvedFont()
    FontChoice.SYSTEM -> ResolvedFont(FontFamily.SansSerif)
    FontChoice.SERIF -> ResolvedFont(FontFamily.Serif)
    FontChoice.MONO -> ResolvedFont(FontFamily.Monospace)
    FontChoice.UBUNTU -> ResolvedFont(ubuntu)
    FontChoice.LOCAL -> key(selection.localId) {
        val app = LocalContext.current.applicationContext
        produceState(ResolvedFont(), app) {
            value = withContext(Dispatchers.IO) {
                try {
                    require(localFontId.matches(selection.localId))
                    ResolvedFont(loadFamily(File(app.fontDirectory, selection.localId)))
                } catch (_: Exception) { ResolvedFont(unavailable = true) }
            }
        }.value
    }
}

@Composable internal fun rememberDisplayFonts(settings: FontSettings): DisplayFonts {
    val zh = resolveFont(settings.chinese)
    val en = resolveFont(settings.english)
    return remember(zh, en) { DisplayFonts(zh.face, en.face, zh.unavailable || en.unavailable) }
}
