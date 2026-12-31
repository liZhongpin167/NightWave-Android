package io.github.lizhongpin167.nightwave.lyrics

import io.github.lizhongpin167.nightwave.data.LyricLine
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.provider.qq.QQ_PREFIX
import io.github.lizhongpin167.nightwave.sync.Platform
import io.github.lizhongpin167.nightwave.sync.Recording
import io.github.lizhongpin167.nightwave.sync.Signature
import io.github.lizhongpin167.nightwave.sync.recording
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal interface LyricSources {
    fun owner(platform: Platform): String?
    fun songId(track: Track, origin: Platform): String
    suspend fun direct(track: Track, origin: Platform, owner: String): LyricResult
    suspend fun local(song: Recording): LyricResult
    suspend fun alternate(platform: Platform, owner: String, song: Recording): LyricResult
}

internal fun Track.lyricOrigin() = when {
    sourceId.startsWith(QQ_PREFIX) -> Platform.QQ
    sourceId.startsWith("kugou:") -> Platform.KUGOU
    sourceId == "spotify" && id.startsWith("spotify:track:") -> Platform.SPOTIFY
    else -> Platform.LOCAL
}

private fun Recording.safeToSearch(): Boolean =
    ms > 0 && Signature(this).valid && listOf(title, artists).all {
        it.length <= 250 && !it.contains("://") && !it.contains('\\') &&
            !it.startsWith("/") && !it.contains('@') && it.none { c -> c.isISOControl() }
    } && !title.contains('/')

private data class LookupKey(
    val origin: Platform, val id: String, val song: Recording, val accounts: Map<Platform, String>,
    val embedded: LyricResult.Found?, val allowPrivateSearch: Boolean,
    val crossPlatform: Boolean, val preferTranslated: Boolean
)
private data class Cached(val result: LyricResult, val stored: Long)

private fun LyricResult.Found.canAddTranslation() =
    lines.size in 1..2_000 && lines.none { it.hasBodyTranslation() }

// alternate() has already checked the recording. Require an unambiguous, exact
// match of the actual cues too: a matching duration alone cannot align lyrics.
private fun List<LyricLine>.uniqueCues(): Map<Long, LyricLine>? {
    val cues = mutableMapOf<Long, LyricLine>()
    for (line in this) {
        if (!line.text.isLyricBody()) continue
        if (cues.put(line.time, line) != null) return null
    }
    return cues
}

private fun LyricResult.Found.translatedBy(candidate: LyricResult.Found): LyricResult.Found? {
    if (candidate.lines.size !in 1..2_000 || candidate.lines.none { it.hasBodyTranslation() }) return null
    val original = lines.uniqueCues() ?: return null
    val other = candidate.lines.uniqueCues() ?: return null
    if (original.size != other.size || original.any { (time, line) ->
            other[time]?.text?.trim() != line.text.trim()
        }) return null
    var added = false
    val merged = lines.map { line ->
        val match = other[line.time]
        if (original[line.time] !== line || match == null || !match.hasBodyTranslation() ||
            match.translation.trim() == line.text.trim()) line
        else {
            added = true
            line.copy(translation = match.translation.trim())
        }
    }
    return if (added) copy(lines = merged) else null
}

/** Process memory only. Scope positive AND negative entries to the active accounts.
 * Never persist lyric text into the track, tags, playback queue or cloud library. */
