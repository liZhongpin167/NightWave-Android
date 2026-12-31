package io.github.lizhongpin167.nightwave.sync

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.text.Normalizer
import java.util.Locale

internal enum class Platform { QQ, SPOTIFY, KUGOU, LOCAL }
// ABSENT is a successful negative lookup, not a receipt for a deletion by this client.
internal enum class LikeResult { RUNNING, ADDED, PRESENT, CHOOSE, MISSING, PERMISSION, FAILED, UNKNOWN, CHANGED, REMOVED, ABSENT }

internal data class Recording(val title: String, val artists: String, val album: String, val ms: Long) {
    val term get() = (title.trim() + " " + artists.split(creditBreak).first().trim()).take(120)
        .dropLastWhile { it.isHighSurrogate() }
}
internal data class Pick(val key: String, val song: Recording)
internal data class Selection(val automatic: Pick?, val choices: List<Pick>)

// Keep compact Latin names such as AC/DC intact; Chinese credits can use an unspaced slash.
private val creditBreak = Regex(
    """[、；;，,]|(?<![a-z])/|/(?![a-z])|\s+(?:&|(?:ft|feat|featuring)\.?)\s+""", RegexOption.IGNORE_CASE
)
private val featured = Regex("""[\[(]\s*(?:feat|ft|featuring)\.?\s+([^)\]]+)[)\]]$""")
private val spaces = Regex("""\s+""")
// Latin word boundaries must work next to CJK text and years, e.g. 小岛Live2024.
private val edition = Regex(
    """(?<![a-z])(?:live|concert|remix|mix|dj|acoustic|unplugged|instrumental|cover|karaoke|demo|""" +
        """remaster(?:ed)?|re-?recorded|edit|extended|sped[- ]?up|slowed|reverb|clean|explicit|mono|stereo|version)(?![a-z])""" +
        """|版|现场|現場|演唱会|演唱會|翻唱|伴奏|纯音乐|純音樂|重制|重製|重录|重錄|加速|降速|慢速|混音|串烧|串燒"""
)
private val missing = setOf("", "-", "null", "unknown", "<unknown>", "n/a", "未知")
private val missingTitles = setOf("未知标题", "未知歌曲", "未命名歌曲", "不可用曲目", "unknown title", "unknown track", "unknown song")
private val missingArtists = setOf("未知歌手", "未知艺术家", "未知艺人", "群星", "unknown artist", "various artists")
private val missingAlbums = setOf("未知专辑", "unknown album")
private fun String.trimMetadata() = trim { it.isWhitespace() || it.isISOControl() || it.category == CharCategory.FORMAT }
private fun String.norm() = Normalizer.normalize(this, Normalizer.Form.NFKC).lowercase(Locale.ROOT)
    .replace('’', '\'').replace('–', '-').replace('—', '-').replace(spaces, " ").trimMetadata()

internal class Signature(song: Recording) {
    val title: String
    val artists: Set<String>
    val album = song.album.norm().takeUnless { it in missing || it in missingAlbums }.orEmpty()
    val ms = song.ms
    val valid: Boolean

    init {
        val full = song.title.norm()
        val guest = featured.find(full)
        title = full.removeSuffix(guest?.value.orEmpty()).trimMetadata()
        // Keep empty credits until validation: a guest in the title cannot replace a missing lead.
        artists = buildSet {
            song.artists.norm().split(creditBreak).mapTo(this) { it.trimMetadata() }
            guest?.groupValues?.get(1)?.split(creditBreak)?.mapTo(this) { it.trimMetadata() }
        }
        valid = title !in missing && title !in missingTitles && artists.none { it in missing || it in missingArtists }
    }

    // The caller checks title, full credits and duration independently.
    fun sameEdition(other: Signature): Boolean = album.isNotEmpty() && other.album.isNotEmpty() &&
        (album == other.album || (!edition.containsMatchIn(album) && !edition.containsMatchIn(other.album)))
}

private data class Match(val pick: Pick, val fullCredits: Boolean, val sameAlbum: Boolean, val confident: Boolean)

