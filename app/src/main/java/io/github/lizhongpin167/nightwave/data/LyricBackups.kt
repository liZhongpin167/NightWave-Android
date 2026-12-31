package io.github.lizhongpin167.nightwave.data

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Raw audio stays private. The adjacent record contains no file path or content URI.
 * Writers hold [lock] through the entire edit, including a possible rollback. Readers
 * use the same lock so a write in progress is never offered as an interrupted write. */
internal object LyricBackups {
    val lock = Mutex()
    private val changes = MutableStateFlow(0L)
    val revision = changes.asStateFlow()
    private const val PREVIOUS = "previous.bak"
    private val pending = Regex("pending-[a-f0-9]{64}\\.bak")
    private val checksum = Regex("[a-f0-9]{64}")

    data class Item(val id: String, val name: String, val date: Long, val bytes: Long, val sha: String?) {
        val interrupted get() = id != PREVIOUS
    }

    private fun File.record() = resolveSibling("$name.info")
    private fun ByteArray.hex() = joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    private fun safeName(name: String) = name.substringAfterLast('/').substringAfterLast('\\')
        .filterNot { it.isISOControl() || it in '\u2028'..'\u202e' || it in '\u2066'..'\u2069' }
        .trim().takeLast(100).ifBlank { "audio" }

    fun begin(raw: File, before: File, name: String, originalHash: ByteArray) {
        require(pending.matches(before.name) && !before.exists() && raw.parentFile == before.parentFile)
        require(raw.length() in 1L..(256L shl 20) && originalHash.size == 32)
        val note = File.createTempFile("backup-", ".tmp", before.parentFile)
        try {
            note.outputStream().use {
                it.write((originalHash.hex() + "\n" + safeName(name)).toByteArray())
                it.fd.sync()
            }
            Files.move(note.toPath(), before.record().toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            Files.move(raw.toPath(), before.toPath(), ATOMIC_MOVE)
            changes.value++
        } finally {
            if (note.exists()) note.delete()
        }
    }

    // Only after verified rollback, or before any bytes have been replaced.
    fun discard(before: File) {
        require(pending.matches(before.name))
        Files.deleteIfExists(before.toPath())
        changes.value++
        Files.deleteIfExists(before.record().toPath())
    }

    fun finish(before: File) {
        require(pending.matches(before.name))
        val previous = before.resolveSibling(PREVIOUS)
        // If stopped between renames the raw file is still recoverable as a legacy
        // backup, never paired with the name/checksum of another song.
        Files.deleteIfExists(previous.record().toPath())
        Files.move(before.toPath(), previous.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        changes.value++
        Files.move(before.record().toPath(), previous.record().toPath(), ATOMIC_MOVE)
    }

    private fun legacyName(file: File): String {
        val head = ByteArray(40)
        val n = file.inputStream().use { it.read(head) }
        val text = String(head, 0, n.coerceAtLeast(0), Charsets.ISO_8859_1)
        val ext = when {
            text.startsWith("fLaC") -> "flac"
            text.startsWith("ID3") || (n > 1 && head[0] == (-1).toByte() && (head[1].toInt() and 224) == 224) -> "mp3"
            text.startsWith("OggS") -> if ("OpusHead" in text) "opus" else "ogg"
            text.startsWith("ftyp", 4) -> "m4a"
            else -> "bin"
        }
        return "NightWave-" + file.lastModified() + ".$ext"
    }

    private fun item(file: File): Item? {
        if (file.name != PREVIOUS && !pending.matches(file.name)) return null
        if (!Files.isRegularFile(file.toPath(), NOFOLLOW_LINKS) || file.length() !in 1L..(256L shl 20)) return null
        val record = file.record()
        val info = if (Files.isRegularFile(record.toPath(), NOFOLLOW_LINKS) && record.length() in 1L..1024L)
            record.readText().split('\n', limit = 2) else emptyList()
        val sha = info.firstOrNull()?.takeIf { checksum.matches(it) }
        val label = info.getOrNull(1)?.takeIf { sha != null }?.let(::safeName) ?: legacyName(file)
        return Item(file.name, label, file.lastModified(), file.length(), sha)
    }

    suspend fun list(home: File): List<Item> = lock.withLock {
        home.listFiles().orEmpty().mapNotNull { item(it) }
            .sortedWith(compareByDescending<Item> { it.interrupted }.thenByDescending { it.date })
    }

    // Pin even legacy content before launching the picker: previous.bak can rotate while it is open.
    suspend fun pin(home: File, selected: Item): String = lock.withLock {
        val file = File(home, selected.id)
        require(file.parentFile == home && item(file) == selected)
        selected.sha ?: LyricFileEdit.digest(file.inputStream()).hex()
    }

    suspend fun export(
        home: File, id: String, expected: String,
        writeNew: (InputStream) -> Unit, readBack: () -> InputStream
    ) {
        require((id == PREVIOUS || pending.matches(id)) && checksum.matches(expected))
        val input = lock.withLock {
            val file = File(home, id)
            val backup = checkNotNull(item(file))
            check(backup.sha == null || backup.sha == expected)
            check(LyricFileEdit.digest(file.inputStream()).hex() == expected)
            file.inputStream()
        }
        // The open descriptor pins this immutable inode across a subsequent rotation.
        // Don't hold the writer mutex over a potentially slow document provider.
        input.use(writeNew)
        check(LyricFileEdit.digest(readBack()).hex() == expected)
        // Never discard a pending backup, even after successfully exporting a copy.
    }
}
