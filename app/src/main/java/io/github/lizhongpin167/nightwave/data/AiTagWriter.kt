package io.github.lizhongpin167.nightwave.data

import android.net.Uri
import android.system.Os
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.kyant.taglib.TagLib
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.lyrics.ai.AiTagText
import io.github.lizhongpin167.nightwave.lyrics.ai.fingerprint
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class TagStatus { SKIP, SAVED, PERMISSION, ERROR, RESTORE, RESCAN }

internal object AiTagWriter {
    private val types = setOf("flac", "mp3", "m4a", "ogg", "opus")

    private fun nativeStage(before: File, stage: File, tag: String) {
        before.copyTo(stage, overwrite = true)
        fun fd() = ParcelFileDescriptor.open(stage, ParcelFileDescriptor.MODE_READ_WRITE).detachFd()
        val meta = checkNotNull(TagLib.getMetadata(fd(), true))
        val original = meta.propertyMap.mapValues { it.value.toList() } - "LYRICS"
        val map = meta.propertyMap
        if (map["LYRICS"]?.singleOrNull() == tag) return
        map["LYRICS"] = arrayOf(tag)
        check(TagLib.savePropertyMap(fd(), map))
        val verify = checkNotNull(TagLib.getMetadata(fd(), true))
        check(verify.propertyMap["LYRICS"]?.singleOrNull()?.replace("\r", "") == tag)
        check(verify.propertyMap.mapValues { it.value.toList() } - "LYRICS" == original)
        check(verify.pictures.size == meta.pictures.size)
    }

    // Never interpret a provider's remote id, cache path or URL as a writable file.
    private suspend fun target(app: NightWaveApp, track: Track): Uri? {
        val dao = app.repository.dao
        val row = dao.track(track.id) ?: return null
        if (row.sourceId != track.sourceId || row.path != track.path ||
            row.remoteId != track.remoteId || row.downloadPath != track.downloadPath ||
            MetadataCache.revision(row) != MetadataCache.revision(track) || row.lyrics != track.lyrics) return null
        if (row.downloadPath.isNotBlank()) {
            val uri = Uri.parse(row.downloadPath)
            if (uri.scheme != "content" || uri.authority != MusicFiles.authority) return null
            if (!DocumentsContract.getDocumentId(uri).startsWith("primary:" + MusicFiles.folder + "/")) return null
            return uri
        }
        val source = dao.source(row.sourceId) ?: return null
        if (source.kind != SourceKind.LOCAL.name || row.id != trackId(source.id, row.path)) return null
        val uri = Uri.parse(row.path)
        if (uri.scheme != "content") return null
        if (uri.authority == MediaStore.AUTHORITY && source.root.isEmpty() &&
            row.path.startsWith(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI.toString() + "/") &&
            uri.lastPathSegment?.toLongOrNull() != null) return uri
        if (uri.authority != MusicFiles.authority || !DocumentsContract.isTreeUri(uri)) return null
        val root = Uri.parse(source.root)
        if (root.authority != uri.authority || !DocumentsContract.isTreeUri(root)) return null
        val folder = DocumentsContract.getTreeDocumentId(root)
        return uri.takeIf {
            DocumentsContract.getTreeDocumentId(it) == folder &&
                DocumentsContract.getDocumentId(it).startsWith(folder.trimEnd('/') + "/")
        }
    }

