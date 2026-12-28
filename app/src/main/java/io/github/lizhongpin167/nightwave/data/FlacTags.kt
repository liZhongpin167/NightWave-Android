package io.github.lizhongpin167.nightwave.data

import java.io.EOFException
import java.nio.ByteBuffer

/** Native FLAC tags precede the audio. Read them in order over one FTP stream. */
internal object FlacTags {
    data class Result(val fields: Map<String, String>, val duration: Long, val sampleRate: Int, val art: ByteArray?)

    fun read(reader: RandomReader, checkActive: () -> Unit): Result? {
        var offset = 0L
        val scratch = ByteArray(32768)
        fun readInto(target: ByteArray, size: Int) {
            var done = 0
            while (done < size) {
                checkActive()
                val count = reader.readAt(offset, target, done, size - done)
                if (count <= 0) throw EOFException("FLAC metadata is truncated")
                done += count
                offset += count
            }
        }
        fun read(size: Int) = ByteArray(size).also { readInto(it, size) }
        if (reader.length in 0..3 || !read(4).contentEquals("fLaC".encodeToByteArray())) return null
        var tags = emptyMap<String, String>()
        var duration = 0L
        var sampleRate = 0
        var art: ByteArray? = null
        repeat(128) {
            val header = read(4)
            val type = header[0].toInt() and 127
            val length = ((header[1].toInt() and 255) shl 16) or
                ((header[2].toInt() and 255) shl 8) or (header[3].toInt() and 255)
            if (offset + length > 8 * 1024 * 1024) return null
            when {
                type == 0 && length == 34 -> {
                    val info = ByteBuffer.wrap(read(length)).getLong(10)
                    sampleRate = (info ushr 44).toInt()
                    val samples = info and 0xFFFFFFFFFL
                    if (sampleRate > 0) duration = samples * 1000 / sampleRate
                }
                type == 4 && length <= 2 * 1024 * 1024 -> tags = EmbeddedLyrics.vorbisFields(read(length))
                type == 6 && length <= 4 * 1024 * 1024 && art == null -> art = picture(read(length))
                else -> {
                    var remaining = length
                    while (remaining > 0) {
                        val chunk = minOf(remaining, scratch.size)
                        readInto(scratch, chunk)
                        remaining -= chunk
                    }
                }
            }
            if (header[0].toInt() and 128 != 0) {
                return if (sampleRate > 0) Result(tags, duration, sampleRate, art) else null
            }
        }
        return null
    }

    private fun picture(bytes: ByteArray): ByteArray? {
        val data = ByteBuffer.wrap(bytes)
        if (data.remaining() < 32) return null
        data.int
        repeat(2) {
            val skip = data.int
            if (skip < 0 || skip > data.remaining() - 20) return null
            data.position(data.position() + skip)
        }
        data.position(data.position() + 16)
        val size = data.int
        return if (size in 1..data.remaining()) ByteArray(size).also { data.get(it) } else null
    }
}
