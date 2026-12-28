package io.github.lizhongpin167.nightwave.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.View
import androidx.core.view.doOnLayout
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import io.github.lizhongpin167.nightwave.BuildConfig
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.lladlam.melox.core.provider.qqmusic.PhoneCodeField
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.provider.qq.*
import kotlinx.coroutines.delay

@Composable internal fun SmsFailureLabel(issue: SmsIssue, status: SmsStatus) {
    val message = word(when (issue.problem) {
        SmsProblem.SERVICE -> when (issue.hint) {
            SmsHint.AUTH -> R.string.qq_phone_auth_rejected
            SmsHint.OFFICIAL -> R.string.qq_tip_official
            SmsHint.BIND -> R.string.qq_tip_bind
            SmsHint.CHOOSE -> R.string.qq_tip_choose
            SmsHint.DEVICE -> R.string.qq_tip_device
            SmsHint.UPGRADE -> R.string.qq_tip_upgrade
            SmsHint.VERIFY -> R.string.qq_tip_verify
            SmsHint.QR -> R.string.qq_tip_qr
            SmsHint.INVALID -> R.string.qq_sms_incorrect
            SmsHint.EXPIRED -> R.string.qq_sms_expired
            SmsHint.FREQUENT -> R.string.qq_sms_frequent
            null -> R.string.qq_service_error
        }
        SmsProblem.RECHECK -> R.string.qq_repeat_check
        SmsProblem.HTTP -> R.string.qq_http_error
        SmsProblem.TIMEOUT -> R.string.qq_timeout
        SmsProblem.NETWORK -> R.string.qq_network
        SmsProblem.FORMAT -> R.string.qq_bad_format
        SmsProblem.ACCOUNT -> R.string.qq_no_profile_id
        SmsProblem.SESSION -> R.string.qq_missing_session
        SmsProblem.LOCAL -> R.string.qq_restore_error
        SmsProblem.OTHER -> R.string.qq_auth_error
    })
    val phase = word(if (status == SmsStatus.SEND_ERROR) R.string.qq_phase_send else R.string.qq_phase_login)
    val label = when (issue.field) {
        PhoneCodeField.RESPONSE -> word(R.string.qq_response_code)
        PhoneCodeField.LOGIN_SERVER -> word(R.string.qq_login_service_code)
        null -> "HTTP"
    }
    val diagnostic = issue.status?.let { "\n$label $it" }.orEmpty()
    Text("$phase · $message$diagnostic", Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
        fontSize = 14.sp, lineHeight = 20.sp)
}

