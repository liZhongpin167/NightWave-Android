package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.data.trackId
import kotlinx.coroutines.*
import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption.*

/** Ordered occurrences, not a set. Only publish a durable snapshot after the last page. */
internal class QqPlaylistCache(private val root: File, private val now: () -> Long = System::currentTimeMillis) {
    private data class Key(val owner: String, val list: String)
    private data class Snapshot(val saved: Long, val expected: Int?, val rows: List<Track>, val checkedLikes: Boolean,
                                val songIds: Set<Long>? = null)
    private val memory = LinkedHashMap<Key, Snapshot>(8, .75f, true)
    private val diskLock = Any()
    private var invalidated = Long.MIN_VALUE
    private var revision = 0L
    private val changes = java.util.concurrent.ConcurrentHashMap<Key, Long>()

    // Called on the main dispatcher. An explicit catalog refresh revalidates on next open.
    fun invalidate() { invalidated = now(); revision++ }
    private fun keep(key: Key, entry: Snapshot) {
        memory[key] = entry
        while (memory.size > 8 || memory.values.sumOf { it.rows.size } > 24_000)
            memory.remove(memory.keys.first())
    }

    suspend fun load(owner: String, list: MusicPlaylistSummary, retry: Boolean,
                     show: (List<Track>) -> Unit, fetch: suspend ((List<Track>) -> Unit) -> Unit) =
        load(Key(owner, list.id.value), list.trackCount, retry, list.dirId == 201, show) { fetch(it); null }.let { Unit }

    // The playable rows and the full numeric inventory are a single atomic snapshot.
    // A normal transport error or an unverified gap never reaches the cache writer.
    suspend fun loadLikes(owner: String, list: MusicPlaylistSummary, retry: Boolean, reader: QqLikedReader,
                          show: (List<Track>) -> Unit, fetch: suspend ((List<Track>) -> Unit) -> Unit): Set<Long>? {
        require(list.dirId == 201)
        return load(Key(owner, list.id.value), list.trackCount, retry, true, show) { publish ->
            try {
                fetch(publish)
            } catch (failure: QqLikedReadFailure) {
                if (failure.reason != QqLikedFault.GAPS || reader.checkedSongIds == null) throw failure
            }
            reader.checkedSongIds
        }
    }

    suspend fun load(owner: String, list: String, expected: Int?, retry: Boolean,
                     show: (List<Track>) -> Unit, fetch: suspend ((List<Track>) -> Unit) -> Unit) =
        load(Key(owner, list), expected, retry, false, show) { fetch(it); null }.let { Unit }

    private suspend fun load(key: Key, expected: Int?, retry: Boolean, strict: Boolean,
                             show: (List<Track>) -> Unit, fetch: suspend ((List<Track>) -> Unit) -> Set<Long>?): Set<Long>? {
        val started = revision
        val changed = changes[key]
        fun checkRevision() {
            // A read begun before a confirmed change must not put the old membership back.
            if ((strict && revision != started) || changed != changes[key]) throw IOException("QQ playlist changed during read")
        }
        val memoryEntry = memory[key]
        val entry = memoryEntry ?: withContext(Dispatchers.IO) {
            synchronized(diskLock) { read(key) }
        }
        checkRevision()
        if (memoryEntry == null && entry != null) keep(key, entry)
        // v2 predates strict pagination. Even a matching catalog estimate cannot prove
        // that an old or ordinary playlist read reached the end of the liked collection.
        val cached = entry?.takeIf { !strict || (it.checkedLikes && it.saved > invalidated) }
        if (cached != null) {
            show(cached.rows)
            if (!retry && cached.expected == expected && cached.saved > invalidated &&
                now() - cached.saved in 0L until 900_000L) {
                if (strict) android.util.Log.i("NightWaveQQ", "Liked cache hit: " +
                    (if (memoryEntry != null) "memory" else "disk") + " rows=" + cached.rows.size +
                    " checked=" + cached.songIds?.size)
                else android.util.Log.i("NightWaveQQ", "Playlist cache hit: " +
                    (if (memoryEntry != null) "memory" else "disk") + " rows=" + cached.rows.size)
                return cached.songIds
            }
        }
        var last: List<Track>? = null
        val checkedIds = fetch { rows ->
            checkRevision()
            last = rows
            if (cached == null || (strict && rows.size > cached.rows.size)) show(rows)
        }
        currentCoroutineContext().ensureActive()
        checkRevision()
        val rows = last ?: throw IOException("Missing playlist response")
        // A validated empty liked collection can follow removal of the last song before
        // the cached directory count catches up. Ordinary playlists retain their guard.
        if (!strict && rows.isEmpty() && (expected ?: 0) > 0) throw IOException("Incomplete playlist")
        if (cached != null) show(rows)
        val fresh = Snapshot(now(), expected, rows, checkedLikes = strict, songIds = checkedIds)
        keep(key, fresh)
        withContext(Dispatchers.IO) {
            synchronized(diskLock) {
                ensureActive()
                if (changed != changes[key]) throw IOException("QQ playlist changed during save")
                try { save(key, fresh) } catch (_: IOException) { /* Cache is optional. */ }
            }
        }
        checkRevision()
        return checkedIds
    }

    suspend fun evict(owner: String, list: String) {
        val key = Key(owner, list)
        changes[key] = (changes[key] ?: 0L) + 1
        memory.remove(key)
        withContext(Dispatchers.IO) { synchronized(diskLock) { file(key).delete() } }
    }

    suspend fun forget(owner: String) {
        memory.keys.removeAll { it.owner == owner }
        changes.keys.removeAll { it.owner == owner }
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
                if (version !in 1..4) return null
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
                val checked = if (version == 4) {
                    val n = input.readInt()
                    if (n !in 1..24_000) return null
                    val ids = HashSet<Long>(n)
                    repeat(n) {
                        val id = input.readLong()
                        if (id <= 0 || !ids.add(id)) return null
                    }
                    if (rows.any { (it.metadataKey.substringBefore('|').toLongOrNull() ?: 0L) !in ids }) return null
                    ids
                } else null
                if (input.read() != -1) return null
                // Build 103 lacks artist and album references. Show it immediately, then revalidate.
                Snapshot(if (version == 1) Long.MIN_VALUE else saved, count, rows, checkedLikes = version >= 3, songIds = checked)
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
                out.writeInt(if (entry.songIds != null) 4 else if (entry.checkedLikes) 3 else 2)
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
                entry.songIds?.let { ids ->
                    if (ids.size !in 1..24_000) throw IOException("Invalid liked ID count")
                    out.writeInt(ids.size)
                    ids.forEach { out.writeLong(it) }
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
