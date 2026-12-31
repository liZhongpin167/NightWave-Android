package io.github.lizhongpin167.nightwave.sync

import android.content.Context
import android.content.res.Resources
import android.widget.Toast
import androidx.core.content.edit
import com.musicone.source.sdk.SourceTrackDetails
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.orbit.checkMembership
import io.github.lizhongpin167.nightwave.orbit.kind
import io.github.lizhongpin167.nightwave.orbit.libraryPath
import io.github.lizhongpin167.nightwave.provider.kugou.invalidateDisplayLikes
import io.github.lizhongpin167.nightwave.provider.kugou.kgSongKey
import io.github.lizhongpin167.nightwave.provider.kugou.likedForDisplay
import io.github.lizhongpin167.nightwave.unified.UnifiedCatalog
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicLong

internal data class SyncTask(
    val id: Long, val source: Platform, val sourceAccount: String, val song: Recording,
    val target: Platform, val targetAccount: String, val generation: Long,
    val result: LikeResult = LikeResult.RUNNING, val options: List<Pick> = emptyList(),
    val removing: Boolean = false, val sourceId: String? = null, val picked: Pick? = null,
    val reversible: Boolean = true, val reviewVersion: Boolean = false,
    val writeKey: String? = null, val optionKeys: Map<Pick, String> = emptyMap()
) {
    // The local row ID is only for an in-memory membership check. Keep it out of
    // the receipt journal and never turn local likes into remote undo groups.
    val origin get() = LikePoint(source, sourceAccount, song, sourceId.takeUnless { source == Platform.LOCAL }, reversible)
    val event get() = origin.eventFor(sourceId)
    fun touches(point: LikePoint) = origin.sameItem(point) || picked?.let {
        LikePoint(target, targetAccount, it.song, it.key).sameItem(point)
    } == true

    fun pendingRetry(chosen: Pick?): SyncTask? {
        if (result !in setOf(LikeResult.FAILED, LikeResult.UNKNOWN, LikeResult.PERMISSION,
                LikeResult.MISSING, LikeResult.CHOOSE)) return null
        if (removing) return null
        if (chosen != null && chosen !in options || result == LikeResult.CHOOSE && chosen == null) return null
        return copy(result = LikeResult.RUNNING, options = emptyList(), picked = chosen ?: picked,
            writeKey = if (chosen == null) writeKey else optionKeys[chosen], optionKeys = emptyMap())
    }

    // Never discard aliases when evaluating a live search. A previously confirmed
    // display row must still lead to the same single provider write key.
    fun resolveRows(rows: List<MatchRow>) = resolve(rows.map { it.pick }) { rows.uniqueRow(it)?.writeKey }

    fun resolve(candidates: List<Pick>, keyFor: (Pick) -> String? = { it.key }): SyncTask {
        val strict = selectRecording(song, candidates)
        val related = strict.choices.isEmpty()
        val choices = if (related) relatedLikeChoices(song, candidates) else strict.choices
        val choice = if (picked == null) strict.automatic ?: sameReleaseCopy(song, candidates) else
            choices.firstOrNull { it == picked && related == reviewVersion }
        if (choice != null) {
            val key = keyFor(choice)
            if (key != null && (writeKey == null || writeKey == key)) return copy(picked = choice, writeKey = key)
        }
        if (choices.isEmpty()) return copy(result = LikeResult.MISSING)
        // Dropping conflicting rows BEFORE matching could promote a weaker
        // candidate to an automatic save. Offer only safe manual choices instead.
        val safe = choices.mapNotNull { pick -> keyFor(pick)?.let { pick to it } }.toMap()
        return copy(result = LikeResult.CHOOSE, options = safe.keys.toList(), picked = null,
            reviewVersion = related, writeKey = null, optionKeys = safe)
    }
}

internal fun List<MatchRow>.uniqueRow(pick: Pick?): MatchRow? =
    filter { it.pick == pick }.distinctBy { it.writeKey }.singleOrNull()?.takeIf { it.writeKey.isNotBlank() }

