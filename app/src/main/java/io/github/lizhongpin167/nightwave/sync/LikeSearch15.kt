package io.github.lizhongpin167.nightwave.sync

import java.text.Normalizer
import java.util.Locale

// Read only trailing, labelled metadata. Parentheses and dashes can be part of a real title.
private val closingTag = Regex("""(?:\([^()]*\)|（[^（）]*）|\[[^\[\]]*]|【[^【】]*】)$""")
private val separator = Regex("""\s+-\s+|[–—]""")
private val guestTag = Regex("""^(?:ft|feat|featuring)\.?\s+\S""")
private val versionTag = Regex(
    """(?<![a-z])(?:remix|mix|explicit|clean|edit|version|live|concert|acoustic|unplugged|instrumental|""" +
        """cover|karaoke|demo|remaster(?:ed)?(?: \d{4})?|sped[- ]?up|slowed|reverb)$""" +
        """|^(?:live (?:at|in|from) |dj\b)|版$|版本$|现场|現場|翻唱|伴奏|纯音乐|純音樂|混音|重制|重製"""
)
private val distinctPerformance = Regex(
    """(?<![a-z])(?:live|concert|acoustic|unplugged|instrumental|cover|karaoke|demo|sped[- ]?up|slowed)(?![a-z])""" +
        """|现场|現場|演唱会|演唱會|翻唱|伴奏|纯音乐|純音樂|加速|降速|慢速|清唱|钢琴|鋼琴"""
)
private val tagSpaces = Regex("""\s+""")

private data class SearchTitle(val main: String, val versions: Set<String>) {
    fun compatible(other: SearchTitle): Boolean {
        if (versions == other.versions) return true
        // A missing label can be reviewed, but two different named mixes cannot stand in for one another.
        if (versions.isNotEmpty() && other.versions.isNotEmpty()) return false
        return (versions + other.versions).none { distinctPerformance.containsMatchIn(it) }
    }
}

private fun String.searchTitle(): SearchTitle {
    var main = trim()
    val versions = mutableSetOf<String>()
    while (main.isNotEmpty()) {
        val bracket = closingTag.find(main)
        val tail = bracket ?: separator.findAll(main).lastOrNull() ?: break
        val label = if (bracket != null) bracket.value.drop(1).dropLast(1) else main.substring(tail.range.last + 1)
        val tag = Normalizer.normalize(label, Normalizer.Form.NFKC).trim().lowercase(Locale.ROOT)
            .replace(tagSpaces, " ")
        when {
            guestTag.containsMatchIn(tag) -> Unit
            versionTag.containsMatchIn(tag) -> versions.add(tag)
            else -> break
        }
        main = main.substring(0, tail.range.first).trimEnd()
    }
    return SearchTitle(main, versions)
}

internal fun Recording.fallbackTerms(): List<String> {
    val core = copy(title = title.searchTitle().main)
    if (!Signature(this).valid || !Signature(core).valid) return emptyList()
    // Reuse the gateway's lead-credit split and UTF-16-safe 120-character limit for both queries.
    return listOf(core.term, core.copy(artists = "").term).map { it.trim() }
        .distinct().filterNot { it.isEmpty() || it == term.trim() }
}

/** Extra options for explicit confirmation only. Never return an automatic selection or a rewritten Pick. */
internal fun relatedLikeChoices(source: Recording, candidates: List<Pick>): List<Pick> {
    val base = Signature(source)
    if (!base.valid || base.ms <= 0) return emptyList()
    val title = source.title.searchTitle()
    // Detect conflicts BEFORE stripping metadata: two different editions could otherwise become identical.
    val originals = candidates.groupBy { it.key }.values.mapNotNull { rows ->
        rows.first().takeIf { item -> rows.all { it == item } }
    }.associateBy { it.key }
    val comparable = originals.values.mapNotNull { item ->
        val test = Signature(item.song)
        if (!test.valid || test.ms <= 0 || test.title == base.title ||
            test.artists.first() != base.artists.first()) return@mapNotNull null
        if (test.album != base.album && (distinctPerformance.containsMatchIn(test.album) ||
                distinctPerformance.containsMatchIn(base.album))) return@mapNotNull null
        val other = item.song.title.searchTitle()
        if (!title.compatible(other)) return@mapNotNull null
        item.copy(song = item.song.copy(title = other.main))
    }
    // Share the strict matcher's ID validation, normalized title equality, 8s window and choice cap.
    return selectRecording(source.copy(title = title.main), comparable).choices.map { originals.getValue(it.key) }
}