internal class LyricResolver(
    private val sources: LyricSources,
    private val now: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val timeoutMs: Long = 5_000
) {
    private val cache = LinkedHashMap<LookupKey, Cached>(16, .75f, true)
    private val locks = Array(16) { Mutex() }

    @Synchronized private fun read(key: LookupKey): LyricResult? {
        val saved = cache[key] ?: return null
        val age = now() - saved.stored
        val ttl = if (saved.result == LyricResult.None) 5 * 60_000L else 30 * 60_000L
        if (age in 0 until ttl) return saved.result
        cache.remove(key)
        return null
    }

    @Synchronized private fun store(key: LookupKey, result: LyricResult) {
        if (result is LyricResult.Found && (result.lines.size > 2000 || result.plain.length > 100_000)) return
        cache[key] = Cached(result, now())
        if (cache.size > 32) cache.remove(cache.keys.first())
    }

    suspend fun lookup(
        track: Track, allowPrivateSearch: Boolean, crossPlatform: Boolean = true,
        preferTranslated: Boolean = false, localImport: LyricResult.Found? = null
    ): LyricResult = withContext(Dispatchers.IO) {
        val origin = track.lyricOrigin()
        val spotify = origin == Platform.SPOTIFY
        // Keep user cues authoritative. Only song metadata goes to a reader;
        // merge translations locally and only for an exact cue match.
        val embedded = if (spotify) null else (lyricContent(track.lyrics) as? LyricResult.Found)
            ?: localImport?.takeIf { origin == Platform.LOCAL }
        if (embedded != null && (!preferTranslated || !embedded.canAddTranslation())) return@withContext embedded
        // Local and server names stay on the device unless their owner opted in.
        val song = track.recording()
        val canMatch = song.ms > 0 && Signature(song).valid
        val searchOnline = crossPlatform && (origin != Platform.LOCAL || allowPrivateSearch) && song.safeToSearch()
        if (embedded != null && !searchOnline) return@withContext embedded
        val readers = listOf(Platform.QQ, Platform.KUGOU)
        val accounts = mutableMapOf<Platform, String>()
        var failed = false
        for (provider in readers) {
            if (provider != origin && !searchOnline) continue
            try {
                sources.owner(provider)?.takeIf { it.isNotBlank() }?.let { accounts[provider] = it }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { failed = true }
        }
        // A Spotify cover is a lyrics surface, even without a signed-in lyric reader.
        // Never substitute a local file or a previously cached account in that case.
        if (spotify && accounts.isEmpty()) return@withContext LyricResult.None
        if ((origin == Platform.QQ && accounts[origin] != track.sourceId) ||
            (origin == Platform.KUGOU && origin !in accounts)) return@withContext embedded ?: LyricResult.Unavailable
        if (embedded != null && accounts.keys.none { it != origin }) return@withContext embedded

        val id = try { sources.songId(track, origin) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { return@withContext embedded ?: LyricResult.Unavailable }
        val key = LookupKey(origin, id, song, accounts.toMap(), embedded, allowPrivateSearch,
            crossPlatform, preferTranslated)
        fun unchanged(only: Platform? = null) = try {
            key.id == sources.songId(track, origin) && accounts.all { (provider, owner) ->
                (only != null && provider != origin && provider != only) || sources.owner(provider) == owner
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { false }

        locks[key.hashCode().and(15)].withLock {
            currentCoroutineContext().ensureActive()
            if (!unchanged()) return@withLock embedded ?: LyricResult.Unavailable
            if (!failed) read(key)?.let { return@withLock it }
            var confirmedEmpty = false
            var original = embedded
            var originalProvider = origin
            var translated: LyricResult.Found? = null
            suspend fun trySource(provider: Platform, call: suspend () -> LyricResult) {
                val online = provider != Platform.LOCAL
                currentCoroutineContext().ensureActive()
                val result = try {
                    withTimeoutOrNull(if (online) timeoutMs else 1_500L) { call() }
                        ?: LyricResult.Unavailable
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { LyricResult.Unavailable }
                currentCoroutineContext().ensureActive()
                when (result) {
                    is LyricResult.Found -> {
                        val base = original
                        if (base == null) {
                            original = result
                            originalProvider = provider
                        } else translated = base.translatedBy(result)
                    }
                    LyricResult.None -> if (online) confirmedEmpty = true
                    LyricResult.Unavailable -> if (online) failed = true
                }
            }

            if (original == null) accounts[origin]?.let { owner ->
                trySource(origin) { sources.direct(track, origin, owner) }
            }
            // The Spotify-alone and cross-platform-off gates above must run before
            // this index. With a connected reader, keep an exact on-device hit.
            if (original == null && canMatch) trySource(Platform.LOCAL) { sources.local(song) }
            if (searchOnline) for ((provider, owner) in accounts) {
                val base = original
                if (translated != null || (base != null && (!preferTranslated || !base.canAddTranslation()))) break
                if (provider == origin) continue
                if (!unchanged()) break
                trySource(provider) { sources.alternate(provider, owner, song) }
            }
            currentCoroutineContext().ensureActive()
            if (!unchanged()) {
                // A secondary account changing invalidates its layer, not the still-owned original.
                if (embedded != null) return@withLock embedded
                if (preferTranslated && unchanged(originalProvider)) return@withLock original ?: LyricResult.Unavailable
                return@withLock LyricResult.Unavailable
            }
            val result = translated ?: original ?: if (failed && !confirmedEmpty) LyricResult.Unavailable else LyricResult.None
            // A temporary outage isn't a reliable negative; retry on the next visit.
            if (!failed && accounts.isNotEmpty()) store(key, result)
            result
        }
    }
}
