package io.github.lizhongpin167.nightwave.provider.qq

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.network.MeloXHttpClient
import com.lladlam.melox.core.provider.qqmusic.QQMusicPhoneAuthClient
import com.lladlam.melox.core.provider.qqmusic.QQMusicSecurityChallengeException
import com.lladlam.melox.core.provider.qqmusic.QQMusicQrLoginClient
import com.lladlam.melox.core.provider.qqmusic.QQMusicQrLoginMethod
import com.lladlam.melox.core.provider.qqmusic.QQMusicQrLoginState
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.sync.Platform
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.withLock

internal enum class QqStep { RESTORING, SIGNED_OUT, PHONE, REQUESTING, WAITING, SCANNED, EXPIRED, DECLINED, FAILED, LIBRARY }
internal data class QqScreen(
    val step: QqStep = QqStep.RESTORING, val weChat: Boolean = false, val code: Bitmap? = null,
    val shelf: QqShelf = QqShelf(), val syncing: Boolean = false, val syncError: Boolean = false,
    val opened: MusicPlaylistSummary? = null, val songs: List<Track> = emptyList(),
    val loading: Boolean = false, val trackError: Boolean = false,
    val justConnected: Boolean = false, val sms: SmsStatus = SmsStatus.EDIT,
    val issue: SmsIssue? = null,
    val gateway: QqGateway? = null, val writing: Boolean = false,
    val likes: QqLikes? = null
) {
    fun likeStatus(track: Track): Boolean? =
        likes?.status(track, shelf.lists.firstOrNull { it.dirId == 201 }?.id?.value)
}

internal class QqLibrary(application: Application) : AndroidViewModel(application) {
    private val app = application as NightWaveApp
    private val account = app.qqMusic
    private val state = MutableStateFlow(QqScreen())
    val screen = state.asStateFlow()
    private val playlists = app.likeSync.api.qqCache
    private var started = false
    private var owner: String? = null
    private var login: Job? = null
    private var sync: Job? = null
    private var edit: Job? = null
    private var detail: Job? = null
    private class LikedQuery(val gateway: QqGateway, val listId: String) {
        val reader = QqLikedReader()
        var job: Job? = null
        var visible: List<Track> = emptyList()
        var failed = false
    }
    private var likedQuery: LikedQuery? = null

    private fun discardLikedQuery() {
        likedQuery?.job?.cancel()
        likedQuery = null
    }

    fun enter() {
        if (started) return
        started = true
        viewModelScope.launch {
            app.likeSync.api.qqChanged.collect { (id, key) ->
                if (owner == id) {
                    discardLikedQuery()
                    state.value = state.value.copy(likes = null)
                    state.value.opened?.takeIf { it.id.value == key }?.let {
                        detail?.cancel()
                        detail = null
                        open(it.copy(trackCount = null))
                    }
                    syncLibrary(QqReadPlan.single(null))
                }
            }
        }
        viewModelScope.launch {
            val restored = withContext(Dispatchers.IO) {
                runCatching { account.restore() }.getOrNull()?.let { it to account.cachedIdentity(it) }
            }
            if (restored != null && account.owns(restored.first)) {
                owner = restored.first
                state.value = QqScreen(shelf = restored.second)
                syncLibrary()
            } else state.value = QqScreen(QqStep.SIGNED_OUT)
        }
    }

    private val attempt = SmsAttempt { android.os.SystemClock.elapsedRealtime() }
    private val fields = SmsFields()
    val phoneNumber get() = fields.number
    val phoneCode get() = fields.code
    fun codeRequested() = attempt.sentTo(phoneNumber)
    fun editPhone(value: String) {
        if (!acceptsInput()) return
        val previous = phoneNumber
        fields.editNumber(value)
        if (previous != phoneNumber)
            state.value = state.value.copy(sms = if (codeRequested()) SmsStatus.SENT else SmsStatus.EDIT, issue = null)
    }

    fun editSms(value: String) {
        if (acceptsInput() && codeRequested()) fields.editCode(value)
    }

    private var phoneClient: QQMusicPhoneAuthClient? = null
    private var verification: QqVerification? = null
    private var requestedFor: String? = null
    fun secondsLeft() = attempt.secondsLeft()

    fun verificationPage() = verification

    fun reopenVerification() {
        if (verification != null && state.value.sms in setOf(SmsStatus.RETRY_SEND, SmsStatus.RETRY_SIGN_IN))
            state.value = state.value.copy(sms = SmsStatus.CHALLENGE)
    }

