package io.github.lizhongpin167.nightwave.provider.kugou

import android.app.Application
import android.graphics.Bitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.scale
import io.github.lizhongpin167.nightwave.ui.artworkSize
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import io.github.lizhongpin167.nightwave.NightWaveApp
import com.musicone.source.sdk.*
import com.musicone.source.kugou.Kg19Directory
import io.github.lizhongpin167.nightwave.R
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import android.os.SystemClock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun kgScanTarget(value: String): Boolean {
    val url = value.toHttpUrlOrNull() ?: return false
    return url.isHttps && url.host == "h5.kugou.com" && url.port == 443 &&
        url.username.isEmpty() && url.password.isEmpty() &&
        url.encodedPath == "/apps/loginQRCode/html/index.html" && !url.queryParameter("qrcode").isNullOrBlank()
}

internal fun kgPart(part: SourceLibrarySection) = when (part) {
    SourceLibrarySection.FAVORITE_TRACKS -> R.string.kg_likes
    SourceLibrarySection.CREATED_COLLECTIONS -> R.string.kg_created
    SourceLibrarySection.SAVED_COLLECTIONS -> R.string.kg_saved
    SourceLibrarySection.SAVED_ALBUMS -> R.string.kg_albums
}

private fun scanImage(url: String): Bitmap {
    require(kgScanTarget(url))
    val matrix = QRCodeWriter().encode(url, BarcodeFormat.QR_CODE, 540, 540, mapOf(EncodeHintType.MARGIN to 4))
    val pixels = IntArray(540*540) { if (matrix[it % 540, it / 540]) 0xff000000.toInt() else -1 }
    return Bitmap.createBitmap(pixels, 540, 540, Bitmap.Config.ARGB_8888)
}

internal enum class KgStep { START, QR, SMS }

internal class KgAccount(app: Application) : AndroidViewModel(app) {
    private val playback = (app as NightWaveApp).kugou
    private val client = playback.account
    private val schedule = KgRefreshSchedule(app.getSharedPreferences("kg_profile_refresh_v1", 0))
    private var pending: SourceAuthChallenge? = null
    private var work: Job? = null
    private var load: Job? = null
    private val page = KgPageRequest()
    private val changes = KgShelfChanges()
    private var changeJob: Job? = null
    @Volatile private var epoch = 0L
    private var cursor: String? = null
    private val seen = mutableSetOf<String>()
    var profile by mutableStateOf<SourceAccount?>(null); private set
    var member by mutableStateOf<Boolean?>(null); private set
    var sections by mutableStateOf<Map<SourceLibrarySection,List<SourceCollection>>>(emptyMap()); private set
    var failures by mutableStateOf<Map<SourceLibrarySection, KgLibraryIssue>>(emptyMap()); private set
    var accountIssue by mutableStateOf<KgLibraryIssue?>(null); private set
    private val display = playback.displayLikes
    var writing by mutableStateOf<String?>(null); private set
    private var gate by mutableStateOf(client.checkRequired.value)
    val checkRequired get() = gate || client.checkRequired.value
    val migrating get() = profile?.id?.let { it == writing || display.busy(it) } == true
    val issue get() = if (checkRequired) KgLibraryIssue.SESSION else failures.values.firstOrNull { it.pause } ?: accountIssue?.takeIf { it.pause }
        ?: failures.values.firstOrNull() ?: accountIssue
    val paused get() = issue?.pause == true
    val cached get() = failures.keys.any { !sections[it].isNullOrEmpty() }
    val staleShelves by derivedStateOf {
        failures.keys.flatMap { sections[it].orEmpty() }.mapTo(mutableSetOf()) { it.stableId }
    }
    var loading by mutableStateOf(false); private set
    var step by mutableStateOf(KgStep.START); private set
    var qr by mutableStateOf<Bitmap?>(null); private set
    var notice by mutableIntStateOf(0); private set
    var busy by mutableStateOf(false); private set
    var canVerify by mutableStateOf(false); private set
    var countdown by mutableIntStateOf(0); private set
    var selected by mutableStateOf<SourceCollection?>(null); private set
    // Cold restore calls closeTracks synchronously. Initialize all page state before init.
    var displayOnly by mutableStateOf(false); private set
    var tracks by mutableStateOf<List<SourceTrackDetails>>(emptyList()); private set
    val loadingTracks get() = page.loading
    var trackFailure by mutableStateOf(false); private set
    var trackIssue by mutableStateOf<KgLibraryIssue?>(null); private set
    private val pageErrors = android.util.LruCache<String, KgLibraryIssue>(12)
    var more by mutableStateOf(false); private set

