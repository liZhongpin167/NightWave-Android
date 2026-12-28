package io.github.lizhongpin167.nightwave.ui

import io.github.lizhongpin167.nightwave.R
import android.annotation.SuppressLint
import android.webkit.*
import android.util.Log
import android.view.View
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.lizhongpin167.nightwave.source.FnMusic
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** fnOS renders its own sign-in. No JS bridge, password interception or certificate override. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun FnNasSignIn(start: HttpUrl, api: FnMusic, cancel: (String) -> Unit, granted: (String) -> Unit) {
    var finished by remember(start) { mutableStateOf(false) }
    fun stop(message: String) {
        if (finished) return
        finished = true
        cancel(message)
    }
    fun navigate(target: String): Boolean {
        if (finished) return true
        val url = target.toHttpUrlOrNull()
        if (url == null || !api.sameServer(start, url)) {
            stop("授权页跳转到了其他地址，已停止。请填写飞牛实际登录地址")
            return true
        }
        if (url.encodedPath != "/music/oauth/result") return false
        val code = url.queryParameter("code")
        if (code.isNullOrBlank() || url.queryParameter("error") != null) stop("飞牛未完成授权")
        else {
            finished = true
            granted(code)
        }
        return true
    }
    var attempt by remember(start) { mutableIntStateOf(0) }
    Dialog(onDismissRequest = { stop("") }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        WindowTouch {
            Surface(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
                    val current = attempt
                    var desktop by remember(start) { mutableStateOf(false) }
                    fun adjustLayout(view: WebView) {
                        if (attempt != current || finished || view.width <= 0) return
                        val page = view.url?.toHttpUrlOrNull() ?: return
                        if (!api.sameServer(start, page) || page.encodedPath != start.encodedPath) return
                        // Only change layout on this server's /signin. Keep the same document
                        // when changing modes; no credentials, DOM data or callbacks cross to Kotlin.
                        val scale = (view.width / view.resources.displayMetrics.density / 1080f).coerceIn(.1f, 1f)
                        val viewport = if (desktop) "width=1080,initial-scale=$scale,minimum-scale=$scale,maximum-scale=5,user-scalable=yes"
                            else "width=device-width,initial-scale=1,maximum-scale=5,user-scalable=yes"
                        view.evaluateJavascript(FN_VIEWPORT.replace("VIEWPORT_SPEC", viewport), null)
                    }
                    var ready by remember(start,current) { mutableStateOf(false) }
                    var failed by remember(start,current) { mutableStateOf(false) }
                    LaunchedEffect(start, current) {
                        delay(15000)
                        if (!ready) failed = true
                    }
                    Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${start.scheme}://${start.host}:${start.port}", Modifier.weight(1f),
                            maxLines=2,overflow=TextOverflow.Ellipsis)
                        WaveTextButton(onClick = { stop("") }) { Text(word(R.string.cancel)) }
                    }
                    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),verticalAlignment=Alignment.CenterVertically) {
                        if (failed) Text(displayLabel("无法显示飞牛登录页，请检查网络后重试。"),
                            Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                        else if (!ready) Text(displayLabel("正在打开飞牛登录页…"),
                            Modifier.weight(1f),style=MaterialTheme.typography.bodySmall)
                        else Spacer(Modifier.weight(1f))
                        if (failed) WaveTextButton(onClick={ attempt++ }) {
                            Text(displayLabel("重新载入"))
                        } else WaveTextButton(onClick={ desktop = !desktop }) {
                            Text(displayLabel(if (desktop) "手机模式" else "电脑模式"))
                        }
                    }
                    if(!ready && !failed) LinearProgressIndicator(Modifier.fillMaxWidth())
                    key(start,current) {
                        AndroidView(modifier = Modifier.fillMaxWidth().weight(1f), factory = { context ->
                            WebView(context).apply {
                                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                                settings.apply {
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                    domStorageEnabled = true
                                    javaScriptEnabled = true
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    cacheMode = WebSettings.LOAD_NO_CACHE
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                }
                                CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                                // Report only coarse diagnostics. Never record URLs, codes or console content.
                                webChromeClient = object : WebChromeClient() {
                                    override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                                        if (message.messageLevel()==ConsoleMessage.MessageLevel.ERROR) {
                                            val kind = when {
                                                "SyntaxError" in message.message() -> "syntax"
                                                "TypeError" in message.message() -> "type"
                                                "import" in message.message() -> "module"
                                                else -> "script"
                                            }
                                            Log.w("FnSignIn","Page error: $kind")
                                        }
                                        return true
                                    }
                                }
                                webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                                        request.isForMainFrame && (attempt != current || navigate(request.url.toString()))

                                    override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                                        if (attempt != current || navigate(url)) view.stopLoading()
                                    }

                                    override fun onPageFinished(view: WebView, url: String) {
                                        adjustLayout(view)
                                    }

                                    override fun onPageCommitVisible(view: WebView, url: String) {
                                        if (!finished && attempt == current) {
                                            ready = true
                                            view.invalidate()
                                        }
                                    }

                                    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                        if (request.isForMainFrame) failed = true
                                        Log.w("FnSignIn","HTTP ${response.statusCode}, main=${request.isForMainFrame}")
                                    }

                                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                        if(request.isForMainFrame) failed = true
                                        Log.w("FnSignIn","Load error ${error.errorCode}, main=${request.isForMainFrame}")
                                    }

                                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                        if (!finished && attempt == current) stop("飞牛登录页加载失败，请检查网络和服务器证书")
                                        return true
                                    }
                                }
                                post { if(isAttachedToWindow && current==attempt && !finished) loadUrl(start.toString()) }
                            }
                        }, update = { view ->
                            if (ready && view.tag != desktop) {
                                view.tag = desktop
                                adjustLayout(view)
                            }
                        }, onRelease = { view ->
                            view.stopLoading()
                            view.webChromeClient = null
                            view.webViewClient = WebViewClient()
                            view.destroy()
                        })
                    }
                }
            }
        }
    }
}

// Some phone WebViews collapse the fnOS 100vh - safe-area calculation to zero.
// Give that wrapper the visible viewport. Desktop fnOS already has a minimum height.
// Install one stylesheet even when the single-page app renders its form later.
private const val FN_VIEWPORT = """
(function () {
    if (!location.pathname.endsWith('/signin') || !document.head) return;
    var viewport = document.querySelector('meta[name="viewport"]');
    if (viewport) viewport.content = 'VIEWPORT_SPEC';
    if (document.getElementById('nightwave-fn-viewport')) return;
    var css = document.createElement('style');
    css.id = 'nightwave-fn-viewport';
    css.textContent = '@media (max-width: 1023px) {' +
        'html body .login-form {height:100vh!important;height:100dvh!important;' +
        'min-height:100vh!important;min-height:100dvh!important;overflow-y:auto!important;}' +
        'html body .login-form > :first-child {flex-shrink:0; max-width:100%; margin-block:auto;}' +
        '} @media (max-width:1023px) and (max-height:480px) {' +
        'html body .login-form {justify-content:flex-start!important;}}';
    document.head.appendChild(css);
})();
"""
