package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.SourceLyricLine
import com.musicone.source.sdk.SourceLyrics
import io.github.lizhongpin167.nightwave.data.LyricLine
import io.github.lizhongpin167.nightwave.data.LyricWord

internal data class KgText(val lines: List<LyricLine>, val plain: String)

// The SDK supplies time in absolute milliseconds, not offsets from the current line.
// Compose ranges refer to the original UTF-16 string, including punctuation and spaces.
private fun SourceLyricLine.ranges(): List<LyricWord> {
    val result = ArrayList<LyricWord>(words.size)
    var cursor = 0
    var last = -1L
    for (word in words) {
        if (word.text.isEmpty()) continue
        val from = text.indexOf(word.text, cursor)
        if (from < 0 || word.startMs < 0 || word.startMs < last || word.durationMs <= 0 ||
            word.durationMs > Long.MAX_VALUE - word.startMs) return emptyList()
        cursor = from + word.text.length
        if (text[from].isLowSurrogate() || text[cursor - 1].isHighSurrogate()) return emptyList()
        result.add(LyricWord(from, cursor, word.startMs, word.startMs + word.durationMs))
        last = word.startMs
    }
    return result
}

internal fun kgLyrics(input: SourceLyrics?): KgText {
    val lines = input?.lines.orEmpty().filter { it.startMs >= 0 && it.text.isNotBlank() }
        .sortedBy { it.startMs }.map { line ->
            LyricLine(line.startMs, line.text, line.ranges(), line.translation.orEmpty(),
                line.transliteration.orEmpty())
        }
    return KgText(lines, if (lines.isEmpty()) input?.plainText.orEmpty() else "")
}