    // A restored session calls reload() synchronously in init. All state touched
    // by closeTracks() and resetHome() must already have its delegate.
    var visit by mutableStateOf<KgVisit?>(null); private set
    var daily by mutableStateOf<List<SourceTrackDetails>>(emptyList()); private set
    var picks by mutableStateOf<List<SourceCollection>>(emptyList()); private set
    var top by mutableStateOf<List<SourceTrackDetails>>(emptyList()); private set
    var dailyFailed by mutableStateOf(false); private set
    var homeBusy by mutableStateOf(false); private set
    private var homeJob: Job? = null
    private var serial = 0L
    var recent by mutableStateOf<List<SourceTrackDetails>>(emptyList()); private set
    private var cloudRecent: List<SourceTrackDetails> = emptyList()
    var radio by mutableStateOf<List<SourceTrackDetails>>(emptyList()); private set
    var latest by mutableStateOf<List<SourceTrackDetails>>(emptyList()); private set
    private var radioToken: SourcePayload? = null
    private var radioJob: Job? = null
    private var latestJob: Job? = null
    private var recentJob: Job? = null
    private val firstPages = android.util.LruCache<String, Pair<Long, SourcePage<SourceTrackDetails>>>(10)
    private val warming = mutableMapOf<String, Deferred<SourcePage<SourceTrackDetails>?>>()
    private val slots = Semaphore(2)
    val artwork = mutableStateMapOf<String, String>()

    init {
        viewModelScope.launch {
            client.checkRequired.collect { blocked ->
                gate = blocked
                if (blocked && profile != null) {
                    accountIssue = KgLibraryIssue.SESSION
                    if (selected != null) {
                        trackFailure = true
                        trackIssue = KgLibraryIssue.SESSION
                    }
                }
            }
        }
        viewModelScope.launch {
            display.writing.collect { active ->
                val old = writing
                writing = active
                if (old != null && old == profile?.id && active == null) {
                    changes.offer(setOf(SourceLibrarySection.FAVORITE_TRACKS))
                    drainChanges()
                }
            }
        }
        viewModelScope.launch {
            display.rows.collect {
                val owner = profile?.id ?: return@collect
                val rows = display.forOwner(owner)
                if (rows.isEmpty()) return@collect
                if (migrating || paused) {
                    latest = rows.take(12)
                    val open = selected
                    if (open?.accountFavorites == true && (displayOnly || tracks.isEmpty()))
                        showSaved(owner, open)
                }
            }
        }
        viewModelScope.launch {
            playback.played.collect { local ->
                val owner = profile?.id ?: return@collect
                recent = kgRecent(owner, local, cloudRecent)
            }
        }
        viewModelScope.launch {
            client.libraryChanges.collect { change ->
                if (profile?.id != change.accountId) return@collect
                if (SourceLibrarySection.FAVORITE_TRACKS in change.sections) client.invalidateDisplayLikes()
                changes.offer(change.sections)
                drainChanges()
            }
        }
        val previous = localSession()
        if (previous?.status == SourceSessionStatus.AUTHENTICATED && previous.account != null) {
            profile = previous.account
            refreshShelves(force = false)
        } else if (previous?.status == SourceSessionStatus.EXPIRED) notice = R.string.kg_expired
        else if (previous == null) notice = R.string.kg_library_session
    }