    suspend fun write(app: NightWaveApp, draft: TagDraft, stillEnabled: () -> Boolean): TagStatus =
        withContext(Dispatchers.IO) {
            try {
                LyricBackups.lock.withLock { writeLocked(app, draft, stillEnabled) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: SecurityException) { TagStatus.PERMISSION }
            catch (_: Exception) { TagStatus.ERROR }
        }

    private suspend fun writeLocked(app: NightWaveApp, draft: TagDraft, stillEnabled: () -> Boolean): TagStatus {
        if (!stillEnabled()) return TagStatus.SKIP
        val track = draft.track
        val source = target(app, track) ?: return TagStatus.SKIP
        val uri = authorizedTagTarget(app, source) ?: return TagStatus.PERMISSION
        val r = app.contentResolver
        val name = r.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: return TagStatus.ERROR
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext !in types || MusicFiles.excluded(name)) return TagStatus.SKIP
        if (track.downloadPath.isBlank() && track.fileName.isNotBlank() && track.fileName != name)
            return TagStatus.ERROR
        val tag = AiTagText.encode(draft.base, draft.translated)
        val home = File(app.noBackupFilesDir, "lyrics-write")
        check(home.isDirectory || home.mkdirs())
        val before = File(home, "pending-" + fingerprint(track.id, source.toString()) + ".bak")
        if (before.exists()) return TagStatus.RESTORE
        val destination = AudioStamp.read(app, uri) ?: return TagStatus.ERROR
        val size = destination.size
        if (size != draft.stamp.size || AudioStamp.read(app, source) != draft.stamp) return TagStatus.SKIP
        if (size !in 1L..(254L shl 20) || home.usableSpace < size * 2 + (16L shl 20))
            return TagStatus.ERROR
        val raw = File.createTempFile("source-", ".tmp", home)
        var temp: File? = null
        fun read() = checkNotNull(r.openInputStream(uri))
        try {
            val stage = File.createTempFile("tagged-", "." + ext, home).also { temp = it }
            val originalHash = LyricFileEdit.digest(read(), raw)
            check(raw.length() == size)
            if (ext == "flac") raw.inputStream().buffered().use { src ->
                stage.outputStream().buffered().use { FlacLyricEdit.copy(src, it, tag) }
            } else nativeStage(raw, stage, tag)
            if (target(app, track) != source || !stillEnabled()) return TagStatus.SKIP
            if (authorizedTagTarget(app, source) != uri) return TagStatus.PERMISSION
            val context = currentCoroutineContext()
            context.ensureActive()
            // Never truncate on open. First lock out concurrent MediaStore and SAF
            // readers immediately before replacement. Hold until verified or restored.
            val leases = mutableListOf<AutoCloseable>()
            try {
                val fd = checkNotNull(r.openFileDescriptor(uri, "rw"))
                ParcelFileDescriptor.AutoCloseOutputStream(fd).use { dest ->
                    val channel = dest.channel
                    check(channel.size() == size && AudioStamp.of(Os.fstat(fd.fileDescriptor)) == destination)
                    LyricBackups.begin(raw, before, name, originalHash)
                    try {
                        val changed = LyricFileEdit.commit(before, stage, ::read, beforeReplace = {
                            for (key in setOf(source.toString(), uri.toString(), draft.stamp.key, destination.key)) {
                                leases += checkNotNull(app.deferredTags.files.tryWrite(key)) { "Audio in use" }
                            }
                            check(authorizedTagTarget(app, source) == uri)
                            check(AudioStamp.read(app, source) == draft.stamp && AudioStamp.read(app, uri) == destination)
                            context.ensureActive()
                            check(stillEnabled()) { "Write cancelled" }
                        }) { copy ->
                            channel.position(0)
                            copy.inputStream().use { it.copyTo(dest, 65536) }
                            channel.truncate(copy.length())
                            channel.force(true)
                        }
                        if (!changed) LyricBackups.discard(before)
                    } catch (e: LyricFileEdit.RestoreRequired) {
                        return TagStatus.RESTORE
                    } catch (e: Exception) {
                        LyricBackups.discard(before) // unmodified or successfully rolled back
                        throw e
                    }
                }
                if (before.exists()) LyricBackups.finish(before)
            } finally {
                leases.asReversed().forEach { it.close() }
            }
            // Losing a Room race after a verified write must never roll back audio.
            val updated = try { app.repository.refreshAfterTagWrite(track, tag, stage.length()) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { false }
            return if (updated) TagStatus.SAVED else TagStatus.RESCAN
        } finally {
            raw.delete()
            temp?.delete()
        }
    }
}
