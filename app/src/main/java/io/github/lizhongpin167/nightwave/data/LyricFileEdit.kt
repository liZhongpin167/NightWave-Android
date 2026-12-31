package io.github.lizhongpin167.nightwave.data

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** FLAC is lossless at the byte level here: only the lyrics comment is replaced.
 * Preserve vendor, unknown tags, padding, cover blocks and every encoded frame. */
internal object FlacLyricEdit {
    private fun le(n: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(n).array()
    private fun replace(bytes: ByteArray, tag: String): ByteArray {
        val reader = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun field(): ByteArray {
            val n = reader.int
            require(n in 0..reader.remaining())
            return ByteArray(n).also { reader.get(it) }
        }
        val vendor = field()
        val n = reader.int
        require(n in 0..9999)
        val old = ArrayList<ByteArray>()
        repeat(n) {
            val entry = field()
            val name = entry.toString(Charsets.UTF_8).substringBefore('=')
            if (!name.equals("LYRICS", true)) old.add(entry)
        }
        require(!reader.hasRemaining())
        old.add(("LYRICS=" + tag).toByteArray())
        return ByteArrayOutputStream().apply {
            write(le(vendor.size)); write(vendor); write(le(old.size))
            old.forEach { write(le(it.size)); write(it) }
        }.toByteArray().also {
            require(it.size <= 2_097_152 && EmbeddedLyrics.vorbis(it) == tag)
        }
    }

    fun copy(input: InputStream, output: OutputStream, tag: String) {
        val src = DataInputStream(input)
        val dst = DataOutputStream(output)
        require(src.readInt() == 0x664c6143)
        dst.writeInt(0x664c6143)
        var written = false
        fun block(type: Int, payload: ByteArray) {
            dst.writeByte(type)
            dst.writeByte(payload.size ushr 16)
            dst.writeShort(payload.size)
            dst.write(payload)
        }
        repeat(64) { index ->
            val flag = src.readUnsignedByte()
            val kind = flag and 127
            val end = flag and 128 != 0
            val size = src.readUnsignedByte() * 65536 + src.readUnsignedShort()
            require(kind in 0..6 && (if (index == 0) kind == 0 && size == 34 else kind != 0))
            val body = ByteArray(size).also(src::readFully)
            if (kind == 4) {
                require(!written && size <= 2_097_152)
                block(flag, replace(body, tag))
                written = true
            } else block(if (end && !written) kind else flag, body)
            if (end) {
                if (!written) {
                    require(index < 63)
                    val vendor = "NightWave".toByteArray()
                    block(132, replace(le(vendor.size) + vendor + le(0), tag))
                }
                require(src.copyTo(dst, 65536) > 0)
                return
            }
        }
        error("FLAC metadata too long")
    }
}

// Only the stage and rollback files are app-private; the target stays the same
// document/MediaStore row. The caller serializes operations and checks ownership.
internal object LyricFileEdit {
    fun digest(source: InputStream, copy: File? = null, limit: Long = 256L shl 20): ByteArray {
        val sha = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(65536)
        var total = 0L
        source.use {
            copy?.let { FileOutputStream(it) }.use { out ->
                while (true) {
                    val n = source.read(buffer)
                    if (n < 0) break
                    require(n > 0)
                    total += n
                    require(total <= limit)
                    sha.update(buffer, 0, n)
                    out?.write(buffer, 0, n)
                }
                out?.fd?.sync()
            }
        }
        require(total > 0)
        return sha.digest()
    }

    // No truncation before the original is durable. The restore block runs only
    // after a writable descriptor was acquired, never on a refused permission.
    fun commit(before: File, stage: File, read: () -> InputStream, replace: (File) -> Unit): Boolean =
        commit(before, stage, read, {}, replace)

    fun commit(
        before: File, stage: File, read: () -> InputStream,
        beforeReplace: () -> Unit, replace: (File) -> Unit
    ): Boolean {
        val original = digest(before.inputStream())
        val result = digest(stage.inputStream())
        if (original.contentEquals(result)) return false
        check(original.contentEquals(digest(read()))) { "Source changed" }
        // Revalidate consent/cancellation *after* all three full-file reads. A veto
        // must not run replace(before), and a later cancellation cannot veto rollback.
        beforeReplace()
        try {
            replace(stage)
            check(result.contentEquals(digest(read()))) { "Write not verified" }
        } catch (problem: Exception) {
            try {
                replace(before)
                check(original.contentEquals(digest(read()))) { "Restore not verified" }
            } catch (restore: Exception) {
                throw RestoreRequired().apply { addSuppressed(restore) }
            }
            throw problem
        }
        return true
    }

    class RestoreRequired : java.io.IOException()
}