// Keep the local row ID in the event queue only, never in the receipt ledger.
private fun LikePoint.eventFor(id: String?) =
    if (platform == Platform.LOCAL) copy(key = id, reversible = false) else this

internal class LikeCapture(
    val source: Platform, val generation: Long, val targets: Set<Platform>, val accounts: Map<Platform, String?>
) {
    fun matches(platform: Platform, account: String, epoch: Long) =
        source == platform && accounts[platform] == account && generation == epoch
}

// The gateways invoke beforeWrite at the final provider dispatch, not before
// directory/membership reads. Once sent, finish the receipt before queued undo.
internal class LikeWriteGuard(
    private val valid: () -> Boolean,
    private val current: () -> Boolean,
    private val pending: (LikePoint) -> Boolean,
    var target: LikePoint? = null
) {
    @Volatile private var sent = false
    private fun unchanged() = current() && target?.let(pending) != true
    fun allowed() = valid() && (sent || unchanged())
    fun dispatch(queue: LikeLedgerQueue) = LikeDispatch {
        // The queue registers superseding events under this same monitor. The
        // ordering decision is atomic; no provider IO runs inside the monitor.
        synchronized(queue) {
            (target != null && valid() && unchanged()).also { if (it) sent = true }
        }
    }
}

internal class LikeSync(internal val app: NightWaveApp) {
    val api = LikeGateways(app)
    private val prefs = app.getSharedPreferences("like_sync_v1", Context.MODE_PRIVATE)
    private val revision = AtomicLong()
    private val sequence = AtomicLong()
    internal val lanes = Platform.entries.associateWith { Mutex() }
    private val enabledState = MutableStateFlow(prefs.getBoolean("enabled", false))
    val enabled = enabledState.asStateFlow()
    private val selected = MutableStateFlow(Platform.entries.filter {
        it != Platform.LOCAL && prefs.getBoolean(it.name, true)
    }.toSet())
    val targets = selected.asStateFlow()
    private val results = MutableStateFlow<List<SyncTask>>(emptyList())
    val history = results.asStateFlow()
    private val direct = MutableStateFlow<Map<String, LikeResult>>(emptyMap())
    private val kgPending = KgPending(direct) { app.kugou.owner() }
    val kgState = direct.asStateFlow()

    private val ledger = LikeLedger(
        read = { prefs.getString("receipts_13", null) },
        save = { check(prefs.edit().putString("receipts_13", it).commit()) }
    )
    private val queue = LikeLedgerQueue(app.scope) {
        withContext(Dispatchers.Main.immediate) { Toast.makeText(app, R.string.sync_failed, Toast.LENGTH_SHORT).show() }
    }

