package io.github.lizhongpin167.nightwave.data

/** Offsets are in the displayed UTF-16 string, not UTF-8 bytes or code points. */
data class LyricWord(val from: Int, val until: Int, val start: Long, val end: Long?)

data class LyricLine(
    val time: Long, val text: String, val words: List<LyricWord> = emptyList(),
    val translation: String = "", val romanization: String = ""
) {
    fun highlightedWord(position: Long): LyricWord? = words.lastOrNull { it.start <= position }
        ?.takeIf { it.end == null || position < it.end }
}

object Lyrics {
    private val stamp = Regex("\\[(\\d{1,7}):(\\d{2})(?:[.:](\\d{1,3}))?]")
    private val wordStamp = Regex(stamp.pattern.removePrefix("\\[").removeSuffix("]").let { "<$it>" })
    private val shift = Regex("\\[offset:([+-]?\\d{1,12})]", RegexOption.IGNORE_CASE)
    // Plain text only: [lineStartMs,durationMs]text(wordStartMs,durationMs)...
    private val millisecondLine = Regex("^\\[(\\d{1,12}),\\d{1,12}]")
    private val prefixWord = Regex("\\((\\d{1,12}),(\\d{1,12}),\\d{1,6}\\)")
    private val millisecondWord = Regex("\\((\\d{1,12}),(\\d{1,12})\\)")

    // The QQ account keeps an in-memory String cache. Local LRC files are never rewritten.
    private const val layer = "\u0000nw-lyric-layer\u0000"
    internal fun withLayers(original: String, translation: String, romanization: String): String {
        if (original.isBlank() || (translation.isBlank() && romanization.isBlank())) return original
        return listOf(original, translation, romanization).joinToString(layer) { it.replace("\u0000", "") }
    }
    internal fun original(text: String) = text.substringBefore(layer)

    private fun time(match: MatchResult, offset: Long): Long? {
        val minutes = match.groupValues[1].toLong()
        val seconds = match.groupValues[2].toInt()
        if (seconds >= 60) return null
        return (minutes * 60000 + seconds * 1000 + match.groupValues[3].padEnd(3, '0').toLong() - offset)
            .coerceAtLeast(0)
    }

    fun progress(line: LyricLine, end: Long, position: Long): Float {
        val words = line.words
        if (words.isEmpty()) return fraction(line.time, end, position)
        val index = words.indexOfLast { it.start <= position }
        if (index < 0) return 0f
        val word = words[index]
        return (index + fraction(word.start, word.end ?: end, position)) / words.size
    }

    private fun fraction(start: Long, end: Long, position: Long) =
        if (end <= start) 0f else ((position - start).toFloat() / (end - start)).coerceIn(0f, 1f)

    fun parse(text: String): List<LyricLine> {
        val layers = text.split(layer, limit = 3)
        val original = parseTrack(layers[0])
        if (original.isEmpty() || layers.size == 1) return original
        fun companions(index: Int) = layers.getOrNull(index)?.takeIf(String::isNotBlank)?.let(::parseTrack)
            .orEmpty().filterNot { it.text.isBlank() || it.text == "//" }.associate { it.time to it.text }
        val translations = companions(1)
        val romanizations = companions(2)
        // Never align by index: an untranslated verse or a missing cue would shift all later lines.
        return original.map { line ->
            val trans = translations[line.time]?.takeUnless { it == line.text }.orEmpty()
            val roma = romanizations[line.time]?.takeUnless { it == line.text || it == trans }.orEmpty()
            if (line.text.isBlank() || (trans.isBlank() && roma.isBlank())) line
            else line.copy(translation = trans, romanization = roma)
        }
    }

    private fun parseTrack(text: String): List<LyricLine> {
        val offset = shift.find(text)?.groupValues?.get(1)?.toLong() ?: 0L
        return buildList {
            for (raw in text.lineSequence()) {
                val line = raw.trim().removePrefix("\uFEFF")
                val start = millisecondLine.find(line)
                if (start != null) {
                    val at = (start.groupValues[1].toLong() - offset).coerceAtLeast(0)
                    add(timedLine(at, line.substring(start.value.length), offset, true))
                    continue
                }
                val starts = stamp.findAll(line).mapNotNull { time(it, offset) }.toList()
                if (starts.isEmpty()) continue
                val content = line.replace(stamp, "")
                val first = timedLine(starts.first(), content, offset, false)
                add(first)
                // A repeated line has a new start but no independent word timestamps.
                for (i in 1 until starts.size) add(LyricLine(starts[i], first.text))
            }
        }.sortedBy { it.time }
    }

    private fun timedLine(at: Long, source: String, offset: Long, suffix: Boolean): LyricLine {
        val display = StringBuilder()
        val words = mutableListOf<LyricWord>()
        val prefix = suffix && prefixWord.matchesAt(source, 0)
        val stamps = if (prefix) prefixWord else if (suffix) millisecondWord else wordStamp
        var until: Long? = null
        var cursor = 0
        var previous: Long? = null
        var valid = true
        fun append(end: Int, startTime: Long?, endTime: Long?) {
            val from = display.length
            display.append(source, cursor, end)
            if (startTime == null || display.length == from) return
            if ((endTime != null && endTime <= startTime) || (words.lastOrNull()?.start ?: 0) > startTime)
                valid = false
            words += LyricWord(from, display.length, startTime, endTime)
        }
        for (tag in stamps.findAll(source)) {
            if (prefix) {
                append(tag.range.first, previous, until)
                val t = tag.groupValues[1].toLong() - offset
                previous = t.coerceAtLeast(0)
                until = t + tag.groupValues[2].toLong()
            } else if (suffix) {
                val t = tag.groupValues[1].toLong() - offset
                append(tag.range.first, t.coerceAtLeast(0), t + tag.groupValues[2].toLong())
            } else {
                val t = time(tag, offset)
                if (t == null) valid = false
                append(tag.range.first, previous, t)
                previous = t
            }
            cursor = tag.range.last + 1
        }
        append(source.length, previous, until)
        val content = display.toString()
        val trimmed = content.trim()
        if (!valid || words.isEmpty() || trimmed.isEmpty()) return LyricLine(at, trimmed)
        val indent = content.indexOfFirst { !it.isWhitespace() }
        val spans = words.mapNotNull {
            val from = (it.from - indent).coerceAtLeast(0)
            val until = (it.until - indent).coerceAtMost(trimmed.length)
            if (until <= from || trimmed.substring(from, until).isBlank()) null else it.copy(from = from, until = until)
        }
        return LyricLine(at, trimmed, spans)
    }

    fun active(lines: List<LyricLine>, position: Long): Int {
        var lo = 0; var hi = lines.size
        while(lo < hi) { val mid = (lo + hi) / 2; if(lines[mid].time <= position) lo = mid + 1 else hi = mid }
        return lo - 1
    }
}
