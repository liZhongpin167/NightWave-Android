package io.github.lizhongpin167.nightwave.ui

import android.app.Application
import android.content.ContentValues
import android.provider.MediaStore
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.lizhongpin167.nightwave.BuildConfig
import io.github.lizhongpin167.nightwave.R
import kotlinx.coroutines.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

private val web by lazy {
    OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(150, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()
}

private val catalogClient by lazy {
    web.newBuilder().connectTimeout(5, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS).build()
}

private fun readCatalog(endpoint: HttpUrl): String {
    val request = Request.Builder().url(endpoint).header("Cache-Control", "no-cache")
        .header("Accept", "application/json").header("User-Agent", "NightWave-Android").build()
    return catalogClient.newCall(request).execute().use { response ->
        if (response.code != 200) throw IOException("Release catalog HTTP " + response.code)
        val source = response.body?.source() ?: throw BadMetadata()
        if (source.request(1024L * 1024 + 1)) throw BadMetadata()
        source.readUtf8()
    }
}

private fun updateResponse(start: HttpUrl): Response {
    var url = start
    repeat(5) {
        val request = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
        val response = web.newCall(request).execute()
        if (response.code == 200) return response
        url = response.use {
            check(it.isRedirect)
            updateRedirect(start, url, requireNotNull(it.header("Location")))
        }
    }
    error("Too many redirects")
}

internal class UpdateClient(private val app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("nightwave_updates", 0)
    private val savedLane = prefs.getString("lane", null)
    var lane by mutableStateOf(restoredUpdateLane(savedLane,
        BuildConfig.BETA || (BuildConfig.PUBLIC_BETA && !BuildConfig.FORMAL_TRIAL)))
        private set
    init {
        if (savedLane == UpdateLane.NIGHTLY.name) prefs.edit().putString("lane", lane.name).apply()
    }
    var auto by mutableStateOf(prefs.getBoolean("auto", true))
        private set
    var wifi by mutableStateOf(prefs.getBoolean("wifi", true))
        private set
    var busy by mutableStateOf(false)
        private set
    var status by mutableIntStateOf(0)
        private set
    var progress by mutableIntStateOf(-1)
        private set
    var update by mutableStateOf<Candidate?>(null)
        private set
    var automatic by mutableStateOf(false)
        private set
    private var temporary: File? = null
    // The public Downloads copy is a fallback, never the file handed to the installer.
    var verifiedApk by mutableStateOf<File?>(null)
        private set

    private fun keepVerified(file: File, message: Int) {
        check(temporary == file)
        temporary = null
        verifiedApk = file
        status = message
    }

    private fun releaseVerified() {
        verifiedApk?.delete()
        verifiedApk = null
    }

    fun choose(value: UpdateLane) {
        if (busy || value !in selectableUpdateLanes) return
        lane = value
        failedAt = 0L
        prefs.edit().putString("lane", value.name).apply()
        status = 0
        update = null
        releaseVerified()
    }
    fun automatic(enabled: Boolean) {
        auto = enabled
        prefs.edit().putBoolean("auto", enabled).apply()
        if (enabled) checkFeed(background = true)
    }
    fun wireless(enabled: Boolean) {
        wifi = enabled
        prefs.edit().putBoolean("wifi", enabled).apply()
    }
    private fun clockKey() = "release_checked_" + lane.name
    private var failedAt = 0L
    fun checkFeed(background: Boolean) {
        if (busy || update != null) return
        if (background && !automaticDue(auto, System.currentTimeMillis(),
                prefs.getLong(clockKey(), 0), failedAt)) return
        automatic = background
        status = 0
        busy = true
        val selected = lane
        viewModelScope.launch {
            try {
                val result = if (BuildConfig.FORMAL_TRIAL) {
                    withContext(Dispatchers.IO) {
                        val endpoint = TRIAL_FEED.toHttpUrl()
                        UpdateCheck(parseFeed(readCatalog(endpoint), endpoint, true, app.packageName,
                            selected, BuildConfig.VERSION_CODE))
                    }
                } else {
                    checkReleases(selected, BuildConfig.VERSION_CODE, ::readCatalog)
                }
                failedAt = if (result.partial) System.currentTimeMillis() else 0L
                if (!background || auto) {
                    if (!result.partial) prefs.edit().putLong(clockKey(), System.currentTimeMillis()).apply()
                    update = result.item
                }
                if (result.item == null && !background)
                    status = if (result.partial) R.string.up_partial else R.string.up_no_new
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: BadMetadata) {
                failedAt = System.currentTimeMillis()
                if (!background) status = R.string.up_bad_metadata
            }
            catch (_: Exception) {
                failedAt = System.currentTimeMillis()
                if (!background) status = if (BuildConfig.FORMAL_TRIAL) R.string.up_bridge_failed else R.string.up_failed
            }
            finally { busy = false }
        }
    }
    fun dismiss() {
        if (busy) return
        if (update != null) prefs.edit().putLong(clockKey(), System.currentTimeMillis()).apply()
        status = 0
        update = null
        releaseVerified()
    }
    private fun allowed(): Boolean {
        if (!wifi || BuildConfig.FORMAL_TRIAL) return true
        val cm = app.getSystemService(ConnectivityManager::class.java) ?: return false
        return cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }
    @Suppress("DEPRECATION")
    private fun validate(file: File, item: Candidate) {
        val pm = app.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val remote = requireNotNull(pm.getPackageArchiveInfo(file.path, flags))
        val local = pm.getPackageInfo(app.packageName, flags)
        require(remote.packageName == local.packageName && remote.versionName == item.version)
        if (Build.VERSION.SDK_INT >= 28) {
            require(remote.longVersionCode == item.build.toLong() && remote.longVersionCode > local.longVersionCode)
            val expected = requireNotNull(local.signingInfo).apkContentsSigners.toSet()
            require(expected.isNotEmpty() && expected == requireNotNull(remote.signingInfo).apkContentsSigners.toSet())
        } else {
            require(remote.versionCode == item.build && item.build > local.versionCode)
            val expected = requireNotNull(local.signatures).toSet()
            require(expected.isNotEmpty() && expected == requireNotNull(remote.signatures).toSet())
        }
    }
    var pendingName by mutableStateOf<String?>(null)
        private set
    fun launchExport(launch: (String) -> Unit) {
        val name = pendingName ?: return
        pendingName = null
        try { launch(name) }
        catch (_: android.content.ActivityNotFoundException) { status = R.string.up_save_failed; finish() }
        catch (_: IllegalStateException) { status = R.string.up_save_failed; finish() }
    }
    fun download() {
        val item = update ?: return
        if (busy) return
        if (verifiedApk != null) return
        if (!allowed()) { status = R.string.up_wifi_needed; return }
        busy = true
        status = 0
        progress = 0
        viewModelScope.launch {
            var handoff = false
            try {
                val file = withContext(Dispatchers.IO) {
                    val dir = File(app.cacheDir, "nightwave-updates")
                    check(dir.isDirectory || dir.mkdirs())
                    File.createTempFile("nightwave-update-", ".apk", dir)
                }
                temporary = file
                withContext(Dispatchers.IO) {
                    updateResponse(item.url).use { response ->
                        file.outputStream().use { out ->
                            verifyTransfer(requireNotNull(response.body).byteStream(), out, item) {
                                ensureActive()
                                check(allowed())
                                progress = it
                            }
                        }
                    }
                    validate(file, item)
                }
                progress = -1
                val name = "NightWave-" + item.version + "-" + item.build + "-Release.apk"
                if (Build.VERSION.SDK_INT >= 29) {
                    withContext(Dispatchers.IO) { saveDownload(file, name) }
                    keepVerified(file, R.string.up_saved_downloads)
                } else {
                    pendingName = name
                    handoff = true
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                status = when {
                    progress == -1 -> R.string.up_save_failed
                    !allowed() -> R.string.up_wifi_needed
                    else -> R.string.up_invalid
                }
            }
            finally { if (!handoff) finish() }
        }
    }
    // Only publish to Downloads after package, version, SHA-256 and the local signer all match.
    @androidx.annotation.RequiresApi(29)
    private fun saveDownload(file: File, name: String) {
        val resolver = app.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, name)
            put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
        try {
            checkNotNull(resolver.openOutputStream(uri, "w")).use { out ->
                file.inputStream().use { check(it.copyTo(out) == file.length()) }
            }
            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            check(resolver.update(uri, values, null, null) == 1)
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }
    fun export(uri: Uri?) {
        val file = temporary ?: return
        if (uri == null) { finish(); return }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { out ->
                        file.inputStream().use { check(it.copyTo(out) == file.length()) }
                    }
                }
                keepVerified(file, R.string.up_saved)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { status = R.string.up_save_failed }
            finally { finish() }
        }
    }
    private fun finish() {
        temporary?.delete()
        temporary = null
        progress = -1
        busy = false
    }
    override fun onCleared() { temporary?.delete(); releaseVerified() }
}