    fun hideVerification(page: QqVerification) {
        if (verification === page && state.value.sms == SmsStatus.CHALLENGE)
            state.value = state.value.copy(sms = page.afterOpen)
    }

    // The user completes the provider's check. Navigation, load, timer and download events
    // must never initiate an SMS or count as successful authorization.
    fun continueVerification(page: QqVerification) {
        if (page !== verification || state.value.sms != SmsStatus.CHALLENGE) return
        // Do not depend on a field captured by the old portrait/landscape composition.
        if (requestedFor != phoneNumber) { phonePage(); return }
        if (page.afterOpen == SmsStatus.RETRY_SEND) sendSms(page) else signIn(page)
    }

    fun phonePage() {
        if (owner != null || state.value.step == QqStep.RESTORING) return
        cancelCode()
        state.value = QqScreen(QqStep.PHONE)
    }

    fun sendSms() = sendSms(null)

    private fun sendSms(page: QqVerification?) {
        val number = phoneNumber
        if (!acceptsInput(page) || !attempt.start(number)) return
        fields.editCode("")
        val client = phoneClient?.takeIf { requestedFor == number && verification != null }
            ?: QQMusicPhoneAuthClient(MeloXHttpClient.shared) { qqPhoneProfile(app) }
        requestedFor = number
        phoneClient = client
        smsRequest(SmsStatus.SENDING, SmsStatus.SEND_ERROR) {
            client.sendCode("86", number)
            currentCoroutineContext().ensureActive()
            attempt.sent(number)
            state.value = state.value.copy(sms = SmsStatus.SENT)
        }
    }

    fun canVerify() = canVerify(null)

    private fun canVerify(page: QqVerification?) = acceptsInput(page) && attempt.canVerify(phoneNumber, phoneCode)

    fun signIn() = signIn(null)

    private fun signIn(page: QqVerification?) {
        val client = phoneClient ?: return
        if (!canVerify(page)) return
        val number = phoneNumber
        val code = phoneCode
        smsRequest(SmsStatus.VERIFYING, SmsStatus.VERIFY_ERROR, submittedCode = code) {
            val approved = client.login("86", number, code)
            currentCoroutineContext().ensureActive()
            connected(approved)
        }
    }

    private fun acceptsInput(page: QqVerification? = null) =
        state.value.step == QqStep.PHONE && owner == null && state.value.sms.accepts(verification, page)

    private fun smsRequest(
        busy: SmsStatus, failure: SmsStatus, submittedCode: String? = null, action: suspend () -> Unit
    ) {
        val afterCheck = verification != null
        verification = null
        state.value = state.value.copy(sms = busy, issue = null)
        login = viewModelScope.launch {
            try { action() }
            catch (cancel: CancellationException) { throw cancel }
            catch (challenge: QQMusicSecurityChallengeException) {
                if (isActive && owner == null) {
                    if (busy == SmsStatus.SENDING) attempt.challenged()
                    verification = QqVerification.from(challenge.securityUrl, busy == SmsStatus.SENDING)
                    if (verification == null) clearPhone()
                    state.value = QqScreen(QqStep.PHONE,
                        sms = if (verification == null) SmsStatus.NO_LINK else SmsStatus.CHALLENGE)
                }
            }
            catch (error: Exception) {
                if (isActive && owner == null) {
                    if (busy == SmsStatus.SENDING) attempt.unresolved()
                    val issue = smsIssue(error, submittedCode).copy(afterCheck = afterCheck)
                    if (issue.problem == SmsProblem.RECHECK) clearPhone()
                    if (state.value.step == QqStep.RESTORING) {
                        state.value = QqScreen(QqStep.PHONE, sms = failure, issue = SmsIssue(SmsProblem.LOCAL))
                    } else state.value = state.value.copy(sms = failure, issue = issue)
                }
            }
        }
    }

    private fun clearPhone() {
        verification = null
        requestedFor = null
        phoneClient = null
        attempt.clear()
        fields.clear()
    }

    private suspend fun connected(approved: String) {
        clearPhone()
        state.value = QqScreen(QqStep.RESTORING)
        withContext(NonCancellable) {
            owner = withContext(Dispatchers.IO) { account.accept(approved) }
            syncLibrary()
            state.value = state.value.copy(justConnected = true)
            viewModelScope.launch {
                delay(560)
                state.value = state.value.copy(justConnected = false)
            }
        }
    }

