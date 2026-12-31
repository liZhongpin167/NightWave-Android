package io.github.lizhongpin167.nightwave.lyrics.ai

import android.content.Context
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.lyrics.LibraryLyricSources
import io.github.lizhongpin167.nightwave.lyrics.LyricResult
import io.github.lizhongpin167.nightwave.lyrics.LyricResult.Found
import io.github.lizhongpin167.nightwave.lyrics.hasBodyTranslation
import io.github.lizhongpin167.nightwave.lyrics.lyricOrigin
import io.github.lizhongpin167.nightwave.provider.kugou.kgSongKey
import io.github.lizhongpin167.nightwave.sync.Platform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

// Decide once for the original song, before offering a cached layer or a translation.
// Even a partial platform translation wins. Eligibility alone never grants consent.
internal fun eligibleForAi22(settings: AiSettings, showTranslation: Boolean, result: LyricResult?): Boolean =
    settings.enabled && settings.hasKey && showTranslation && result is Found &&
        result.lines.none { it.hasBodyTranslation() } && AiLyrics.canTranslate(result)

// Only local identity lookups. In particular KuGou's track.id and sourceId contain a queue UUID,
// so they cannot be used for paid translations that must survive a new queue.
internal suspend fun NightWaveApp.recordingScope(track: Track): String {
    val origin = track.lyricOrigin()
    if (track.id.isBlank() || track.sourceId.isBlank()) fail(AiError.ACCOUNT)
    if (origin == Platform.LOCAL) {
        val source = repository.dao.source(track.sourceId) ?: fail(AiError.ACCOUNT)
        return fingerprint(origin.name, source.kind, source.id, source.endpoint, source.port.toString(),
            source.username, source.serviceSource, track.id, track.remoteId, track.duration.toString())
    }
    val sources = LibraryLyricSources(this)
    val account = sources.owner(origin)?.takeIf(String::isNotBlank) ?: fail(AiError.ACCOUNT)
    val recording = when (origin) {
        Platform.KUGOU -> {
            val details = kugou.details(track.id) ?: fail(AiError.ACCOUNT)
            if (details.track.identity.accountId != account) fail(AiError.ACCOUNT)
            kgSongKey(details)
        }
        Platform.QQ -> {
            if (track.sourceId != account) fail(AiError.ACCOUNT)
            track.remoteId.ifBlank { track.id }
        }
        else -> track.id
    }
    return fingerprint(origin.name, account, recording, track.duration.toString())
}

