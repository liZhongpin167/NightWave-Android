package io.github.lizhongpin167.nightwave.lyrics

import io.github.lizhongpin167.nightwave.data.MetadataCache
import io.github.lizhongpin167.nightwave.data.Source
import io.github.lizhongpin167.nightwave.data.SourceKind
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.data.trackId
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

// Also invalidates pending tag drafts when an import is replaced or removed.
internal val lyricImportRevision = kotlinx.coroutines.flow.MutableStateFlow(0L)

// The source/URI identifies a database row, not the recording that currently occupies it.
// Index enrichment (title, duration, artwork, metadataKey) must not detach an import.
// Legacy URI-only entries cannot prove identity: leave their files intact but require
// a fresh user selection instead of attaching them to a possibly replaced recording.
internal fun localImportKey(track: Track, source: Source?): String? {
    if (source == null || source.kind != SourceKind.LOCAL.name || source.id != track.sourceId ||
        source.id.isBlank() || !track.path.startsWith("content://") || track.id != trackId(source.id, track.path))
        return null
    return trackId("local-import-v2", MetadataCache.key(track))
}

// Only validated, user-selected LRC/TXT bytes live here. Never cache provider responses.
internal class LocalLyricImports(private val directory: File) {
    private fun file(key: String): File {
        require(key.length == 64 && key.all { it in '0'..'9' || it in 'a'..'f' })
        return File(directory, "$key.lyric")
    }

    fun read(key: String): LyricResult.Found? = document(key)?.found

    // The picker may offer a preview of an old import; never apply it on lookup.
    fun legacyDocument(trackId: String): LyricDocument? = document(trackId)

    private fun document(key: String): LyricDocument? = try {
        file(key).takeIf { it.isFile }?.inputStream()?.use(::validatedDocument)
    } catch (_: LyricImportError) { null }
      catch (_: IOException) { null }
      catch (_: SecurityException) { null }

    @Synchronized fun save(key: String, document: LyricDocument) {
        val target = file(key)
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException()
        val stage = File.createTempFile("import-", ".tmp", directory)
        try {
            stage.outputStream().use { it.write(document.bytes); it.fd.sync() }
            if (stage.inputStream().use(::readLyricDocument) != document.found) throw IOException()
            Files.move(stage.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
        } finally {
            if (stage.exists()) stage.delete()
        }
    }

    @Synchronized fun remove(key: String) {
        Files.deleteIfExists(file(key).toPath())
    }
}
