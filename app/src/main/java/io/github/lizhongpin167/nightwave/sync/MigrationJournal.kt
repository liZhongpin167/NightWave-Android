package io.github.lizhongpin167.nightwave.sync

import java.io.*
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32

internal class CheckpointFailure(cause: Exception) : Exception(cause)

/** One private, no-backup journal. Never serialize provider objects, URLs or credentials. */
internal data class MigrationRouteKey(
    val from: Platform, val fromOwner: String, val to: Platform, val toOwner: String,
    val listId: String? = null, val created: Boolean = false
) {
    init {
        require(from != to && from != Platform.LOCAL && to != Platform.LOCAL)
        require(fromOwner.isNotBlank() && toOwner.isNotBlank())
        require(listId == null || from == Platform.QQ && listId.isNotBlank())
    }

    fun current(accounts: Map<Platform, MigrationAccount>) =
        accounts[from]?.owner == fromOwner && accounts[to]?.owner == toOwner
}

internal class MigrationCheckpoint(val route: MigrationRouteKey) {
    var source: List<Pick>? = null
    var target: List<Pick>? = null
    var unavailable = 0
    val rows = ArrayList<MigrationRow>()
    var prepared = false
    var writing = false
    var paused = false
    val uncertain get() = rows.indexOfFirst { it.status == MigrationStatus.UNKNOWN }
    val remaining get() = rows.count { it.status == MigrationStatus.READY }
    val completed get() = writing && remaining == 0 && uncertain == -1
}

/**
 * Length + CRC framed records; a torn final frame is rolled back. An intent is fsynced
 * BEFORE each provider write, so a torn receipt always leaves an UNKNOWN, never a READY.
 * A damaged complete frame blocks recovery rather than guessing which writes happened.
 * Access only on the IO dispatcher. A new route atomically replaces the old journal.
 */
internal class MigrationJournal(private val folder: File) {
    private val path = File(folder, "likes-v1.bin")
    private var active: MigrationCheckpoint? = null
    private val maxFrame = 32 * 1024 * 1024

    private inline fun <T> disk(block: () -> T): T = try { block() } catch (e: Exception) {
        active = null
        throw CheckpointFailure(e)
    }

