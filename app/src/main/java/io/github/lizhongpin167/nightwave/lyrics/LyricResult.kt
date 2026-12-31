package io.github.lizhongpin167.nightwave.lyrics

import io.github.lizhongpin167.nightwave.data.LyricLine
import io.github.lizhongpin167.nightwave.data.Lyrics
import io.github.lizhongpin167.nightwave.sync.Pick
import io.github.lizhongpin167.nightwave.sync.Recording
import io.github.lizhongpin167.nightwave.sync.selectRecording

/** A search with no matching recording is not a failed lyrics request. */
internal sealed interface LyricResult {
    data class Found(val lines: List<LyricLine>, val plain: String = "") : LyricResult
    data object None : LyricResult
    data object Unavailable : LyricResult
}

private val meta = Regex("""(?i)^\[(?:(?:ti|ar|al|by|au|length|offset|re|ve|id|tool|language|kana|hash|sign|qq|total|languageType):[^\]]*|\d{1,7}:\d{2}(?:[.:]\d{1,3})?)]$""")
private val punctuation = Regex("""[\s\p{P}\p{Cf}]+""")
private val placeholders = setOf(
    "暂无歌词", "暂时没有歌词", "暂无歌词信息", "暂无匹配歌词", "无歌词", "歌词暂无", "未找到歌词",
    "纯音乐请欣赏", "纯音乐请您欣赏", "此歌曲为没有填词的纯音乐请您欣赏",
    "此歌曲为没有填词的纯音乐请欣赏", "本歌曲为没有填词的纯音乐请您欣赏",
    "nolyrics", "nolyricsavailable", "lyricsnotavailable", "instrumental", "纯音乐",
    "此歌曲暂无歌词", "此歌曲为纯音乐", "纯音乐无歌词", "纯音乐敬请欣赏", "纯音乐请聆听"
)
// Only anchored role labels are metadata. A credit stays in the original timeline,
// but neither its text nor an existing translation of it is a translated verse.
private val credit = Regex(
    """(?i)^(?:(?:作曲|编曲|作词|作词作曲|填词|词曲|制作人|词|曲|演唱|歌手|专辑|歌曲名|混音|母带|录音|和声|翻译|""" +
        """artist|composer|album|title|lyricists?|lyrics?|music|writers?|songwriters?|producer|arranger|vocals?|translation)\s*[:：]|""" +
        """(?:lyrics?|words|music|written|produced|composed|arranged|mixed|mastered|performed|recorded|translated|vocals?|""" +
        """(?:words|lyrics|written)\s*(?:&|and)\s*(?:music|produced))\s+by\s*[:：]|(?:lyrics|produced)\s+by\s+\S)"""
)
private fun String.trimCue() = trim().trim('\uFEFF', '\u200B').trim()
internal fun String.isLyricCredit() = credit.containsMatchIn(trimCue())
internal fun LyricLine.hasBodyTranslation() =
    translation.isNotBlank() && translation.trim() != "//" && text.isLyricBody()

internal fun String.isLyricBody(): Boolean {
    val line = trimCue()
    if (line.isBlank() || line == "//" || meta.matches(line) || credit.containsMatchIn(line)) return false
    if (line.length > 100) return true
    val normalized = line.replace(punctuation, "").lowercase()
    return normalized.isNotEmpty() && normalized !in placeholders
}

/** Keep the original word offsets, blank timing marks, translations and transliterations.
 * A metadata-only LRC or an instrumental notice should never stop the next lookup. */
internal fun lyricContent(text: String = "", timed: List<LyricLine> = emptyList()): LyricResult {
    if (timed.any { it.text.isLyricBody() }) return LyricResult.Found(timed)
    if (text.isBlank()) return LyricResult.None
    io.github.lizhongpin167.nightwave.lyrics.ai.AiTagText.decode(text)?.let { return it }
    val decoded = Lyrics.parse(text)
    if (decoded.any { it.text.isLyricBody() }) return LyricResult.Found(decoded)
    if (decoded.isNotEmpty()) return LyricResult.None
    val plain = Lyrics.original(text).trim().removePrefix("\uFEFF").trim()
    return if (plain.lineSequence().any { it.isLyricBody() }) LyricResult.Found(emptyList(), plain)
        else LyricResult.None
}

// A lyric has no side effects, but even a single live/studio mismatch breaks the time axis.
// Reuse the collection rules: a unique recording, full credits and a duration within 2 s.
internal fun lyricMatch(song: Recording, candidates: List<Pick>): Pick? =
    selectRecording(song, candidates).automatic