    init {
        // A process exit during a slow request must not revive pre-opt-out receipts.
        // Replay only local revocations, never any network operation.
        for (platform in listOf<Platform?>(null) + Platform.entries) {
            val token = prefs.getLong(revocationKey(platform), 0L)
            if (token > 0) revoke(platform, token)
        }
        app.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            api.kgChanged.collect { (owner, song, result) ->
                if (owner != runCatching { app.kugou.owner() }.getOrNull()) return@collect
                app.kugou.account.invalidateDisplayLikes()
                if (!kgIsLiked(result) && result != LikeResult.REMOVED && result != LikeResult.ABSENT) return@collect
                app.kugou.displayLikes.remember(owner, song, kgIsLiked(result))
                val key = kgSongKey(song)
                direct.update { if (it[key] == LikeResult.RUNNING) it else it + (key to result) }
            }
        }
    }

    private fun revocationKey(platform: Platform?) = "retire_13_" + (platform?.name ?: "all")

    private fun revoke(platform: Platform?, token: Long) = queue.submit {
        ledger.forget(platform)
        val key = revocationKey(platform)
        synchronized(this@LikeSync) {
            if (prefs.getLong(key, 0L) == token) prefs.edit { remove(key) }
        }
    }

    @Synchronized private fun settings(platform: Platform?, on: Boolean?) {
        val key = revocationKey(platform)
        val token = prefs.getLong(key, 0L) + 1L
        prefs.edit {
            if (on != null) putBoolean(platform?.name ?: "enabled", on)
            if (on != true) putLong(key, token)
        }
        if (on != true) revoke(platform, token)
    }

    fun switch(on: Boolean) {
        enabledState.value = on
        revision.incrementAndGet()
        results.value = emptyList()
        settings(null, on)
    }

    fun select(platform: Platform, on: Boolean) {
        if (platform == Platform.LOCAL) return
        selected.update { if (on) it + platform else it - platform }
        revision.incrementAndGet()
        results.value = emptyList()
        settings(platform, on)
    }

    fun clear(platform: Platform, retainMigration: Boolean = false) {
        app.migrationSignedOut(platform, retainMigration)
        if (platform == Platform.KUGOU) kgPending.clear()
        revision.incrementAndGet()
        results.value = emptyList()
        settings(platform, null)
    }

    // Capture before starting the source request. A callback must never enroll a
    // target which was signed out (or an entirely different account) at the tap.
    fun capture(source: Platform): LikeCapture {
        val epoch = revision.get()
        val chosen = targets.value
        val accounts = if (!enabled.value) emptyMap() else (chosen + source).associateWith {
            runCatching { api.owner(it) }.getOrNull()?.takeIf(String::isNotBlank)
        }
        return LikeCapture(source, epoch, chosen, accounts)
    }

    // Only explicit, successful user actions enter here. Provider adapters report
    // their own changes to views, never back to these callbacks.
    fun added(source: Platform, owner: String?, song: Recording, sourceId: String? = null,
              reversible: Boolean = true, tap: LikeCapture = capture(source)) =
        observe(source, owner, song, sourceId, removing = false, reversible = reversible, tap = tap)

    fun removed(source: Platform, owner: String?, song: Recording, sourceId: String? = null,
                tap: LikeCapture = capture(source)) =
        observe(source, owner, song, sourceId, removing = true, reversible = false, tap = tap)

    // A negative lookup supersedes queued work, but is not an undo. Retire the
    // old link after any in-flight receipt so it cannot recreate the association.
    internal fun absentKg(account: String, pick: Pick) {
        val point = LikePoint(Platform.KUGOU, account, pick.song, pick.key)
        queue.observe(point) { retire(point.platform, account, pick) }
    }

    /** A deliberate new save wins over any old undo waiting in the same account lane. */
    suspend fun beforeSave(platform: Platform, account: String, id: String?, song: Recording) {
        if (account.isBlank() || id.isNullOrBlank()) return
        withContext(Dispatchers.IO) {
            try { retire(platform, account, Pick(id, song)) }
            catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { throw IllegalArgumentException("Cannot retire previous save", failure) }
        }
    }

    /** Called on IO under the destination lane before a separate save acquires an ID. */
    fun retire(platform: Platform, account: String, pick: Pick) {
        val point = LikePoint(platform, account, pick.song, pick.key)
        synchronized(ledger) {
            ledger.retire(point)
            results.update { prior -> prior.filterNot { it.touches(point) } }
        }
    }

    private fun observe(source: Platform, owner: String?, song: Recording, id: String?,
                        removing: Boolean, reversible: Boolean, tap: LikeCapture) {
        api.changed(source)
        if (!enabled.value || owner.isNullOrBlank() || song.title.isBlank() || song.artists.isBlank()) return
        if (source == Platform.LOCAL && (song.title.contains('/') || song.title.contains('\\') ||
            song.artists.contains('\\') || song.artists.contains("://"))) return
        val sourceId = id?.takeIf(String::isNotBlank)
        val origin = LikePoint(source, owner, song, sourceId.takeUnless { source == Platform.LOCAL }, reversible)
        if (removing && sourceId == null) return
        val event = origin.eventFor(sourceId)
        val epoch = tap.generation
        val chosen = tap.targets
        val accounts = tap.accounts
        queue.observe(event) action@{ current ->
            if (!current()) return@action
            if (removing && source == Platform.LOCAL) {
                // A local untap invalidates pending saves only. No remote deletion.
                results.update { rows -> rows.filterNot { it.event.sameItem(event) } }
                return@action
            }
            if (!enabled.value || !tap.matches(source, owner, revision.get()) || api.owner(source) != owner) {
                // Retire an old link even when settings changed during the removal:
                // it no longer authorizes deleting a later, independent save.
                if (removing) retire(source, owner, Pick(requireNotNull(sourceId), song))
                return@action
            }
            // Claim and publish together: a migration cannot retire the old receipt
            // between the claim and the point where it can invalidate a queued undo.
            val tasks = synchronized(ledger) {
                val group = if (removing) ledger.take(origin) else emptyList()
                if (group.isEmpty()) ledger.retire(origin) // same ID with changed metadata: no delete
                val affected = group + origin
                val plan = if (removing) {
                    undoTargets(group, origin, chosen, accounts).associate { it.platform to it.pick }
                } else {
                    targetsFor(source, chosen, accounts.filterValues { it != null }.keys).associateWith { null }
                }
                val tasks = plan.map { (target, pick) ->
                    SyncTask(sequence.incrementAndGet(), source, owner, song, target,
                        requireNotNull(accounts[target]), epoch, removing = removing, sourceId = sourceId,
                        picked = pick, reversible = reversible)
                }
                results.update { rows -> tasks + rows.filterNot { task -> affected.any { task.touches(it) } }
                    .take(30 - tasks.size) }
                tasks
            }
            coroutineScope { tasks.forEach { launch { run(it, current) } } }
        }
    }

    private fun valid(t: SyncTask) = enabled.value && t.generation == revision.get() &&
        t.target in targets.value && api.owner(t.source) == t.sourceAccount && api.owner(t.target) == t.targetAccount

    fun retry(task: SyncTask, chosen: Pick? = null) {
        val pending = task.pendingRetry(chosen) ?: return
        val prior = results.value
        if (task !in prior) return
        if (results.compareAndSet(prior, prior.map { if (it == task) pending else it }))
            queue.submit { run(pending) { !queue.pending(pending.event) } }
    }

    // Only an explicit cross-version confirmation pays for a fresh source lookup.
    // Do not infer continued membership from a stale history row or a title match.
    private suspend fun stillLiked(t: SyncTask): Boolean {
        val id = t.sourceId?.takeIf(String::isNotBlank) ?: return false
        return when (t.source) {
            Platform.LOCAL -> app.database.library().track(id)?.let { it.favorite && it.recording() == t.song } == true
            Platform.SPOTIFY -> id.kind() == "track" &&
                checkMembership(api.spotifySession(t.sourceAccount).call(libraryPath(id, true)))
            Platform.QQ, Platform.KUGOU -> {
                val row = UnifiedCatalog(app).likes(t.source, t.sourceAccount).singleOrNull {
                    it.platform == t.source && it.owner == t.sourceAccount &&
                        it.key.equals(id, ignoreCase = t.source == Platform.KUGOU)
                }
                row?.song == t.song
            }
        }
    }

    private suspend fun run(t: SyncTask, current: () -> Boolean) {
        var attempted = t
        val updated = try {
            lanes.getValue(t.target).withLock {
                val guard = LikeWriteGuard({ valid(t) && t in results.value }, current, queue::pending,
                    t.picked?.let { LikePoint(t.target, t.targetAccount, it.song, it.key) })
                val allowed = guard::allowed
                if (!allowed()) return@withLock t.copy(result = LikeResult.CHANGED)
                if (t.removing) {
                    // Never turn undo into an approximate search or another add.
                    val exact = requireNotNull(t.picked)
                    return@withLock t.copy(result = api.remove(t.target, t.targetAccount, exact, allowed))
                }
                if (t.reviewVersion && (!stillLiked(t) || !allowed()))
                    return@withLock t.copy(result = LikeResult.CHANGED)
                val rows = api.find(t.target, t.targetAccount, t.song, allowed)
                if (!allowed()) return@withLock t.copy(result = LikeResult.CHANGED)
                val resolved = t.resolveRows(rows)
                if (resolved.result != LikeResult.RUNNING) return@withLock resolved
                val row = rows.uniqueRow(resolved.picked)?.takeIf { it.writeKey == resolved.writeKey }
                    ?: return@withLock t.copy(result = LikeResult.CHANGED)
                val target = LikePoint(t.target, t.targetAccount, row.pick.song, row.pick.key)
                guard.target = target
                if (!allowed()) return@withLock t.copy(result = LikeResult.CHANGED)
                attempted = resolved
                // Once a write has started, finish reading the receipt even if
                // an undo is already queued. It may be the only proof of ADDED.
                val receipt = row.add(guard.dispatch(queue))
                synchronized(ledger) {
                    if (results.value.any { it.id == t.id } && t.generation == revision.get())
                        ledger.record(t.origin, target, receipt)
                }
                attempted.copy(result = receipt)
            }
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            attempted.copy(result = LikeResult.UNKNOWN)
        }
        catch (_: NeedPermission) { attempted.copy(result = LikeResult.PERMISSION) }
        catch (_: Exception) { attempted.copy(result = LikeResult.FAILED) }
        results.update { rows -> rows.map { if (it.id == t.id) updated else it } }
    }

    suspend fun checkKg(song: SourceTrackDetails) {
        val key = kgSongKey(song)
        if (direct.value[key] == LikeResult.RUNNING) return
        val account = song.track.identity.accountId ?: return
        try {
            lanes.getValue(Platform.KUGOU).withLock {
                val prior = direct.value[key]
                if (prior == LikeResult.RUNNING || account != app.kugou.owner()) return@withLock
                // The read-only index owns freshness. UI outcomes (including failed
                // writes) must not become a second, permanent membership cache.
                val liked = withContext(Dispatchers.IO) { app.kugou.account.likedForDisplay(song) }
                if (account == app.kugou.owner()) direct.applyKgLookup(key, prior, liked)
            }
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { /* A tap always checks again before adding. */ }
    }

    fun addKg(song: SourceTrackDetails, res: Resources) = changeKg(song, res, removing = false)

    internal fun changeKg(song: SourceTrackDetails, res: Resources, removing: Boolean) {
        val identity = song.track.identity
        val account = identity.accountId ?: return
        val key = kgSongKey(song)
        val tap = capture(Platform.KUGOU)
        kgPending.submit(app.scope, lanes.getValue(Platform.KUGOU), key, account, removing, request = { allowed ->
            if (removing) {
                val outcome = api.removeKugou(song, allowed)
                if (outcome == LikeResult.ABSENT && allowed())
                    absentKg(account, Pick(identity.remoteId, song.recording()))
                outcome
            } else {
                beforeSave(Platform.KUGOU, account, identity.remoteId, song.recording())
                api.kugou(song, guard = allowed)
            }
        }) { result, current ->
            if (!current()) return@submit
            if (removing && result == LikeResult.REMOVED)
                removed(Platform.KUGOU, account, song.recording(), identity.remoteId, tap = tap)
            if (!removing && result == LikeResult.ADDED)
                added(Platform.KUGOU, account, song.recording(), identity.remoteId, tap = tap)
            val label = if (removing) kgRemovalLabel(result) else when (result) {
                LikeResult.ADDED -> R.string.kg_added
                LikeResult.PRESENT -> R.string.kg_present
                LikeResult.UNKNOWN -> R.string.sync_unknown
                else -> R.string.sync_failed
            }
            withContext(Dispatchers.Main.immediate) {
                if (current()) Toast.makeText(app, res.getString(label), Toast.LENGTH_SHORT).show()
            }
        }
    }
}