    fun cancelCode() {
        clearPhone()
        login?.cancel()
        login = null
        if (state.value.step in setOf(QqStep.PHONE, QqStep.REQUESTING, QqStep.WAITING, QqStep.SCANNED))
            state.value = QqScreen(QqStep.SIGNED_OUT)
    }

    // Only an explicit user action begins a fresh MiMo QR authorization.
    fun begin(weChat: Boolean) {
        if (owner != null || state.value.step == QqStep.RESTORING) return
        cancelCode()
        login = viewModelScope.launch {
            fun phase(step: QqStep, image: Bitmap? = null) { state.value = QqScreen(step, weChat, image) }
            phase(QqStep.REQUESTING)
            try {
                val client = QQMusicQrLoginClient()
                val method = if (weChat) QQMusicQrLoginMethod.WeChat else QQMusicQrLoginMethod.QQ
                val request = client.createSession(method)
                val image = withContext(Dispatchers.Default) {
                    val bytes = request.imageBytes
                    require(bytes.size in 1..1_048_576)
                    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                    require(options.outWidth in 1..2048 && options.outHeight in 1..2048)
                    requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                }
                phase(QqStep.WAITING, image)
                withTimeout(180_000) {
                    while (isActive) {
                        delay(1800)
                        val next = client.checkSession(request)
                        ensureActive()
                        when (next) {
                            QQMusicQrLoginState.Waiting -> Unit
                            QQMusicQrLoginState.Scanned -> phase(QqStep.SCANNED, image)
                            QQMusicQrLoginState.Expired -> { phase(QqStep.EXPIRED); break }
                            QQMusicQrLoginState.Rejected -> { phase(QqStep.DECLINED); break }
                            is QQMusicQrLoginState.Authorized -> {
                                connected(next.cookie)
                                break
                            }
                        }
                    }
                }
            } catch (_: TimeoutCancellationException) { if (isActive && owner == null) phase(QqStep.EXPIRED) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (isActive && owner == null) phase(QqStep.FAILED) }
        }
    }

    fun refresh() {
        val active = state.value.opened?.takeIf { it.dirId == 201 && state.value.loading }
        discardLikedQuery()
        state.value = state.value.copy(likes = null)
        playlists.invalidate()
        syncLibrary()
        if (active != null) open(active)
    }

    fun retry(group: QqGroup?) {
        if (state.value.syncing || state.value.writing) return
        syncLibrary(QqReadPlan.single(group))
    }