    @Synchronized fun start(route: MigrationRouteKey): MigrationCheckpoint = disk {
        check(folder.isDirectory || folder.mkdirs())
        val tmp = File(folder, "likes-v1.tmp")
        RandomAccessFile(tmp, "rw").use { out ->
            out.setLength(0)
            frame(out) {
                writeUTF("NW16")
                writeUTF(route.from.name); writeUTF(route.fromOwner)
                writeUTF(route.to.name); writeUTF(route.toOwner)
                writeUTF(route.listId.orEmpty()); writeBoolean(route.created)
            }
        }
        Files.move(tmp.toPath(), path.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        MigrationCheckpoint(route).also { active = it }
    }

    @Synchronized fun clear() = disk {
        active = null
        Files.deleteIfExists(path.toPath())
        Files.deleteIfExists(File(folder, "likes-v1.tmp").toPath())
        Unit
    }

    @Synchronized fun clearIf(data: MigrationCheckpoint) {
        if (active === data) clear()
    }

    @Synchronized fun read(): MigrationCheckpoint? = decodeFile(recover = true)

    // Directory-only trial checks must neither start migration nor repair/truncate records.
    @Synchronized fun inspect(): MigrationCheckpoint? = decodeFile(recover = false)

    private fun decodeFile(recover: Boolean): MigrationCheckpoint? = disk {
        if (!path.exists()) return@disk null
        var saved: MigrationCheckpoint? = null
        RandomAccessFile(path, if (recover) "rw" else "r").use { input ->
            while (input.filePointer < input.length()) {
                val offset = input.filePointer
                if (input.length() - offset < 8) {
                    check(recover)
                    input.setLength(offset); break
                }
                val size = input.readInt()
                val crc = input.readInt()
                require(size in 1..maxFrame)
                if (input.length() - input.filePointer < size) {
                    check(recover)
                    input.setLength(offset); break
                }
                val bytes = ByteArray(size)
                input.readFully(bytes)
                check(crc == checksum(bytes))
                DataInputStream(ByteArrayInputStream(bytes)).use { row ->
                    val data = saved
                    if (data == null) {
                        check(row.readUTF() == "NW16")
                        saved = MigrationCheckpoint(MigrationRouteKey(
                            Platform.valueOf(row.readUTF()), row.readUTF(), Platform.valueOf(row.readUTF()),
                            row.readUTF(), row.readUTF().ifEmpty { null }, row.readBoolean()))
                    } else decode(data, row)
                    check(row.available() == 0)
                }
            }
        }
        checkNotNull(saved).also { if (recover) active = it }
    }

    private fun decode(data: MigrationCheckpoint, input: DataInputStream): Unit = with(input) {
        when (val kind = readByte().toInt()) {
            1, 2 -> {
                val missing = readInt()
                val size = readInt()
                require(size in 0..500000 && missing >= 0 && !data.prepared)
                val songs = List(size) { pick() }
                if (kind == 1) {
                    check(data.source == null)
                    data.source = songs; data.unavailable = missing
                } else {
                    check(data.target == null)
                    data.target = songs
                }
            }
            3 -> {
                check(!data.prepared && data.target != null)
                val count = readInt()
                require(count in 1..64)
                repeat(count) {
                    val source = checkNotNull(data.source)[data.rows.size]
                    val status = MigrationStatus.valueOf(readUTF())
                    val target = if (readBoolean()) pick() else null
                    val key = readUTF().ifEmpty { null }
                    check(status != MigrationStatus.READY || (target != null && !key.isNullOrBlank()))
                    data.rows.add(MigrationRow(source, status, target, key))
                }
            }
            4 -> {
                check(data.source?.size == data.rows.size && data.target != null)
                data.prepared = true
            }
            5 -> { check(data.prepared); data.writing = true }
            6 -> {
                check(data.writing)
                val index = readInt()
                val status = MigrationStatus.valueOf(readUTF())
                data.rows[index] = data.rows[index].copy(status = status)
            }
            7 -> data.paused = readBoolean()
            else -> error("unknown checkpoint record")
        }
        Unit
    }

    private fun DataInputStream.pick() = Pick(readUTF(), Recording(readUTF(), readUTF(), readUTF(), readLong()))
    private fun DataOutputStream.pick(item: Pick) {
        writeUTF(item.key)
        with(item.song) { writeUTF(title); writeUTF(artists); writeUTF(album); writeLong(ms) }
    }
    private fun checksum(bytes: ByteArray) = CRC32().run { update(bytes); value.toInt() }
    private fun frame(out: RandomAccessFile, encode: DataOutputStream.() -> Unit) {
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { it.encode() }
        val bytes = buffer.toByteArray()
        require(bytes.size in 1..maxFrame)
        out.writeInt(bytes.size); out.writeInt(checksum(bytes)); out.write(bytes)
        out.fd.sync()
    }

    private fun append(data: MigrationCheckpoint, encode: DataOutputStream.() -> Unit) = disk {
        check(active === data && path.isFile)
        RandomAccessFile(path, "rw").use { file ->
            file.seek(file.length())
            frame(file, encode)
        }
    }

    @Synchronized fun scanned(data: MigrationCheckpoint, source: Boolean, songs: List<Pick>, unavailable: Int) {
        append(data) {
            writeByte(if (source) 1 else 2); writeInt(unavailable); writeInt(songs.size)
            songs.forEach { pick(it) }
        }
        if (source) { data.source = songs; data.unavailable = unavailable } else data.target = songs
    }

    @Synchronized fun matched(data: MigrationCheckpoint, rows: List<MigrationRow>) {
        if (rows.isEmpty()) return
        require(rows.size <= 64)
        append(data) {
            writeByte(3); writeInt(rows.size)
            for (row in rows) {
                writeUTF(row.status.name); writeBoolean(row.target != null)
                row.target?.let { pick(it) }; writeUTF(row.writeKey.orEmpty())
            }
        }
        data.rows.addAll(rows)
    }

    @Synchronized fun prepared(data: MigrationCheckpoint) {
        check(data.rows.size == data.source?.size)
        append(data) { writeByte(4) }
        data.prepared = true
    }

    @Synchronized fun writing(data: MigrationCheckpoint) {
        if (!data.writing) {
            check(data.prepared)
            append(data) { writeByte(5) }
            data.writing = true
        }
    }

    @Synchronized fun pause(data: MigrationCheckpoint, paused: Boolean) {
        if (data.paused != paused) {
            append(data) { writeByte(7); writeBoolean(paused) }
            data.paused = paused
        }
    }

    @Synchronized fun status(data: MigrationCheckpoint, index: Int, status: MigrationStatus) {
        check(data.writing)
        append(data) { writeByte(6); writeInt(index); writeUTF(status.name) }
        data.rows[index] = data.rows[index].copy(status = status)
    }
}