    private fun drainChanges() {
        if (changeJob?.isActive == true) return
        val owner = profile?.id ?: return
        val token = epoch
        val first = changes.take(loading || paused || migrating) ?: return
        val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var parts = first
            while (stillCurrent(token, owner)) {
                try {
                    fetchShelves(token, owner, force = false, changed = parts)
                } catch (cancel: CancellationException) {
                    ensureActive()
                    // The SDK can invalidate its directory during a write. Keep
                    // the collector alive; the next notification can now drain.
                    if (!stillCurrent(token, owner)) break
                    failures = failures + parts.associateWith { KgLibraryIssue.RESPONSE }
                }
                ensureActive()
                if (token != epoch || profile?.id != owner) break
                parts = changes.take(loading || paused || migrating) ?: break
            }
        }
        changeJob = job
        job.start()
    }

    private fun reset() {
        epoch++
        work?.cancel()
        client.cancel()
        pending = null
        canVerify = false
        qr = null
        busy = false
        notice = 0
        step = KgStep.START
    }
    fun dismiss() { if (profile == null) reset() }
    fun sms() { reset(); step = KgStep.SMS }

    private fun attempt(action: suspend () -> Unit) {
        if (busy) return
        val token = ++epoch
        busy = true
        notice = 0
        work = viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (token == epoch) {
                    qr = null
                    notice = if (e is java.io.IOException) R.string.kg_network else R.string.kg_auth_failed
                }
            } finally { if (token == epoch) busy = false }
        }
    }

    fun scan() {
        reset()
        step = KgStep.QR
        attempt {
            val ticket = client.begin("qr", emptyMap())
            val url = requireNotNull(ticket.displayUrl)
            qr = withContext(Dispatchers.Default) { scanImage(url) }
            notice = R.string.kg_scan_help
            val start = android.os.SystemClock.elapsedRealtime()
            while (android.os.SystemClock.elapsedRealtime() - start < 150000) {
                delay(if (android.os.SystemClock.elapsedRealtime() - start < 60000) 1600L else 3500L)
                when (client.advance(ticket, emptyMap()).progress) {
                    SourceAuthProgress.SUCCEEDED -> { signedIn(); return@attempt }
                    SourceAuthProgress.WAITING -> Unit
                    SourceAuthProgress.CONFIRMATION_REQUIRED -> notice = R.string.kg_confirm
                    SourceAuthProgress.EXPIRED -> break
                    SourceAuthProgress.VERIFICATION_REQUIRED -> {
                        qr = null; notice = R.string.kg_security; return@attempt
                    }
                }
            }
            qr = null
            notice = R.string.kg_qr_expired
        }
    }

    fun send(phone: String, country: String) {
        if (step != KgStep.SMS || countdown > 0 || !phone.matches(Regex("[0-9]{6,15}")) ||
            !country.matches(Regex("[0-9]{1,4}"))) return
        attempt {
            canVerify = false
            pending = null
            val ticket = client.begin("sms", mapOf("phone" to phone, "countryCode" to country))
            if (ticket.kind != "sms") { notice = R.string.kg_security; return@attempt }
            pending = ticket
            canVerify = true
            notice = R.string.kg_sent
            countdown = 60
            viewModelScope.launch { while (countdown > 0) { delay(1000); countdown-- } }
        }
    }

    fun verify(code: String) {
        val ticket = pending ?: return
        if (step != KgStep.SMS || !code.matches(Regex("[0-9]{4,8}"))) return
        attempt {
            when (client.advance(ticket, mapOf("code" to code)).progress) {
                SourceAuthProgress.SUCCEEDED -> signedIn()
                SourceAuthProgress.VERIFICATION_REQUIRED -> { canVerify = false; pending = null; notice = R.string.kg_security }
                else -> notice = R.string.kg_auth_failed
            }
        }
    }

    private fun signedIn() {
        val result = client.current()
        check(result.status == SourceSessionStatus.AUTHENTICATED)
        profile = requireNotNull(result.account)
        step = KgStep.START
        pending = null
        canVerify = false
        qr = null
        notice = 0
        busy = false
        // Login just verified the account. Don't run the profile request a second time.
        schedule.record(requireNotNull(result.account).id, success = true)
        refreshShelves(force = false)
    }

    private fun stillCurrent(token: Long, owner: String): Boolean {
        if (epoch != token || profile?.id != owner) return false
        when (checkKgSession(owner, localSession())) {
            KgSessionCheck.CURRENT -> return true
            KgSessionCheck.UNKNOWN -> {
                accountIssue = KgLibraryIssue.SESSION
            }
            KgSessionCheck.EXPIRED -> {
                clearView(expired = true)
                notice = R.string.kg_expired
            }
            KgSessionCheck.DETACHED -> clearView()
        }
        return false
    }

    private fun localSession() = try { client.current() } catch (_: Exception) { null }

    private fun valid(token: Long, owner: String) =
        epoch == token && checkKgSession(owner, localSession()) == KgSessionCheck.CURRENT

    private suspend fun persist(token: Long, owner: String) {
        val snapshot = sections
        withContext(Dispatchers.IO) {
            playback.shelves.save(owner, snapshot) { valid(token, owner) }
        }
    }

    suspend fun savedPhoto(owner: String, id: String) = withContext(Dispatchers.IO) {
        playback.shelves.cover(owner, id)
    }

    fun keepPhoto(owner: String, id: String, url: String, drawable: android.graphics.drawable.Drawable) {
        if (profile?.id != owner || !id.startsWith("kugou-")) return
        val token = epoch
        viewModelScope.launch(Dispatchers.IO) {
            playback.shelves.keepCover(owner, id, url, { valid(token, owner) }) { out ->
                val bitmap = drawable.toBitmap()
                val (w, h) = artworkSize(bitmap.width, bitmap.height, 480)
                val thumbnail = if (bitmap.width == w && bitmap.height == h) bitmap else bitmap.scale(w, h)
                check(thumbnail.compress(Bitmap.CompressFormat.JPEG, 88, out))
            }
        }
    }

    private fun cancelWarmup() {
        warming.values.toList().forEach { it.cancel() }
        warming.clear()
    }

    // Only metadata for visible playlists. Tap reuses the in-flight job or the last
    // successful first page. No stream URL, audio, or cross-account cache here.
    private fun first(item: SourceCollection): Deferred<SourcePage<SourceTrackDetails>?> {
        val key = item.stableId
        val owner = profile?.id
        val token = epoch
        val saved = firstPages.get(key)
        if (saved != null && SystemClock.elapsedRealtime() - saved.first < 120_000L)
            return CompletableDeferred(saved.second)
        warming[key]?.let { return it }
        val job = viewModelScope.async(start = CoroutineStart.LAZY) {
            slots.withPermit {
                if (owner == null || token != epoch || (item.identity.accountId ?: owner) != owner) return@withPermit null
                if (paused && selected?.stableId != key) return@withPermit null
                val result = readKg { client.tracks(item, null) }
                ensureActive()
                if (!stillCurrent(token, owner)) return@withPermit null
                val rows = result.getOrElse {
                    val error = libraryIssue(it)
                    pageErrors.put(key, error)
                    return@withPermit null
                }
                pageErrors.remove(key)
                if (epoch != token || profile?.id != owner ||
                    rows.items.any { (it.track.identity.accountId ?: owner) != owner }) return@withPermit null
                firstPages.put(key, SystemClock.elapsedRealtime() to rows)
                rows
            }
        }
        warming[key] = job
        job.invokeOnCompletion { if (warming[key] === job) warming.remove(key) }
        job.start()
        return job
    }

    suspend fun warm(item: SourceCollection, needArt: Boolean) {
        if (Kg19Directory.diagnostics || paused || loading || migrating || item.stableId in staleShelves) return
        val owner = profile?.id ?: return
        if (item.identity.accountId != null && item.identity.accountId != owner) return
        // The SDK's first cloud "page" downloads a full track snapshot.
        // Open a personal playlist explicitly before doing that work.
        if (item.stableId.startsWith("kugou-cloudlist:")) return
        val token = epoch
        val rows = first(item).await() ?: return
        if (!needArt || token != epoch) return
        val cover = rows.items.firstNotNullOfOrNull { kgCover(it.coverUrl).takeIf(String::isNotBlank) }
            ?: rows.items.firstOrNull { it.albumId.isNotBlank() }?.let { playback.cover(it.albumId) }.orEmpty()
        if (cover.isNotBlank() && epoch == token && firstPages.get(item.stableId)?.second === rows) {
            artwork[item.stableId] = cover
            visit?.takeIf { it.item.stableId == item.stableId }?.cover = cover
        }
    }

    fun loadLatest() {
        if (Kg19Directory.diagnostics || migrating) return
        val item = sections[SourceLibrarySection.FAVORITE_TRACKS]?.firstOrNull() ?: return
        if (latestJob != null || loading || paused || SourceLibrarySection.FAVORITE_TRACKS in failures) return
        val token = epoch
        latestJob = viewModelScope.launch {
            val result = readKg { client.cachedLikes(item, member == true) }.getOrNull()
            if (token == epoch && result != null && item.identity.accountId == profile?.id) {
                latest = result
                result.firstNotNullOfOrNull { kgCover(it.coverUrl).takeIf(String::isNotBlank) }
                    ?.let { artwork[item.stableId] = it }
            }
        }
    }

    fun refreshRadio() {
        val owner = profile?.id ?: return
        if (paused || migrating || radioJob?.isActive == true) return
        val token = epoch
        radioJob = viewModelScope.launch {
            val batch = safely { client.radio(radioToken) } ?: return@launch
            if (!stillCurrent(token, owner)) return@launch
            val rows = batch.tracks.filter { it.track.identity.accountId == owner }
            if (rows.isNotEmpty()) {
                radio = rows
                radioToken = batch.continuation
            }
        }
    }

    fun recentSongs() {
        if (Kg19Directory.diagnostics) return
        val owner = profile?.id ?: return
        if (paused || migrating || recentJob?.isActive == true) return
        val token = epoch
        recent = kgRecent(owner, playback.played.value, cloudRecent)
        recentJob = viewModelScope.launch {
            val items = safely { client.recent() } ?: return@launch
            if (stillCurrent(token, owner)) {
                cloudRecent = items.filter { it.track.identity.accountId == owner }
                recent = kgRecent(owner, playback.played.value, cloudRecent)
            }
        }
    }

    fun home() {
        if (Kg19Directory.diagnostics) return
        val owner = profile?.id ?: return
        if (loading || paused || migrating || homeJob != null) return
        val token = epoch
        refreshRadio()
        homeBusy = true
        homeJob = viewModelScope.launch {
            try {
                coroutineScope {
                    launch {
                        val songs = safely { client.daily() }
                        if (stillCurrent(token, owner)) {
                            daily = songs.orEmpty().filter { it.track.identity.accountId == owner }
                            dailyFailed = daily.isEmpty()
                        }
                    }
                    launch {
                        val data = safely { client.recommendations() }.orEmpty()
                            .ifEmpty { safely { client.home() }.orEmpty() }
                        if (stillCurrent(token, owner)) picks = data.flatMap { it.collections }
                            .filter { it.identity.accountId == owner }.distinctBy { it.stableId }
                    }
                    launch {
                        val chart = safely { KugouCatalog().fetch(KgQuery(KgKind.CHART, collection = 8888), 1) }
                        if (stillCurrent(token, owner)) top = chart?.rows.orEmpty().mapNotNull { it.details(owner) }
                    }
                }
            } finally {
                if (epoch == token) homeBusy = false
            }
        }
    }

    fun retryDaily() {
        if (homeBusy || loading || !dailyFailed) return
        dailyFailed = false
        homeJob = null
        home()
    }

    private fun resetHome(keepPages: Boolean = false) {
        changeJob?.cancel()
        changeJob = null
        // Logout discards the old owner's work. A full reload supersedes all
        // previous notifications; changes during that load queue separately.
        changes.clear()
        latestJob?.cancel()
        latestJob = null
        radioJob?.cancel()
        radioJob = null
        radioToken = null
        recentJob?.cancel()
        recentJob = null
        cancelWarmup()
        if (keepPages) {
            // Keep a stale page for display, but force the next read to validate it.
            firstPages.snapshot().forEach { (id, entry) -> firstPages.put(id, -120_001L to entry.second) }
        } else {
            firstPages.evictAll()
            artwork.clear()
            latest = emptyList()
        }
        pageErrors.evictAll()
        cloudRecent = emptyList()
        recent = emptyList()
        radio = emptyList()
        dailyFailed = false
        homeJob?.cancel()
        homeJob = null
        homeBusy = false
        daily = emptyList()
        top = emptyList()
        picks = emptyList()
    }

    fun reload() = refreshShelves(force = true)
    fun refreshProfile() = refreshShelves(force = true, manualProfile = true)

    private suspend fun fetchShelves(token: Long, owner: String, force: Boolean,
                                     changed: Set<SourceLibrarySection>? = null) {
        val updated = mutableMapOf<SourceLibrarySection, List<SourceCollection>>()
        val problems = readKgShelves(owner, { stillCurrent(token, owner) },
            { client.shelfSnapshot(force) }) { part, rows ->
            if (changed == null || part in changed) {
                updated[part] = rows
                Kg19Directory.note("section=" + part.name + " rows=" + rows.size)
            }
        }.filterKeys { changed == null || it in changed }
        currentCoroutineContext().ensureActive()
        if (!stillCurrent(token, owner)) return
        problems.forEach { (part, issue) ->
            Kg19Directory.note("section=" + part.name + " issue=" + issue.name)
        }
        failures = if (changed == null) problems else (failures - changed) + problems
        if (updated.isEmpty()) return

        val dirty = kgChangedShelves(sections, updated, notified = changed != null)
        sections = sections + updated
        if (changed != null && SourceLibrarySection.FAVORITE_TRACKS in updated) {
            latestJob?.cancel()
            latestJob = null
            loadLatest()
        }
        // Don't cancel a foreground album just because "我喜欢" was edited.
        // Detach the old waiter before cancelling a shared task it may be awaiting.
        val open = selected?.takeIf { it.stableId in dirty }
        if (open != null) resetPage(keepRows = true)
        for (key in dirty) {
            warming.remove(key)?.cancel()
            val row = updated.values.asSequence().flatten().firstOrNull { it.stableId == key }
            val entry = firstPages.get(key)
            if (row == null || entry == null || row.count == 0) firstPages.remove(key)
            else firstPages.put(key, -120_001L to entry.second)
            pageErrors.remove(key)
        }
        if (open != null) {
            val fresh = updated.values.asSequence().flatten().firstOrNull { it.stableId == open.stableId }
            if (fresh != null) {
                selected = fresh
                visit = visit?.let { old ->
                    KgVisit(old.route, old.parent, fresh, old.key, old.filter).also {
                        it.compact = old.compact
                        if (it.cover.isBlank()) it.cover = old.cover
                    }
                }
            }
            if (fresh == null || paused) {
                if (fresh == null) tracks = emptyList()
                trackIssue = issue ?: KgLibraryIssue.RESPONSE
                trackFailure = true
            } else next()
        }
        persist(token, owner)
    }

    private fun refreshShelves(force: Boolean, manualProfile: Boolean = false) {
        val owner = profile?.id ?: return
        if (loading || migrating) return
        closeTracks()
        resetHome(keepPages = true)
        val token = ++epoch
        loading = true
        notice = 0
        failures = emptyMap()
        accountIssue = null
        load = viewModelScope.launch {
            try {
                if (!stillCurrent(token, owner)) return@launch
                val saved = withContext(Dispatchers.IO) {
                    playback.shelves.restore(owner) { valid(token, owner) }
                }
                if (!stillCurrent(token, owner)) return@launch
                sections = saved + sections
                Kg19Directory.note("shelf cacheSections=" + saved.size + " rows=" + saved.values.sumOf { it.size })
                if (migrating) return@launch
                // Profile refresh is the only explicit renewal path. Do it BEFORE
                // a fresh directory read, so an older rejection cannot outlive it.
                if (manualProfile) {
                    val refresh = readKg { client.refresh() }
                    if (!stillCurrent(token, owner)) return@launch
                    val state = refresh.getOrNull()
                    if (checkKgSession(owner, state) != KgSessionCheck.CURRENT) {
                        accountIssue = refresh.exceptionOrNull()?.let(::libraryIssue) ?: KgLibraryIssue.SESSION
                        return@launch
                    }
                    profile = state?.account
                    schedule.record(owner, success = true)
                }
                if (client.checkRequired.value) {
                    accountIssue = KgLibraryIssue.SESSION
                    return@launch
                }
                fetchShelves(token, owner, force)
                if (!stillCurrent(token, owner) || failures.values.any { it.pause } || migrating) return@launch
                if (member == null || manualProfile || schedule.due(owner)) {
                    val vip = readKg { client.member() }
                    if (!stillCurrent(token, owner)) return@launch
                    vip.getOrNull()?.let { member = it }
                    schedule.record(owner, success = vip.isSuccess)
                    vip.exceptionOrNull()?.let { accountIssue = libraryIssue(it) }
                }
                Kg19Directory.note("shelf complete=true active=" + sections.size + " failed=" + failures.size)
            } finally {
                if (epoch == token) {
                    loading = false
                    if (isActive) drainChanges()
                }
            }
        }
    }

    fun enter(item: SourceCollection, parent: String, key: String, open: (String) -> Unit) {
        val owner = profile?.id ?: return
        if (item.identity.accountId != null && item.identity.accountId != owner) return
        closeTracks()
        selected = item
        val target = KgVisit("kg:list:" + ++serial, parent, item, key)
        artwork[item.stableId]?.let { target.cover = it }
        visit = target
        open(target.route)
        showSaved(owner, item)
        if (paused) {
            trackIssue = issue
            trackFailure = true
        } else if (!migrating || !item.accountFavorites) next()
    }

    fun closeTracks() {
        resetPage()
        visit = null
        selected = null
    }

    private fun showSaved(owner: String, item: SourceCollection) {
        val cached = firstPages.get(item.stableId)?.second?.items.orEmpty()
        val recentRows = if (item.accountFavorites) display.forOwner(owner) else emptyList()
        val saved = kgRecent(owner, recentRows, cached)
        if (saved.isEmpty()) return
        tracks = saved
        displayOnly = true
        saved.firstNotNullOfOrNull { it.coverUrl.takeIf(String::isNotBlank) }?.let { cover ->
            if (item.accountFavorites || visit?.cover.isNullOrBlank()) {
                artwork[item.stableId] = cover
                visit?.cover = cover
            }
        }
    }

    private fun resetPage(keepRows: Boolean = false) {
        page.cancel()
        if (!keepRows) tracks = emptyList()
        displayOnly = tracks.isNotEmpty()
        cursor = null
        seen.clear()
        more = false
        trackFailure = false
        trackIssue = null
    }

    fun next() {
        val item = selected ?: return
        val owner = profile?.id ?: return
        val token = epoch
        if (loadingTracks || (migrating && item.accountFavorites)) return
        if (checkRequired) {
            trackFailure = true
            trackIssue = KgLibraryIssue.SESSION
            return
        }
        val start = cursor
        trackFailure = false
        trackIssue = null
        fun failed(error: KgLibraryIssue) {
            if (epoch == token && selected === item) {
                trackIssue = error
                trackFailure = true
            }
        }
        page.start(viewModelScope, interrupted = { failed(KgLibraryIssue.RESPONSE) }) {
            val result = if (start == null) first(item).await() else {
                val response = readKg { client.tracks(item, start) }
                ensureActive()
                if (!stillCurrent(token, owner) || selected !== item) return@start failed(KgLibraryIssue.SESSION)
                response.exceptionOrNull()?.let {
                    val error = libraryIssue(it)
                    trackIssue = error
                }
                response.getOrNull()
            }
            ensureActive()
            if (!stillCurrent(token, owner) || selected !== item) return@start failed(KgLibraryIssue.SESSION)
            if (result == null || result.items.any { it.track.identity.accountId != null && it.track.identity.accountId != owner }) {
                return@start failed(trackIssue ?: pageErrors.get(item.stableId) ?: KgLibraryIssue.RESPONSE)
            }
            trackIssue = null
            displayOnly = false
            tracks = (if (start == null) emptyList() else tracks) + result.items.map { song ->
                if (song.track.identity.accountId != null) song else
                    song.copy(track = song.track.copy(identity = song.track.identity.copy(accountId = owner)))
            }
            cursor = result.nextCursor?.takeIf { it.isNotBlank() && seen.add(it) }
            if (start == null && item.stableId.startsWith("kugou-cloudlist:")) {
                if (item.accountFavorites) latest = tracks.take(12)
                if (item.accountFavorites || item.artwork.url.isNullOrBlank()) {
                    tracks.firstNotNullOfOrNull { it.coverUrl.takeIf(String::isNotBlank) }?.let {
                        artwork[item.stableId] = it
                        visit?.takeIf { page -> page.item.stableId == item.stableId }?.cover = it
                    }
                }
            }
            more = cursor != null
        }
    }

    private suspend fun <T> safely(block: suspend () -> T): T? = try {
        withContext(Dispatchers.IO) { block() }
    } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

    private fun clearView(expired: Boolean = false) {
        val owner = profile?.id
        client.invalidateDisplayLikes()
        getApplication<NightWaveApp>().likeSync.clear(io.github.lizhongpin167.nightwave.sync.Platform.KUGOU,
            retainMigration = expired)
        playback.clear()
        closeTracks()
        resetHome()
        reset()
        schedule.clear()
        profile = null
        member = null
        sections = emptyMap()
        failures = emptyMap()
        accountIssue = null
        loading = false
        if (!expired && owner != null) viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable + Dispatchers.IO) { playback.shelves.forget(owner) }
        }
    }
    fun logout() {
        load?.cancel()
        clearView()
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) { client.signOut() }
    }
    override fun onCleared() { client.cancel() }
}