internal class AiLyrics internal constructor(
    private val store: AiStore,
    private val chat: AiChat,
    private val recording: suspend (Track) -> String
) {
    companion object {
        @Volatile private var instance: AiLyrics? = null

        fun get(context: Context): AiLyrics = instance ?: synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                AiLyrics(AiStore(app.noBackupFilesDir.resolve("lyric-ai-v1")), TextChat) { track ->
                    (app as? NightWaveApp)?.recordingScope(track) ?: fail(AiError.ACCOUNT)
                }.also { instance = it }
            }
        }

        fun valid(settings: AiSettings) = try { settings.chatUrl(); true } catch (_: AiException) { false }
        fun canTranslate(base: Found) = try { base.missingRows(); true } catch (_: AiException) { false }
    }

    private val profiles = MutableStateFlow(store.settings)
    val settings: StateFlow<AiSettings> = profiles.asStateFlow()
    private val directory = MutableStateFlow(store.savedProfiles)
    val savedProfiles: StateFlow<List<AiSettings>> = directory.asStateFlow()
    private val changes = MutableStateFlow(0L)
    val revision: StateFlow<Long> = changes.asStateFlow()

    // No monitor is held over a network call. A settings/consent change invalidates outstanding calls,
    // not only their UI, and shares the lock with the final cache commit.
    private val lock = Any()
    private val pending = mutableMapOf<String, Job>()
    // Record only opaque layer IDs. Reopening the player after a failed batch should
    // not immediately charge for the same rows again. Never schedule a background retry.
    private data class Failure(val at: Long, val reason: AiError)
    private val failedAt = linkedMapOf<String, Failure>()

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) {
        try { block() }
        catch (e: CancellationException) { throw e }
        catch (e: AiException) { throw e }
        catch (_: Exception) { fail(AiError.STORAGE) }
    }

    private fun changed() {
        profiles.value = store.settings
        directory.value = store.savedProfiles
        changes.value++
        pending.values.toList().forEach { it.cancel() }
        pending.clear()
        failedAt.clear()
    }

    suspend fun save(settings: AiSettings, apiKey: String = "") = io {
        synchronized(lock) {
            store.save(settings, apiKey)
            changed()
        }
    }

    suspend fun activate(profileId: String) = io {
        synchronized(lock) {
            store.activate(profileId)
            changed()
        }
    }

    suspend fun deleteProfile(profileId: String) = io {
        synchronized(lock) {
            store.deleteProfile(profileId)
            changed()
        }
    }

    suspend fun forgetKey() = io {
        synchronized(lock) {
            if (!store.settings.hasKey) return@synchronized
            store.save(store.settings.copy(enabled = false), "", forget = true)
            changed()
        }
    }

    suspend fun clear() = io {
        synchronized(lock) {
            try { store.clear() } finally { changed() }
        }
    }

    private suspend fun ownerScope(track: Track): String {
        currentCoroutineContext().ensureActive()
        return try { recording(track).ifBlank { fail(AiError.ACCOUNT) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { fail(AiError.ACCOUNT) }
    }

    private suspend fun scopedId(track: Track, base: Found, profile: AiSettings): String =
        base.layerId(ownerScope(track), profile)

    // Bind the operation to the current account, provider and exact lyric layer.
    // This is a local opaque ID; never send or display it.
    suspend fun confirmationId(track: Track, base: Found, expected: AiSettings): String = io {
        if (expected !== settings.value) fail(AiError.STALE)
        scopedId(track, base, expected)
    }

    suspend fun remove(track: Track, base: Found, expectedId: String? = null) = io {
        val profile = settings.value
        val id = scopedId(track, base, profile)
        synchronized(lock) {
            if (profile !== store.settings || (expectedId != null && expectedId != id)) fail(AiError.STALE)
            store.remove(id)
            changed()
        }
    }

    private fun cachedLayer(id: String, base: Found): Found? {
        val answers = store.read(id) ?: return null
        return try { base.overlayCached(answers) } catch (_: AiException) { null }
    }

    suspend fun cached(track: Track, base: Found, expectedId: String? = null): Found? = io {
        val profile = settings.value
        if (!profile.enabled || !profile.hasKey || !canTranslate(base)) return@io null
        val epoch = revision.value
        val scope = ownerScope(track)
        val id = base.layerId(scope, profile)
        if (expectedId != null && expectedId != id) fail(AiError.STALE)
        val result = synchronized(lock) {
            if (profile !== store.settings || epoch != revision.value) return@synchronized null
            cachedLayer(id, base)
        } ?: return@io null
        if (ownerScope(track) == scope && profile === settings.value && epoch == revision.value) result else null
    }

    private fun begin(id: String, job: Job) {
        job.ensureActive()
        if (pending.containsKey(id)) fail(AiError.BUSY)
        pending[id] = job
    }

    private fun finish(id: String, job: Job) {
        synchronized(lock) { if (pending[id] === job) pending.remove(id) }
    }

    // The model and translation language need not be filled in to discover model IDs.
    // Keep the exact same endpoint/credential binding as a chat request. Never persist drafts.
    suspend fun models(settings: AiSettings, apiKey: String = ""): List<String> = io {
        val job = currentCoroutineContext().job
        val service = settings.copy(model = "discovery", language = "en")
        val url = service.chatUrl()
        val key = synchronized(lock) {
            store.credential(service, apiKey).also { begin("models", job) }
        }
        try {
            job.ensureActive()
            val models = chat.models(url, key)
            job.ensureActive()
            models.filterNot { it == key }
        } finally { finish("models", job) }
    }

    // Test only the draft. Nothing is persisted, and no provider or library lookup occurs.
    suspend fun test(settings: AiSettings, apiKey: String = "") = io {
        val job = currentCoroutineContext().job
        val rows = listOf(AiRow(0, "The sun is out."))
        val key = synchronized(lock) {
            store.credential(settings, apiKey).also { begin("test", job) }
        }
        try {
            rows.validate(chat.complete(settings.chatUrl(), key, settings.model, settings.language, rows))
            job.ensureActive()
        } finally { finish("test", job) }
    }

    // The caller supplies the final result *after* normal lyric and translation lookup.
    // No playlist enumeration, audio, track metadata or background polling.
    suspend fun automatic(
        track: Track, base: Found, visible: Boolean, expected: AiSettings, epoch: Long,
        userRetry: Boolean = false, reportCooling: Boolean = false
    ): Found? = io {
        if (settings.value !== expected || revision.value != epoch || !eligibleForAi22(expected, visible, base))
            return@io null
        val id = confirmationId(track, base, expected)
        val cooling = synchronized(lock) {
            failedAt[id]?.takeIf { System.nanoTime() - it.at < 60_000_000_000L }
        }
        if (cooling != null && !userRetry) {
            if (reportCooling) fail(cooling.reason)
            return@io null
        }
        try {
            translate(track, base, consent = expected.enabled, expected = expected,
                expectedRevision = epoch, expectedId = id).also {
                synchronized(lock) { if (revision.value == epoch) failedAt.remove(id) }
            }
        } catch (e: AiException) {
            synchronized(lock) {
                if (revision.value == epoch && e.reason != AiError.BUSY && e.reason != AiError.STALE) {
                    failedAt[id] = Failure(System.nanoTime(), e.reason)
                    if (failedAt.size > 64) failedAt.remove(failedAt.keys.first())
                }
            }
            throw e
        }
    }

    // Cached answers win before credentials are opened. Any settings change cancels in-flight calls.
    suspend fun translate(
        track: Track, base: Found, consent: Boolean, expected: AiSettings,
        expectedRevision: Long = revision.value,
        expectedId: String? = null,
        onProgress: suspend (completed: Int, total: Int) -> Unit = { _, _ -> }
    ): Found = io {
        if (!consent || !expected.enabled) fail(AiError.DISABLED)
        val job = currentCoroutineContext().job
        fun guard() {
            job.ensureActive()
            if (expected !== settings.value || revision.value != expectedRevision) fail(AiError.STALE)
        }
        guard()
        val source = base.copy(lines = base.lines.toList())
        val rows = source.missingRows()
        val scope = ownerScope(track)
        val id = source.layerId(scope, expected)
        if (expectedId != null && expectedId != id) fail(AiError.STALE)
        suspend fun checkSource() {
            guard()
            if (ownerScope(track) != scope || base != source) fail(AiError.STALE)
            guard()
        }
        // Claim a cache miss under the same lock as a completed request's cache commit.
        val (cached, credential) = synchronized(lock) {
            guard()
            val hit = cachedLayer(id, source)
            val secret = if (hit == null) store.credential(expected, "").also { begin(id, job) } else null
            hit to secret
        }
        if (cached != null) {
            checkSource()
            return@io cached
        }
        try {
            val key = checkNotNull(credential)
            val batches = rows.requestRows().batches()
            val translations = mutableMapOf<String, String>()
            guard()
            onProgress(0, batches.size)
            for ((index, batch) in batches.withIndex()) {
                checkSource()
                val response = chat.complete(expected.chatUrl(), key, expected.model, expected.language, batch)
                checkSource()
                val validated = batch.validate(response)
                batch.forEach { row -> translations[row.text] = validated.getValue(row.id) }
                onProgress(index + 1, batches.size)
            }
            // Persist the expanded IDs, not just the first occurrence. Old cached translations
            // with different translations per verse remain valid, and no partial file is visible.
            val answers = rows.map { AiAnswer(it.id, translations.getValue(it.text)) }
            val result = source.overlay(answers)
            checkSource()
            synchronized(lock) {
                guard()
                // Recheck cancellation after encoding/writing a long translation, before publish.
                store.write(id, answers) { guard() }
            }
            checkSource()
            result
        } finally { finish(id, job) }
    }
}
