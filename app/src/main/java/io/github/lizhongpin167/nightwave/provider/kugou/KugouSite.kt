package io.github.lizhongpin167.nightwave.provider.kugou

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.webkit.*
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.ui.*
import io.github.lizhongpin167.nightwave.ui.Text
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

internal const val KG_HOME = "https://www.kugou.com/"

internal fun kgDesktopAgent(defaultAgent: String): String {
    val chrome = Regex("""\bChrome/[0-9.]+""").find(defaultAgent)?.value
    return listOfNotNull("Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko)",
        chrome, "Safari/537.36").joinToString(" ")
}

internal fun kgWebHost(address: String): String? {
    val u = address.toHttpUrlOrNull() ?: return null
    if (!u.isHttps || u.port != 443 || u.username.isNotEmpty() || u.password.isNotEmpty()) return null
    return u.host.takeIf { it == "kugou.com" || it.endsWith(".kugou.com") }
}

internal data class KgWebProfile(val name: String, val avatar: String?)

internal fun kgHeaderProfile(url: String, raw: String): KgWebProfile? {
    if (url != KG_HOME || raw.length !in 2..2048) return null
    val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
    val name = (obj.opt("name") as? String)?.trim() ?: return null
    if (name.isBlank() || name.length > 96 || name.any { it.isISOControl() }) return null
    val image = (obj.opt("avatar") as? String)?.toHttpUrlOrNull()?.takeIf {
        it.host in setOf("imge.kugou.com", "imgessl.kugou.com", "img.kugou.com", "imgecn.kugou.com") &&
            it.port == (if (it.isHttps) 443 else 80) && it.username.isEmpty() && it.password.isEmpty() &&
            it.encodedPath.startsWith("/kugouicon/") && it.query == null && it.fragment == null
    }?.newBuilder()?.scheme("https")?.port(443)?.build()?.toString()
    return KgWebProfile(name, image)
}

// Only the rendered desktop header. Both menus exist in the signed-out HTML too.
// Never read forms, cookies, local storage, hidden account data or login redirects.
private const val KG_HEADER = """
(() => {
    if (location.href !== 'https://www.kugou.com/' || document.visibilityState !== 'visible') return null;
    const shown = e => e && e.getClientRects().length && getComputedStyle(e).visibility === 'visible';
    const box = document.querySelector('.cmhead1_d6._userinfoBox');
    const login = document.querySelector('.cmhead1_d5._login');
    if (!box || !login) return null;
    if (shown(login) && !shown(box)) return false;
    if (!shown(box) || shown(login)) return null;
    const label = box.querySelector('.cmhead1_sp1');
    const image = box.querySelector('img.cmhead1_i2');
    if (!label || !shown(image) || !box.querySelector('a._logout')) return null;
    const name = label.textContent.trim();
    if (!name || name.length > 96) return null;
    return {name, avatar: (image.currentSrc || image.src || '').split(/[?#]/)[0].slice(0, 512)};
})()
"""

// User-initiated official website, no JavascriptInterface or access to credentials.
// The external action always opens the original public URL, never a login redirect.
@SuppressLint("SetJavaScriptEnabled")
@Composable internal fun KugouSite(address: String, profile: (KgWebProfile?) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val originalHost = requireNotNull(kgWebHost(address))
    val noBrowser = word(R.string.kg_no_browser)
    var view by remember { mutableStateOf<WebView?>(null) }
    var host by remember { mutableStateOf(originalHost) }
    var failed by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(true) }
    var attempt by remember { mutableIntStateOf(0) }
    val currentProfile by rememberUpdatedState(profile)
    val currentClose by rememberUpdatedState(close)
    LaunchedEffect(view, failed, address) {
        val page = view ?: return@LaunchedEffect
        if (address != KG_HOME || failed) return@LaunchedEffect
        val scope = this
        var previous: KgWebProfile? = null
        var misses = 0
        var done = false
        var pending = false
        while (isActive && !done) {
            delay(700)
            if (view !== page || page.url != KG_HOME || !page.isShown || pending) continue
            pending = true
            page.evaluateJavascript(KG_HEADER) { result ->
                pending = false
                if (!scope.isActive || done || view !== page || page.url != KG_HOME) return@evaluateJavascript
                val candidate = kgHeaderProfile(address, result.orEmpty())
                misses = if (result == "false") misses + 1 else 0
                if (misses == 4) currentProfile(null)
                if (candidate != null && candidate == previous) {
                    done = true
                    currentProfile(candidate)
                    currentClose()
                }
                previous = candidate
            }
        }
    }
    fun browser() {
        try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address)).addCategory(Intent.CATEGORY_BROWSABLE)) }
        catch (_: ActivityNotFoundException) { Toast.makeText(context, noBrowser, Toast.LENGTH_SHORT).show() }
    }
    BackHandler {
        val page = view
        if (!failed && page != null && page.canGoBack()) page.goBack() else close()
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            WaveIconButton(close) { Icon(Icons.Outlined.Close, word(R.string.close_action)) }
            Text(host, Modifier.weight(1f).padding(horizontal = 10.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            WaveIconButton({ browser() }) { Icon(Icons.AutoMirrored.Outlined.OpenInNew, word(R.string.kg_browser)) }
        }
        if (failed) {
            Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(word(R.string.kg_web_failed))
                WaveTextButton({ host = originalHost; busy = true; attempt++; failed = false }) { Text(word(R.string.kg_retry)) }
                WaveTextButton({ browser() }) { Text(word(R.string.kg_browser)) }
            }
        } else key(address, attempt) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            AndroidView(factory = { ctx ->
                WebView(ctx).apply {
                    view = this
                    settings.apply {
                        // Request the desktop site before the first navigation. Preserve WebView's engine version.
                        userAgentString = kgDesktopAgent(userAgentString)
                        useWideViewPort = true
                        loadWithOverviewMode = true
                        textZoom = 100
                        allowFileAccess = false
                        allowContentAccess = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        mediaPlaybackRequiresUserGesture = true
                        javaScriptCanOpenWindowsAutomatically = false
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        setSupportMultipleWindows(false)
                        setSupportZoom(true)
                        builtInZoomControls = true
                        displayZoomControls = false
                    }
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean =
                            request.isForMainFrame && kgWebHost(request.url.toString()) == null

                        override fun onPageStarted(v: WebView, url: String, icon: android.graphics.Bitmap?) {
                            if (v !== view) return
                            val checked = kgWebHost(url)
                            if (checked == null) { v.stopLoading(); failed = true; return }
                            host = checked
                            busy = true
                        }

                        override fun onPageFinished(v: WebView, url: String) {
                            if (v === view) busy = false
                        }

                        override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (v === view && request.isForMainFrame) failed = true
                        }

                        override fun onReceivedHttpError(v: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                            if (v === view && request.isForMainFrame && response.statusCode >= 400) failed = true
                        }
                    }
                    loadUrl(address)
                }
            }, modifier = Modifier.fillMaxSize(), onReset = null, onRelease = { page ->
                if (view === page) view = null
                page.stopLoading()
                page.onPause()
                page.destroy()
            })
        }
    }
}
