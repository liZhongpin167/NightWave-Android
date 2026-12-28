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
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class QqStep { RESTORING, SIGNED_OUT, PHONE, REQUESTING, WAITING, SCANNED, EXPIRED, DECLINED, FAILED, LIBRARY }
internal data class QqScreen(
    val step: QqStep = QqStep.RESTORING, val weChat: Boolean = false, val code: Bitmap? = null,
    val shelf: QqShelf = QqShelf(), val syncing: Boolean = false, val syncError: Boolean = false,
    val opened: MusicPlaylistSummary? = null, val songs: List<Track> = emptyList(),
    val loading: Boolean = false, val trackError: Boolean = false,
    val justConnected: Boolean = false, val sms: SmsStatus = SmsStatus.EDIT,
    val issue: SmsIssue? = null,
    val gateway: QqGateway? = null, val writing: Boolean = false,
    val likes: Set<String>? = null
)

internal class QqLibrary(application: Application) : AndroidViewModel(application) {
    private val app = application as NightWaveApp
    private val account = app.qqMusic
    private val state = MutableStateFlow(QqScreen())
    val screen = state.asStateFlow()
    private val playlists = QqPlaylistCache(application.cacheDir.resolve("qq-shelves"))
    private var started = false
    private var owner: String? = null
    private var login: Job? = null
    private var sync: Job? = null
    private var edit: Job? = null
    private var detail: Job? = null

    fun enter() {
        if (started) return
        started = true
        viewModelScope.launch {
            owner = withContext(Dispatchers.IO) { runCatching { account.restore() }.getOrNull() }
            if (owner != null) syncLibrary() else state.value = QqScreen(QqStep.SIGNED_OUT)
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
        state.value = state.value.copy(likes = null)
        playlists.invalidate()
        syncLibrary()
    }

    private fun syncLibrary() {
        val id = owner ?: return
        sync?.cancel()
        sync = viewModelScope.launch {
            val service = state.value.gateway?.takeIf { it.owner == id } ?: account.gateway(id)
            state.value = state.value.copy(step = QqStep.LIBRARY, code = null, syncing = true,
                syncError = false, gateway = service)
            try {
                val complete = service.library(state.value.shelf) { shelf ->
                    if (owner == id) state.value = state.value.copy(shelf = shelf)
                }
                ensureActive()
                state.value = state.value.copy(syncing = false, syncError = !complete)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (isActive) state.value = state.value.copy(syncing = false, syncError = true) }
        }
    }

    // Explicitly invoked from a confirmation dialog. The user, not recomposition, starts the operation.
    fun change(gateway: QqGateway, affected: MusicPlaylistSummary?,
               action: suspend QqEdits.() -> Unit, done: (Boolean) -> Unit) {
        if (edit?.isActive == true || state.value.gateway !== gateway || owner != gateway.owner) return
        edit = viewModelScope.launch {
            state.value = state.value.copy(writing = true)
            try {
                QqEdits(gateway).action()
                ensureActive()
                if (owner != gateway.owner) return@launch
                if (affected != null) {
                    playlists.invalidate()
                    if (affected.dirId == 201) state.value = state.value.copy(likes = null)
                    if (state.value.opened?.id == affected.id) {
                        detail?.cancel()
                        detail = null
                        open(affected.copy(trackCount = null))
                    }
                }
                syncLibrary()
                done(true)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (isActive && owner == gateway.owner) done(false) }
            finally {
                if (state.value.gateway === gateway) state.value = state.value.copy(writing = false)
            }
        }
    }

    suspend fun likedSongs(gateway: QqGateway, list: MusicPlaylistSummary): Set<String> {
        check(list.dirId == 201 && gateway === state.value.gateway)
        state.value.likes?.let { return it }
        var ids = emptySet<String>()
        playlists.load(gateway.owner, list.id.value, list.trackCount, false, { rows ->
            ids = rows.mapTo(hashSetOf()) { it.remoteId }
        }) { publish -> account.songs(gateway.owner, list, publish) }
        check(state.value.gateway === gateway)
        state.value = state.value.copy(likes = ids)
        return ids
    }

    fun open(list: MusicPlaylistSummary) {
        val id = owner ?: return
        if (state.value.opened?.id == list.id && detail?.isActive == true) return
        detail?.cancel()
        detail = viewModelScope.launch {
            val retained = state.value.takeIf { it.trackError && it.opened?.id == list.id }?.songs.orEmpty()
            state.value = state.value.copy(opened = list, songs = retained, loading = true, trackError = false)
            try {
                var latest = retained
                playlists.load(id, list.id.value, list.trackCount, retained.isNotEmpty(), { rows ->
                    latest = rows
                    if (rows.size >= retained.size) state.value = state.value.copy(songs = rows)
                }) { publish -> account.songs(id, list, publish) }
                state.value = state.value.copy(loading = false, songs = latest,
                    likes = if (list.dirId == 201) latest.mapTo(hashSetOf()) { it.remoteId } else state.value.likes)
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
        edit?.cancel()
        sync?.cancel()
        detail?.cancel()
        cancelCode()
        stop()
        state.value = QqScreen()
        account.clear()
        viewModelScope.launch {
            try {
                playlists.forget(id)
                app.repository.dao.deleteTracks(id)
            }
            finally { state.value = QqScreen(QqStep.SIGNED_OUT) }
        }
    }
}