// Never pick by provider ranking. An exact recording with a unique ID may be saved
// immediately. Incomplete credits, uncertain timing and competing editions require a choice.
internal fun selectRecording(source: Recording, candidates: List<Pick>): Selection {
    val base = Signature(source)
    if (!base.valid) return Selection(null, emptyList())
    val possible = candidates.groupBy { it.key }.values.mapNotNull { rows ->
        val item = rows.first()
        // One remote ID must describe one recording, regardless of which row was returned first.
        if (item.key != item.key.trimMetadata() || item.key.norm() in missing || rows.any { it.song != item.song }) {
            return@mapNotNull null
        }
        val test = Signature(item.song)
        if (!test.valid || test.title != base.title || test.artists.none { it in base.artists }) return@mapNotNull null
        val known = base.ms > 0 && test.ms > 0
        val delta = if (known) kotlin.math.abs(base.ms - test.ms) else 0L
        if (delta > 8000) return@mapNotNull null
        Match(item, base.artists == test.artists, test.album.isNotEmpty() && test.album == base.album,
            known && delta <= 2000 && base.sameEdition(test))
    }
    // An unknown duration is not a reason to discard a competing ID. Resolve ambiguity
    // before truncating the UI list; an exact album can break a tie, search rank cannot.
    val complete = possible.filter { it.fullCredits }
    val preferred = complete.filter { it.sameAlbum }.ifEmpty { complete }
    val automatic = preferred.singleOrNull()?.takeIf { it.confident }?.pick
    val choices = possible.sortedWith(compareByDescending<Match> { it.fullCredits }
        .thenByDescending { it.sameAlbum }.thenByDescending { it.confident })
    return Selection(automatic, choices.take(8).map { it.pick })
}

// Only for a newly tapped heart, never for undo or a confirmed migration plan.
// Some catalogues list identical releases under multiple IDs. Collapse only
// indistinguishable copies; keep the original provider key for the receipt.
internal fun sameReleaseCopy(source: Recording, candidates: List<Pick>): Pick? {
    val base = Signature(source)
    if (!base.valid || base.album.isEmpty() || base.ms <= 0) return null
    val copies = candidates.groupBy { it.key }.mapNotNull { (key, rows) ->
        val item = rows.first()
        if (key != key.trimMetadata() || key.norm() in missing || rows.any { it.song != item.song })
            return@mapNotNull null
        val sig = Signature(item.song)
        if (!sig.valid || sig.title != base.title || sig.artists != base.artists || sig.album != base.album)
            return@mapNotNull null
        if (sig.ms <= 0 || kotlin.math.abs(sig.ms - base.ms) > 1_000L) return null
        item
    }
    if (copies.size < 2 || copies.maxOf { it.song.ms } - copies.minOf { it.song.ms } > 1_000L) return null
    return copies.minWithOrNull(compareBy<Pick> { kotlin.math.abs(it.song.ms - base.ms) }.thenBy { it.key })
}

internal fun targetsFor(origin: Platform, enabled: Set<Platform>, signedIn: Set<Platform>): Set<Platform> =
    enabled.intersect(signedIn) - origin - Platform.LOCAL

// Only the explicit source action creates a fan-out. A receiving service never calls back
// into fan-out. Re-read an uncertain write instead of submitting a second add.
internal suspend fun addOnce(
    allowed: () -> Boolean,
    contains: suspend () -> Boolean,
    write: suspend () -> Unit,
    verify: Boolean = true,
    requireReceipt: Boolean = false,
    onFailure: (Exception) -> Unit = {}
): LikeResult {
    if (!allowed()) return LikeResult.CHANGED
    val existing = contains()
    currentCoroutineContext().ensureActive()
    if (!allowed()) return LikeResult.CHANGED
    if (existing) return LikeResult.PRESENT
    val acknowledged = try {
        write()
        true
    } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
    catch (error: Exception) { onFailure(error); false }
    if (!allowed()) return LikeResult.CHANGED
    if (acknowledged && !verify) return LikeResult.ADDED
    val present = try {
        contains()
    } catch (cancel: kotlinx.coroutines.CancellationException) { throw cancel }
    catch (error: Exception) { onFailure(error); false }
    // A positive read proves membership, not who created it. Only a write receipt
    // may grant permission to undo this entry through the synchronization ledger.
    return when {
        !allowed() -> LikeResult.CHANGED
        !present -> LikeResult.UNKNOWN
        requireReceipt && !acknowledged -> LikeResult.PRESENT
        else -> LikeResult.ADDED
    }
}
