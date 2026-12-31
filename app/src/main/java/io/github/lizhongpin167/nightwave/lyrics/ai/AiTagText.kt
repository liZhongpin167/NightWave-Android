package io.github.lizhongpin167.nightwave.lyrics.ai

import io.github.lizhongpin167.nightwave.data.LyricLine
import io.github.lizhongpin167.nightwave.lyrics.LyricResult.Found
import io.github.lizhongpin167.nightwave.lyrics.hasBodyTranslation
import java.util.Locale

// Standard lyrics text, not the NUL-separated in-memory provider representation.
// An explicit format marker disambiguates repeated cues and translations on rescan.
internal object AiTagText {
    private const val TIMED = "[by:NightWave AI paired LRC v1]"
    private const val PLAIN = "[by:NightWave AI paired text v1]"
    private val stamp = Regex("""^\[(\d{2,7}):([0-5]\d)\.(\d{3})](.*)$""")

    private fun prefix(time: Long): String {
        require(time in 0..599_999_999_999L)
        return String.format(Locale.ROOT, "[%02d:%02d.%03d]", time / 60_000, time / 1000 % 60, time % 1000)
    }

    fun encode(base: Found, translated: Found): String {
        val timed = base.lines.isNotEmpty()
        val indices = base.missingRows().map { it.id }.toSet()
        require(indices.isNotEmpty() && base.lines.none { it.hasBodyTranslation() })
        val pairs = if (timed) {
            require(translated.lines.size == base.lines.size)
            base.lines.mapIndexed { index, original ->
                val after = translated.lines[index]
                require(after.copy(translation = original.translation) == original)
                val value = if (index in indices) after.translation.also { require(it.isNotBlank()) }
                    else original.translation
                LyricLine(original.time, original.text, translation = value)
            }
        } else {
            val expanded = translated.plain.lines().iterator()
            base.plain.lines().mapIndexed { i, text ->
                require(expanded.hasNext() && expanded.next() == text)
                val target = if (i in indices) expanded.next().also { require(it.isNotBlank()) } else ""
                LyricLine(0, text, translation = target)
            }.also { require(!expanded.hasNext()) }
        }
        val tag = buildString {
            append(if (timed) TIMED else PLAIN)
            pairs.forEach { line ->
                val start = if (timed) prefix(line.time) else ""
                append('\n').append(start).append(line.text)
                append('\n').append(start).append(line.translation)
            }
        }
        require('\u0000' !in tag && tag.toByteArray().size <= 512 * 1024 && decode(tag)?.lines == pairs)
        return tag
    }

    fun decode(text: String): Found? {
        if (!text.startsWith("[by:NightWave AI paired ") || text.length > 524288) return null
        val rows = text.replace("\r\n", "\n").split('\n')
        val timed = when (rows[0]) { TIMED -> true; PLAIN -> false; else -> return null }
        if (rows.size !in 3..4002) return null
        val pairs = mutableListOf<LyricLine>()
        for (i in 1 until rows.size step 2) {
            if (i == rows.lastIndex && rows[i].isEmpty()) break
            val a = rows[i]
            val b = rows.getOrNull(i+1).orEmpty()
            if (!timed) pairs.add(LyricLine(0, a, translation = b))
            else {
                val match = stamp.matchEntire(a) ?: return null
                val (m,s,f,original) = match.destructured
                val time = m.toLong() * 60_000 + s.toLong() * 1000 + f.toLong()
                val start = prefix(time)
                if (!b.startsWith(start)) return null
                pairs.add(LyricLine(time, original, translation = b.removePrefix(start)))
            }
        }
        if (pairs.none { it.translation.isNotBlank() } || pairs.zipWithNext().any { it.first.time > it.second.time }) return null
        return Found(pairs)
    }
}
