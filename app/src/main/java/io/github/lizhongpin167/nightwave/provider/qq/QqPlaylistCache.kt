package io.github.lizhongpin167.nightwave.provider.qq

import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.data.trackId
import kotlinx.coroutines.*
import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*

/** Ordered occurrences, not a set. Only publish a durable snapshot after the last page. */
internal class QqPlaylistCache(private val root: File, private val now: () -> Long = System::currentTimeMillis) {
    private data class Key(val owner: String, val list: String)
    private data class Snapshot(val saved: Long, val expected: Int?, val rows: List<Track>)
    private val memory = LinkedHashMap<Key, Snapshot>(8, .75f, true)
    private val diskLock = Any()
    private var invalidated = Long.MIN_VALUE

    // Called on the main dispatcher. An explicit catalog refresh revalidates on next open.
    fun invalidate() { invalidated = now() }
    private fun keep(key: Key, entry: Snapshot) {
        memory[key] = entry
        while (memory.size > 8 || memory.values.sumOf { it.rows.size } > 24_000)
            memory.remove(memory.keys.first())
    }

    suspend fun load(owner: String, list: String, expected: Int?, retry: Boolean,
                     show: (List<Track>) -> Unit, fetch: suspend ((List<Track>) -> Unit) -> Unit) {
        val key = Key(owner, list)
        val cached = memory[key] ?: withContext(Dispatchers.IO) {
            synchronized(diskLock) { read(key) }
        }?.also { keep(key, it) }
        if (cached != null) {
            show(cached.rows)
            if (!retry && cached.expected == expected && cached.saved > invalidated &&
                now() - cached.saved in 0L until 900_000L) return
        }
        var last: List<Track>? = null
        fetch { rows ->
            last = rows
            if (cached == null) show(rows)
        }
        currentCoroutineContext().ensureActive()
        val rows = last ?: throw IOException("Missing playlist response")
        if (rows.isEmpty() && (expected ?: 0) > 0) throw IOException("Incomplete playlist")
        if (cached != null) show(rows)
        val entry = Snapshot(now(), expected, rows)
        keep(key, entry)
        withContext(Dispatchers.IO) {
            synchronized(diskLock) {
                ensureActive()
                try { save(key, entry) } catch (_: IOException) { /* Cache is optional. */ }
            }
        }
    }

    suspend fun forget(owner: String) {
        memory.keys.removeAll { it.owner == owner }
        withContext(Dispatchers.IO) {
            synchronized(diskLock) {
                val dir = directory(owner)
                dir.listFiles()?.forEach { it.delete() }
                dir.delete()
            }
        }
    }

    private fun directory(owner: String) = File(root, trackId(owner, "shelf"))
    private fun file(key: Key) = File(directory(key.owner), trackId(key.owner, key.list))
    private fun read(key: Key): Snapshot? {
        val source = file(key)
        if (source.length() !in 1..16_777_216L) return null
        return try {
            DataInputStream(source.inputStream().buffered()).use { input ->
                val version = input.readInt()
                if (version !in 1..2) return null
                val saved = input.readLong()
                val count = input.readInt().takeIf { it >= 0 }
                val size = input.readInt()
                if (size !in 0..24_000) return null
                val rows = List(size) {
                    val mid = input.readUTF()
                    Track(id = QQ_PREFIX + trackId(key.owner, mid), sourceId = key.owner, remoteId = mid,
                        path = input.readUTF(), title = input.readUTF(), artist = input.readUTF(),
                        album = input.readUTF(), duration = input.readLong(), cover = input.readUTF(),
                        metadataKey = input.readUTF())
                }
                if (input.read() != -1) return null
                // Build 103 lacks artist and album references. Show it immediately, then revalidate.
                Snapshot(if (version == 1) Long.MIN_VALUE else saved, count, rows)
            }
        } catch (_: IOException) { null }
    }

    private fun save(key: Key, entry: Snapshot) {
        if (entry.rows.size > 24_000) return
        val dest = file(key)
        val dir = directory(key.owner)
        dir.mkdirs()
        val tmp = File.createTempFile("snapshot", ".tmp", dir)
        try {
            DataOutputStream(tmp.outputStream().buffered()).use { out ->
                out.writeInt(2)
                out.writeLong(entry.saved)
                out.writeInt(entry.expected ?: -1)
                out.writeInt(entry.rows.size)
                for (row in entry.rows) {
                    out.writeUTF(row.remoteId)
                    out.writeUTF(row.path)
                    out.writeUTF(row.title)
                    out.writeUTF(row.artist)
                    out.writeUTF(row.album)
                    out.writeLong(row.duration)
                    out.writeUTF(row.cover)
                    out.writeUTF(row.metadataKey)
                    if (out.size() > 16_777_216) throw IOException("Snapshot too large")
                }
            }
            Files.move(tmp.toPath(), dest.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            var bytes = 0L
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.forEachIndexed { i, f ->
                bytes += f.length()
                if (i >= 16 || bytes > 48L * 1024 * 1024) f.delete()
            }
        } finally { tmp.delete() }
    }
}
