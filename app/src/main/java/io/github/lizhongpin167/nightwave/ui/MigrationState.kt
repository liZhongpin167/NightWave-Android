package io.github.lizhongpin167.nightwave.ui

import androidx.compose.runtime.*
import com.musicone.source.kugou.Kg20Session
import com.musicone.source.sdk.SourceOperationException
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.sync.*
import io.github.lizhongpin167.nightwave.unified.QQPlaylist
import io.github.lizhongpin167.nightwave.unified.UnifiedSearchFailure
import io.github.lizhongpin167.nightwave.unified.searchFailure
import kotlinx.coroutines.*

/** Owned by NightWaveApp. UI reads the same state across all providers; only an explicit action
 * authorizes writes. Only data and receipts, never live provider callbacks, go to disk. */
internal class MigrationState(
    private val scope: CoroutineScope,
    private val api: MigrationBackend,
    private val foreground: () -> Unit = {},
    private val ui: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val journal: MigrationJournal? = null,
    private val retryDelay: suspend (Long) -> Unit = { delay(it) }
) {
    var accounts by mutableStateOf(emptyMap<Platform, MigrationAccount>()); private set
    var source by mutableStateOf(Platform.QQ); private set
    var target by mutableStateOf(Platform.KUGOU); private set
    var playlist by mutableStateOf<QQPlaylist?>(null); private set
    var playlists by mutableStateOf<List<QQPlaylist>?>(null)
    var incomplete by mutableStateOf(false); private set
    var unavailable by mutableIntStateOf(0); private set
    val rows = mutableStateListOf<MigrationRow>()
    var sourceCount by mutableIntStateOf(-1); private set
    var targetCount by mutableIntStateOf(-1); private set
    var reviewed by mutableStateOf(false); private set
    var operation by mutableIntStateOf(0); private set
    var notice by mutableIntStateOf(0); private set
    var processed by mutableIntStateOf(0); private set
    var total by mutableIntStateOf(0); private set
    private var job: Job? = null
    private var invalidated = false
    private var generation = 0L
    private var session: MigrationSession? = null
    private var pending by mutableStateOf<MigrationPlan?>(null)
    private var saved: MigrationCheckpoint? = null
    private var checkedDisk = false
    private var pageRequested = false
    private var userPaused = false
    var paused by mutableStateOf(false); private set
    var resumedWrite by mutableStateOf(false); private set
    var uncertain by mutableStateOf(false); private set
    val busy get() = operation != 0
    val ready get() = pending?.ready ?: 0
    val canRead get() = !busy && !paused && !reviewed && source != target && source in accounts && target in accounts

    fun restoreOnce() {
        if (journal == null || checkedDisk || busy) return
        checkedDisk = true
        recover(false)
    }

    fun resumeSaved() {
        if (!busy && paused) recover(true)
    }

    private fun recover(manual: Boolean) {
        val store = journal ?: return
        launch(R.string.migration_reading) {
            val data = withContext(io) { store.read() }
            if (data == null) {
                paused = false
                if (manual || pageRequested) adopt(withContext(io) { api.accounts() })
                return@launch
            }
            val fresh = withContext(io) { api.accounts() }
            adopt(fresh)
            if (!data.route.current(fresh)) {
                // An account may still be restoring, or a different user may be signed in.
                // Never display the old user's titles or automatically change the route.
                reset()
                paused = true
                notice = R.string.migration16_account
                return@launch
            }
            saved = data
            source = data.route.from
            target = data.route.to
            val from = fresh.getValue(source)
            val to = fresh.getValue(target)
            val listId = data.route.listId
            playlist = null
            sourceCount = data.source?.size ?: -1
            targetCount = data.target?.size ?: -1
            unavailable = data.unavailable
            processed = data.rows.size
            total = data.source?.size ?: 0
            if (!manual && data.paused) {
                // A paused preview may already have finished matching, or be partway through
                // a write. Show its local rows, but don't open a session or arm a submit.
                if (data.prepared) {
                    showJournalRows(data)
                    reviewed = true
                    resumedWrite = data.writing
                    // Only originally writable rows have a write key. An UNKNOWN isn't a receipt.
                    total = if (data.writing) data.rows.count { it.writeKey != null } else 0
                    processed = if (data.writing) data.rows.count {
                        it.writeKey != null && it.status != MigrationStatus.READY && it.status != MigrationStatus.UNKNOWN
                    } else 0
                }
                paused = true
                notice = R.string.migration16_paused
                return@launch
            }
            paused = false
            withContext(io) { store.pause(data, false) }
            if (!data.prepared || data.uncertain >= 0 || listId != null) foreground()
            if (listId != null) {
                playlist = retryReads(R.string.migration_reading) {
                    withContext(io) { api.playlists(from) {} }.singleOrNull {
                        it.owner == from.owner && it.id == listId && it.created == data.route.created
                    } ?: throw IllegalStateException("Source playlist unavailable")
                }
            }
            if (!data.prepared) {
                scan(from, to, playlist, data)
            } else {
                val migration = api.session(from, playlist, to) {}
                migration.checkpoint(store, data)
                val plan = retryReads(R.string.migration_reading) { withContext(io) { migration.restorePlan() } }
                publish(migration, plan)
                resumedWrite = data.writing
                uncertain = data.uncertain >= 0
                notice = when {
                    uncertain -> R.string.migration16_uncertain
                    data.completed -> R.string.migration_finished
                    data.writing -> R.string.migration16_confirm
                    else -> R.string.migration16_restored
                }
            }
        }
    }

    private suspend fun <T> retryReads(label: Int, block: suspend () -> T): T {
        var failures = 0
        var last = -1
        while (true) {
            currentCoroutineContext().ensureActive()
            operation = label
            try { return block() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (journal == null || searchFailure(e) != UnifiedSearchFailure.NETWORK) throw e
                if (processed != last) { failures = 0; last = processed }
                if (failures >= 9) throw e
                operation = R.string.migration16_wait
                retryDelay(minOf(60_000L, 2_000L shl failures++))
            }
        }
    }

    // Reattachment must never replay a read or a write. Account lookups are local; don't
    // replace the selected playlist on a return from the player or an unrelated provider.
    fun attach() {
        pageRequested = true
        if (!checkedDisk && journal != null) { restoreOnce(); return }
        if (paused) return
        if (invalidated && busy) {
            val closing = job
            scope.launch { closing?.join(); attach() }
            return
        }
        if (busy) return
        if (accounts.isEmpty()) { refresh(); return }
        val stamp = ++generation
        scope.launch {
            val latest = try { withContext(io) { api.accounts() } }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { return@launch }
            if (generation != stamp || busy) return@launch
            if (listOf(source, target).any { accounts[it]?.owner != latest[it]?.owner }) {
                forgetAccounts(keep = saved != null)
            }
            adopt(latest)
        }
    }

    private fun adopt(fresh: Map<Platform, MigrationAccount>) {
        accounts = fresh
        if (source !in fresh) source = fresh.keys.firstOrNull() ?: Platform.QQ
        if (target !in fresh || target == source) target = fresh.keys.firstOrNull { it != source }
            ?: migrationPlatforms.first { it != source }
    }

    fun signedOut(platform: Platform, retainMigration: Boolean = false) {
        if (platform !in migrationPlatforms) return
        generation++
        accounts = accounts - platform
        if (platform != source && platform != target && accounts.isNotEmpty()) return
        invalidated = true
        job?.cancel()
        val old = saved
        if (old != null && !retainMigration) scope.launch(io) { runCatching { journal?.clearIf(old) } }
        val opening = journal != null && operation == R.string.migration_scanning
        forgetAccounts(keep = retainMigration && (old != null || paused || opening))
    }

    private fun forgetAccounts(keep: Boolean = false) {
        reset()
        accounts = emptyMap()
        playlist = null
        playlists = null
        incomplete = false
        paused = keep
        notice = if (keep) R.string.migration16_account else R.string.sync_changed
    }

    private fun launch(label: Int, block: suspend () -> Unit) {
        if (busy) return
        generation++
        invalidated = false
        userPaused = false
        notice = 0
        operation = label
        processed = 0
        total = 0
        job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                if (label == R.string.migration_scanning || label == R.string.migration_writing) foreground()
                block()
            } catch (e: CancellationException) {
                notice = if (label == R.string.migration_writing) R.string.migration_stopped else R.string.migration_cancelled
                throw e
            } catch (_: CheckpointFailure) {
                notice = R.string.migration16_disk
                paused = true
            } catch (_: NeedPermission) {
                notice = R.string.sync_permission
            } catch (_: MigrationChanged) {
                invalidated = true
            } catch (_: MigrationUnconfirmed) {
                notice = R.string.migration_unconfirmed
            } catch (e: Exception) {
                ensureActive()
                notice = when ((e as? SourceOperationException)?.code) {
                    Kg20Session.PENDING -> R.string.kg_library_session
                    Kg20Session.CHANGE -> R.string.kg20_change_unconfirmed
                    else -> when (searchFailure(e)) {
                    UnifiedSearchFailure.LOGIN -> R.string.unified13_login_again
                    UnifiedSearchFailure.CHANGED -> R.string.sync_changed
                    UnifiedSearchFailure.DENIED -> R.string.unified13_denied
                    UnifiedSearchFailure.VERIFY -> R.string.unified13_verify
                    UnifiedSearchFailure.BUSY -> R.string.unified13_busy
                    UnifiedSearchFailure.NETWORK -> if (saved != null) R.string.migration16_offline else R.string.unified13_offline
                    UnifiedSearchFailure.FAILED -> if (saved != null) R.string.migration16_failed else R.string.migration_error
                    }
                }
                if (notice == R.string.sync_changed) invalidated = true
            } finally {
                val data = saved
                if (invalidated) {
                    // A remote session expiry is not an explicit logout. Hide all private
                    // fields but retain the journal. Only the original account pair may reopen it.
                    forgetAccounts(keep = data != null || paused)
                } else if (journal != null && data != null &&
                    notice != 0 && notice !in listOf(R.string.migration_finished, R.string.migration16_confirm,
                        R.string.migration16_restored, R.string.migration16_uncertain)) {
                    paused = true
                    val providerPaused = notice == R.string.kg20_change_unconfirmed || notice == R.string.kg_library_session
                    if (userPaused || providerPaused) {
                        // Keep the return to Main non-cancellable too. Combining NonCancellable + io
                        // drops the result on the cancelled caller, leaving operation and the service busy.
                        withContext(NonCancellable) {
                            val ok = withContext(io) { runCatching { journal.pause(data, true) }.isSuccess }
                            if (!invalidated && !ok) notice = R.string.migration16_disk
                            else if (!invalidated && userPaused) notice = R.string.migration16_paused
                        }
                    }
                }
                operation = 0
            }
        }
    }

    fun cancel() { userPaused = true; job?.cancel() }

    fun refresh() {
        if (busy) return
        clearPreview()
        playlist = null
        playlists = null
        incomplete = false
        accounts = emptyMap()
        launch(R.string.migration_reading) {
            adopt(withContext(io) { api.accounts() })
        }
    }

    fun clearPreview() {
        if (busy) return
        val previous = saved
        if (journal != null && (previous != null || paused)) {
            val outstanding = paused
            reset()
            launch(R.string.migration_reading) {
                withContext(io) {
                    if (outstanding) journal.clear() else if (previous != null) journal.clearIf(previous)
                }
                adopt(withContext(io) { api.accounts() })
            }
            return
        }
        reset()
    }

    private fun reset() {
        saved = null
        paused = false
        resumedWrite = false
        uncertain = false
        session = null
        pending = null
        sourceCount = -1
        targetCount = -1
        processed = 0
        total = 0
        reviewed = false
        unavailable = 0
        notice = 0
        rows.clear()
    }

    fun select(platform: Platform, from: Boolean) {
        if (busy || platform !in accounts) return
        if (platform == if (from) source else target) return
        clearPreview()
        if (from) {
            if (platform == target) target = source
            if (platform != source) playlist = null
            source = platform
        } else if (platform != source) target = platform
    }

    fun choosePlaylist(list: QQPlaylist?) {
        if (busy || source != Platform.QQ) return
        clearPreview()
        playlist = list
        playlists = null
    }

    fun browse() {
        val account = accounts[source] ?: return
        if (busy || source != Platform.QQ) return
        launch(R.string.migration_reading) {
            var partial = false
            playlists = withContext(io) { api.playlists(account) { partial = true } }
            incomplete = partial
        }
    }

    fun preview() {
        if (!canRead) return
        reset()
        val from = accounts.getValue(source)
        val to = accounts.getValue(target)
        val selectedList = playlist
        launch(R.string.migration_scanning) {
            if (journal != null) {
                // Cancellation can land after fsync but before Main receives the checkpoint.
                // Hand this exact instance to finally, or discard it if logout won the race.
                withContext(NonCancellable) {
                    val data = withContext(io) {
                        journal.start(MigrationRouteKey(from.platform, from.owner, to.platform, to.owner,
                            selectedList?.id, selectedList?.created ?: false))
                    }
                    if (!invalidated) saved = data
                    else if (!paused) withContext(io) { journal.clearIf(data) }
                }
            }
            currentCoroutineContext().ensureActive()
            scan(from, to, selectedList, saved)
        }
    }

    private suspend fun scan(from: MigrationAccount, to: MigrationAccount,
                             selectedList: QQPlaylist?, data: MigrationCheckpoint?) {
        var skipped = data?.unavailable ?: 0
        val migration = api.session(from, selectedList, to) { skipped = it }
        if (data != null) migration.checkpoint(checkNotNull(journal), data) { skipped }
        retryReads(R.string.migration_scanning) {
            val snapshot = withContext(io) {
                migration.preview(scanned = { isSource, size ->
                    withContext(ui) {
                        if (isSource) sourceCount = size else targetCount = size
                    }
                }) { count, size ->
                    withContext(ui) {
                        operation = R.string.migration_matching
                        processed = count
                        total = size
                    }
                }
            }
            unavailable = skipped
            publish(migration, snapshot)
        }
    }

    private fun publish(migration: MigrationSession, snapshot: MigrationPlan) {
        rows.clear()
        rows.addAll(snapshot.rows)
        session = migration
        pending = snapshot
        reviewed = true
        paused = false
    }

    private fun showJournalRows(data: MigrationCheckpoint) {
        rows.clear()
        rows.addAll(data.rows)
        uncertain = data.uncertain >= 0
    }

    fun submit() {
        val plan = pending ?: return
        val migration = session ?: return
        if (!reviewed || busy || paused || plan.ready == 0) return
        // The labeled action in the reviewed summary is the only authorization point.
        // Consume it before launching, so even a rapid double tap cannot repeat the write.
        pending = null
        session = null
        launch(R.string.migration_writing) {
            total = plan.ready
            var next: MigrationPlan? = plan
            retryReads(R.string.migration_writing) {
                try {
                    withContext(io) {
                        // Retry only a read that failed before dispatch. The intent for a possible
                        // write must be reconciled separately and is never automatically retried.
                        if (next == null && (saved?.uncertain ?: -1) >= 0) throw MigrationUnconfirmed()
                        val attempt = next ?: migration.restorePlan()
                        next = null
                        if (attempt.ready == 0) return@withContext
                        migration.commitConfirmed(attempt, writing = { index ->
                            withContext(ui) {
                                rows[index] = rows[index].copy(status = MigrationStatus.UNKNOWN)
                            }
                        }, result = { index, row ->
                            withContext(ui) {
                                rows[index] = row
                                processed++
                            }
                        })
                    }
                } catch (e: Exception) {
                    // The in-progress label spans preflight too. Only the journal knows whether
                    // a request actually went out or a receipt arrived before cancellation.
                    if (!invalidated) saved?.let(::showJournalRows)
                    throw e
                }
            }
            notice = if (uncertain) R.string.migration16_uncertain else R.string.migration_finished
        }
    }
}