    private fun syncLibrary(plan: QqReadPlan = QqReadPlan.all) {
        val id = owner ?: return
        sync?.cancel()
        sync = viewModelScope.launch {
            val service = state.value.gateway?.takeIf { it.owner == id } ?: account.gateway(id)
            state.value = state.value.copy(step = QqStep.LIBRARY, code = null, syncing = true,
                gateway = service)
            try {
                service.library(state.value.shelf, plan) { shelf ->
                    if (state.value.gateway === service) {
                        val previous = state.value.shelf
                        state.value = state.value.copy(shelf = shelf, syncError = shelf.directoryIssue != null)
                        if (shelf.name != previous.name || shelf.avatar != previous.avatar) {
                            val name = shelf.name
                            val avatar = shelf.avatar
                            launch(Dispatchers.IO) { account.cacheIdentity(id, name, avatar) }
                            io.github.lizhongpin167.nightwave.data.AccountPhotos.warm(app, id, avatar)
                        }
                    }
                }
                ensureActive()
                if (state.value.gateway !== service) return@launch
                state.value = state.value.copy(syncing = false)
                // Only enums, counts and numeric codes. Never include requests, identifiers or exception text.
                val shelf = state.value.shelf
                for (group in plan.groups) shelf.issues[group]?.let {
                    android.util.Log.w("NightWaveQQ", "Library ${group.name}: $it")
                }
                if (plan.directory) shelf.directoryIssue?.let {
                    android.util.Log.w("NightWaveQQ", "Library directory: $it")
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                if (!isActive || state.value.gateway !== service) return@launch
                val issue = e.qqIssue()
                var shelf = state.value.shelf
                for (group in plan.groups) shelf = shelf.withPanel(group, QqResult(), issue)
                if (plan.directory) shelf = shelf.copy(directoryIssue = issue)
                state.value = state.value.copy(syncing = false, syncError = shelf.directoryIssue != null, shelf = shelf)
            }
        }
    }

    // Explicitly invoked from a confirmation dialog. The user, not recomposition, starts the operation.
    fun change(gateway: QqGateway, affected: MusicPlaylistSummary?, like: QqLikeChange?,
               action: suspend QqEdits.() -> Unit, done: (QqWriteResult) -> Unit) {
        if (edit?.isActive == true || state.value.gateway !== gateway || owner != gateway.owner) return
        edit = viewModelScope.launch {
            state.value = state.value.copy(writing = true)
            try {
                if (like != null && (affected == null || affected.dirId != 201 ||
                    state.value.shelf.lists.none { it.dirId == 201 && it.id == affected.id } ||
                    !like.allowed(state.value.likes, gateway.owner, affected.id.value))) {
                    done(QqWriteResult.INVALID)
                    return@launch
                }
                val verify: (suspend () -> Boolean)? = if (like != null && affected != null) ({
                    // Bypass both memory and disk. A timed-out write must never be checked against pre-write rows.
                    val reader = QqLikedReader()
                    val matched = like.verifyFresh(reader) { publish ->
                        account.likedRows(gateway.owner, affected, reader) { publish(it) }
                    }
                    state.value.gateway === gateway && matched
                }) else null
                val result = if (like == null) submitQqChange({ QqEdits(gateway).action() }) else {
                    val snapshot = state.value.likes
                    // Synchronization and migration write the same remote directory. A stale
                    // confirmation must not apply to a new snapshot after waiting for them.
                    app.likeSync.lanes.getValue(Platform.QQ).withLock {
                        if (state.value.gateway !== gateway || owner != gateway.owner ||
                            state.value.likes !== snapshot || state.value.shelf.lists.none {
                                it.dirId == 201 && it.id == affected?.id
                            }) QqWriteResult.INVALID
                        else submitQqChange({ QqEdits(gateway).action() }, verify)
                    }
                }
                ensureActive()
                if (owner != gateway.owner || state.value.gateway !== gateway) return@launch
                if (affected != null &&
                    (result == QqWriteResult.UNKNOWN || result == QqWriteResult.CONFIRMED)) {
                    if (affected.dirId == 201) discardLikedQuery()
                    playlists.evict(gateway.owner, affected.id.value)
                    ensureActive()
                    if (owner != gateway.owner || state.value.gateway !== gateway) return@launch
                }
                if (result != QqWriteResult.CONFIRMED) {
                    if (like != null && result == QqWriteResult.UNKNOWN) {
                        val current = state.value
                        state.value = if (current.opened?.dirId == 201)
                            current.copy(likes = null, loading = false, trackError = true)
                        else current.copy(likes = null)
                    }
                    done(result)
                    return@launch
                }
                if (affected != null) {
                    if (affected.dirId == 201) {
                        discardLikedQuery()
                        val known = state.value.likes?.takeIf { it.owner == gateway.owner && it.listId == affected.id.value }
                            ?: QqLikes(gateway.owner, affected.id.value, emptySet(), false)
                        state.value = state.value.copy(likes = if (like == null) null else known.confirmed(like))
                    }
                    if (state.value.opened?.id == affected.id) {
                        detail?.cancel()
                        detail = null
                        open(affected.copy(trackCount = null))
                    }
                }
                syncLibrary(if (like != null) QqReadPlan.single(null) else QqReadPlan.all)
                done(QqWriteResult.CONFIRMED)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (isActive && state.value.gateway === gateway) done(QqWriteResult.UNKNOWN) }
            finally {
                if (state.value.gateway === gateway) state.value = state.value.copy(writing = false)
            }
        }
    }

    suspend fun checkLike(gateway: QqGateway, list: MusicPlaylistSummary, track: Track, retry: Boolean) {
        check(gateway === state.value.gateway && track.sourceId == gateway.owner && !state.value.writing)
        val prior = likedQuery
        // A failed 19-page scan should not restart for every unknown song.
        if (!retry && prior?.gateway === gateway && prior.listId == list.id.value && prior.failed) return
        if (state.value.likeStatus(track) == null) readLikes(gateway, list).join()
    }

    // The playlist and the player's heart observe the same request. Navigating to an
    // ordinary list must not let a late page replace that list or cancel a heart check.
    private fun readLikes(gateway: QqGateway, list: MusicPlaylistSummary): Job {
        check(list.dirId == 201 && gateway === state.value.gateway && owner == gateway.owner)
        val key = list.id.value
        val query = likedQuery?.takeIf { it.gateway === gateway && it.listId == key } ?: run {
            discardLikedQuery()
            LikedQuery(gateway, key).also { likedQuery = it }
        }
        fun showing() = state.value.opened?.let { it.dirId == 201 && it.id == list.id } == true
        if (showing()) state.value = state.value.copy(songs = query.visible, loading = true, trackError = false)
        query.job?.takeIf { it.isActive }?.let { return it }
        return viewModelScope.launch {
            var latest: List<Track> = emptyList()
            try {
                val verifiedIds = playlists.loadLikes(gateway.owner, list, query.failed, query.reader, { rows ->
                    latest = rows
                    if (rows.size >= query.visible.size) {
                        query.visible = rows
                        if (showing()) state.value = state.value.copy(songs = rows)
                    }
                }) { publish ->
                    account.likedRows(gateway.owner, list, query.reader) { rows ->
                        ensureActive()
                        publish(rows)
                        // Only fresh server rows (not stale disk previews) prove presence.
                        val partial = withContext(Dispatchers.Default) { QqLikes.index(gateway.owner, key, rows, false) }
                        ensureActive()
                        if (likedQuery === query) state.value = state.value.copy(likes = partial)
                    }
                }
                ensureActive()
                if (likedQuery !== query) return@launch
                query.visible = latest
                query.failed = false
                val result = withContext(Dispatchers.Default) {
                    QqLikes.index(gateway.owner, key, latest, verifiedIds == null, verifiedIds)
                }
                if (likedQuery !== query) return@launch
                val current = state.value.copy(likes = result)
                state.value = if (showing()) current.copy(loading = false, songs = latest, trackError = false) else current
            } catch (e: CancellationException) { throw e }
            catch (failure: Exception) {
                if (!isActive || likedQuery !== query) return@launch
                query.failed = true
                android.util.Log.w("NightWaveQQ", "Liked read stopped: rows=" + query.visible.size +
                    " issue=" + (failure as? QqLikedReadFailure)?.reason + " " + failure.qqIssue())
                if (showing()) state.value = state.value.copy(loading = false, trackError = true)
            }
        }.also { query.job = it }
    }

    fun open(list: MusicPlaylistSummary) {
        val id = owner ?: return
        if (list.dirId == 201) {
            val gateway = state.value.gateway ?: return
            detail?.cancel()
            detail = null
            state.value = state.value.copy(opened = list, songs = emptyList(), loading = true, trackError = false)
            readLikes(gateway, list)
            return
        }
        if (state.value.opened?.id == list.id && detail?.isActive == true) return
        detail?.cancel()
        detail = viewModelScope.launch {
            val retained = state.value.takeIf { it.trackError && it.opened?.id == list.id }?.songs.orEmpty()
            state.value = state.value.copy(opened = list, songs = retained, loading = true, trackError = false)
            try {
                var latest = retained
                playlists.load(id, list, retained.isNotEmpty(), { rows ->
                    latest = rows
                    if (rows.size >= retained.size) state.value = state.value.copy(songs = rows)
                }) { publish -> account.songs(id, list, publish) }
                state.value = state.value.copy(loading = false, songs = latest)
            } catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) {
                if (isActive) {
                    // Never log request bodies, addresses, identifiers or account information.
                    android.util.Log.w("NightWaveQQ", "Playlist read failed: " + failure.javaClass.simpleName)
                    state.value = state.value.copy(loading = false, trackError = true)
                }
            }
        }
    }

    fun signOut(stop: () -> Unit) {
        val id = owner ?: return
        owner = null
        discardLikedQuery()
        edit?.cancel()
        sync?.cancel()
        detail?.cancel()
        cancelCode()
        stop()
        state.value = QqScreen()
        account.clear()
        app.likeSync.clear(io.github.lizhongpin167.nightwave.sync.Platform.QQ)
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    try {
                        io.github.lizhongpin167.nightwave.data.AccountPhotos.clear(app, id)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        // An unavailable avatar file must not block removal of the account's tracks.
                    }
                }
                playlists.forget(id)
                app.repository.dao.deleteTracks(id)
            }
            finally { state.value = QqScreen(QqStep.SIGNED_OUT) }
        }
    }
}
