package io.github.lizhongpin167.nightwave.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract as Docs
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import androidx.core.content.edit

// Never retry a failed read with the same flags. A write authorization must include both.
internal fun persistTreeAccess(write: Boolean, take: (Int) -> Unit): Boolean = try {
    val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
    take(if (write) read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION else read)
    true
} catch (_: RuntimeException) { false }

private val localVolume = Regex("[A-Za-z0-9_-]+")

private fun validTreeId(id: String): Boolean {
    val volume = id.substringBefore(':', "")
    val path = id.substringAfter(':', "")
    return volume.matches(localVolume) && ':' !in path && '\\' !in path &&
        path.none { it.isISOControl() } && path.split('/').none { it.isBlank() || it == "." || it == ".." }
}

internal fun tagRootFor(id: String, roots: Collection<String>): String? {
    if (!validTreeId(id) || MusicFiles.excluded(id.substringAfter(':'))) return null
    return roots.filter { validTreeId(it) && id.startsWith("$it/") }.maxByOrNull { it.length }
}

// IDs here are decoded DocumentsProvider IDs. Never use a raw filesystem path.
// RELATIVE_PATH can only suggest a candidate. It is not evidence of file identity.
internal fun mediaTagDocument(volume: String, relative: String, name: String, roots: Collection<String>): String? {
    if (!relative.endsWith('/') || '/' in name || volume.isBlank() || volume == "external" || volume == "internal")
        return null
    val expected = if (volume == "external_primary") "primary" else volume
    val device = roots.map { it.substringBefore(':') }.distinct().singleOrNull { it.equals(expected, true) }
        ?: return null
    val id = "$device:$relative$name"
    return id.takeIf { tagRootFor(it, roots) != null }
}

// Android persists grants for downloads and library scans, too. Only opt-in tag folders apply here.
internal object LyricTagFolders {
    private const val FOLDERS = "tag_folders_v1"
    private fun prefs(context: Context) = context.getSharedPreferences("lyric_layers", Context.MODE_PRIVATE)
    private fun selected(context: Context) = prefs(context).getStringSet(FOLDERS, null).orEmpty()
    private fun treeId(uri: Uri): String? {
        if (uri.scheme != "content" || uri.authority != MusicFiles.authority || !Docs.isTreeUri(uri)) return null
        val id = try { Docs.getTreeDocumentId(uri) } catch (_: IllegalArgumentException) { return null }
        return id.takeIf { validTreeId(it) && Docs.buildTreeDocumentUri(MusicFiles.authority, it) == uri }
    }

    private fun grants(context: Context): Map<String, Uri> = try {
        context.contentResolver.persistedUriPermissions.mapNotNull {
            if (!it.isReadPermission || !it.isWritePermission) null
            else treeId(it.uri)?.let { id -> id to it.uri }
        }.toMap()
    } catch (_: RuntimeException) { emptyMap() }

    fun active(context: Context): Map<String, Uri> {
        val ids = selected(context)
        if (ids.isEmpty()) return emptyMap()
        return grants(context).filterKeys { it in ids }
    }

    fun add(context: Context, uri: Uri): Boolean {
        val id = treeId(uri) ?: return false
        if (MusicFiles.excluded(id.substringAfter(':'))) return false
        if (!persistTreeAccess(true) { context.contentResolver.takePersistableUriPermission(uri, it) }) return false
        if (grants(context)[id] != uri) return false
        prefs(context).edit { putStringSet(FOLDERS, selected(context) + id) }
        return true
    }

    fun remove(context: Context, id: String) {
        // The same system tree can still be in use by a library or by Music/NightWave.
        val store = prefs(context)
        store.edit {
            putStringSet(FOLDERS, selected(context) - id)
            putLong("tag_epoch", store.getLong("tag_epoch", 0L) + 1)
        }
    }
}

// Worker only. No UI, IntentSender, write request or path-based writes.
internal fun authorizedTagTarget(context: Context, uri: Uri): Uri? {
    if (uri.scheme != "content") return null
    val trees = LyricTagFolders.active(context)
    if (trees.isEmpty()) return null
    fun document(id: String): Uri? {
        val tree = trees[tagRootFor(id, trees.keys) ?: return null] ?: return null
        return Docs.buildDocumentUriUsingTree(tree, id)
    }
    return try {
        if (uri.authority == MusicFiles.authority) return document(Docs.getDocumentId(uri))
        if (uri.authority != MediaStore.AUTHORITY ||
            !uri.toString().startsWith(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI.toString() + "/") ||
            uri.lastPathSegment?.toLongOrNull() == null) return null
        val mapped = try { MediaStore.getDocumentUri(context, uri) } catch (_: Exception) { null }
        if (mapped?.authority == MusicFiles.authority) return document(Docs.getDocumentId(mapped))
        if (Build.VERSION.SDK_INT < 29) return null
        val resolver = context.contentResolver
        val columns = arrayOf(MediaStore.MediaColumns.VOLUME_NAME, MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DISPLAY_NAME)
        val id = resolver.query(uri, columns, null, null, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            mediaTagDocument(cursor.getString(0).orEmpty(), cursor.getString(1).orEmpty(),
                cursor.getString(2).orEmpty(), trees.keys)
        } ?: return null
        val candidate = document(id) ?: return null
        // Some OEMs cannot produce a document URI. Accept only two simultaneously
        // open regular file descriptors that identify exactly the same inode on the same device.
        resolver.openFileDescriptor(uri, "r")?.use { media ->
            resolver.openFileDescriptor(candidate, "r")?.use { doc ->
                val a = Os.fstat(media.fileDescriptor)
                val b = Os.fstat(doc.fileDescriptor)
                candidate.takeIf { OsConstants.S_ISREG(a.st_mode) && OsConstants.S_ISREG(b.st_mode) &&
                    a.st_ino != 0L && a.st_dev == b.st_dev && a.st_ino == b.st_ino }
            }
        }
    } catch (_: Exception) { null }
}