// Fixed labels and coarse platform versions only. Never display a URL, phone,
// verification code, cookie, response text or a device identifier in this view.
@Composable internal fun PhoneEnvironment() {
    val engine = remember {
        runCatching { WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')?.toIntOrNull() }
            .getOrNull()?.takeIf { it in 1..999 }?.let { " · WebView $it" }.orEmpty()
    }
    Text("NightWave ${BuildConfig.VERSION_CODE} · API ${android.os.Build.VERSION.SDK_INT}$engine",
        textAlign = TextAlign.Center, fontSize = 12.sp, lineHeight = 17.sp)
}

// The challenge is rendered by Tencent inside its own web surface. There is no JS
// bridge, DOM inspection, browser cookie export or interception of the slider result.
@SuppressLint("SetJavaScriptEnabled")
@Composable internal fun QqVerificationDialog(
    page: QqVerification, onDismiss: () -> Unit, onContinue: () -> Unit
) {
    val focus = LocalFocusManager.current
    LaunchedEffect(page) { focus.clearFocus(force = true) }
    val sending = page.afterOpen == SmsStatus.RETRY_SEND
    var generation by remember(page) { mutableIntStateOf(0) }
    var submitted by remember(page) { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(
        usePlatformDefaultWidth = false, dismissOnClickOutside = false
    )) {
        WindowTouch {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.Center) {
                val compact = maxHeight < 460.dp
                val narrow = maxWidth < 480.dp
                val gap = if (compact) 4.dp else 12.dp
                val edge = if (narrow || compact) 0.dp else 16.dp
                val radius = if (narrow || compact) 0.dp else 26.dp
                Surface(Modifier.widthIn(max = 560.dp).heightIn(max = 720.dp).fillMaxSize(),
                    shape = RoundedCornerShape(radius), tonalElevation = 8.dp) {
                    key(page, generation) {
                        var stage by remember { mutableStateOf(CheckView.LOADING) }
                        var disposed by remember { mutableStateOf(false) }
                        LaunchedEffect(stage) {
                            if (stage == CheckView.LOADING) {
                                delay(25_000)
                                if (stage == CheckView.LOADING) stage = CheckView.TIMEOUT
                            }
                        }
                        fun move(next: CheckView) {
                            if (!disposed && !stage.failed) stage = next
                        }
                        fun stopRedirect() = move(stage.stopped())
                        Column(Modifier.fillMaxSize().padding(horizontal = edge, vertical = gap),
                            verticalArrangement = Arrangement.spacedBy(gap)) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(word(R.string.qq_security), Modifier.weight(1f), fontSize = 18.sp,
                                    fontWeight = FontWeight.SemiBold)
                                if (stage.shown) WaveIconButton({ generation++ }) {
                                    Icon(Icons.Outlined.Refresh, word(R.string.qq_reload_check))
                                }
                                WaveTextButton(onDismiss) { Text(word(R.string.cancel)) }
                            }
                            Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(16.dp)),
                                contentAlignment = Alignment.Center) {
                                if (!stage.failed) {
                                    AndroidView<View>(modifier = Modifier.fillMaxSize(), factory = { context ->
                                        val browser = try { WebView(context) } catch (_: RuntimeException) { null }
                                        if (browser == null) {
                                            View(context).apply { post { move(CheckView.ENGINE) } }
                                        } else browser.apply {
                                            isSaveEnabled = false
                                            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                                            settings.apply {
                                                javaScriptEnabled = true
                                                domStorageEnabled = true
                                                useWideViewPort = true
                                                loadWithOverviewMode = true
                                                builtInZoomControls = true
                                                displayZoomControls = false
                                                allowFileAccess = false
                                                allowContentAccess = false
                                                javaScriptCanOpenWindowsAutomatically = false
                                                setSupportMultipleWindows(true)
                                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                                cacheMode = WebSettings.LOAD_NO_CACHE
                                            }
                                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                                            setDownloadListener { _, _, _, _, _ -> stopRedirect() }
                                            webViewClient = object : WebViewClient() {
                                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                                    if (!request.isForMainFrame) return request.url.scheme != "https"
                                                    if (QqVerification.from(request.url.toString(), sending) != null) return false
                                                    stopRedirect()
                                                    return true
                                                }

                                                override fun onPageStarted(view: WebView, url: String?, icon: Bitmap?) {
                                                    if (disposed) return
                                                    if (QqVerification.from(url.orEmpty(), sending) == null) {
                                                        view.stopLoading()
                                                        move(CheckView.BLOCKED)
                                                    } else move(CheckView.LOADING)
                                                }

                                                override fun onPageCommitVisible(view: WebView, url: String?) {
                                                    if (disposed || QqVerification.from(url.orEmpty(), sending) == null) return
                                                    move(stage.committed())
                                                }

                                                // Some WebView versions skip onPageCommitVisible. Request a
                                                // draw fence, never treat a navigation as passing the check.
                                                override fun onPageFinished(view: WebView, url: String?) {
                                                    if (disposed || stage != CheckView.LOADING ||
                                                        QqVerification.from(url.orEmpty(), sending) == null || view.url != url) return
                                                    view.postVisualStateCallback(0L, object : WebView.VisualStateCallback() {
                                                        override fun onComplete(requestId: Long) {
                                                            if (!disposed && stage == CheckView.LOADING && view.url == url)
                                                                move(stage.committed())
                                                        }
                                                    })
                                                }

                                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                                    if (request.isForMainFrame) move(CheckView.NETWORK)
                                                }

                                                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                                                    if (request.isForMainFrame) move(CheckView.HTTP)
                                                }

                                                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                                    move(CheckView.ENGINE)
                                                    return true
                                                }
                                            }
                                            // Give the mobile site the real viewport on its first layout.
                                            doOnLayout {
                                                if (!disposed && !stage.failed && !page.open { address -> loadUrl(address) })
                                                    move(CheckView.ENGINE)
                                            }
                                        }
                                    }, onRelease = { view ->
                                        disposed = true
                                        if (view is WebView) view.destroy()
                                    }, update = {})
                                    if (stage == CheckView.LOADING) CircularProgressIndicator()
                                } else {
                                    Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally) {
                                        val message = when (stage) {
                                            CheckView.NETWORK -> R.string.qq_check_network
                                            CheckView.TIMEOUT -> R.string.qq_check_timeout
                                            CheckView.ENGINE -> R.string.qq_check_engine
                                            CheckView.BLOCKED -> R.string.qq_check_blocked
                                            else -> R.string.qq_web_error
                                        }
                                        Text(word(message), textAlign = TextAlign.Center)
                                        if (stage == CheckView.HTTP) Text("HTTP", fontSize = 12.sp)
                                        PhoneEnvironment()
                                    }
                                }
                            }
                            val stopped = stage == CheckView.REDIRECT_STOPPED
                            if ((!compact || stopped) && !stage.failed) {
                                Text(word(if (stopped) R.string.qq_redirect else R.string.qq_check_hint),
                                    Modifier.fillMaxWidth().padding(horizontal = 12.dp), textAlign = TextAlign.Center,
                                    fontSize = 13.sp, lineHeight = 18.sp)
                            }
                            val action = Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(min = 48.dp)
                            if (stage.failed) {
                                NightButton({ generation++ }, action) { Text(word(R.string.qq_reload_check)) }
                            } else {
                                NightButton({
                                    if (!submitted && stage.shown) {
                                        submitted = true
                                        onContinue()
                                    }
                                }, action, enabled = stage.shown && !submitted) {
                                    Text(word(if (sending) R.string.qq_after_check_send else R.string.qq_after_check_login),
                                        textAlign = TextAlign.Center)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
