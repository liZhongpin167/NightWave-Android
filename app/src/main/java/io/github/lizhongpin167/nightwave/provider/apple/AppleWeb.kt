package io.github.lizhongpin167.nightwave.provider.apple

import android.annotation.SuppressLint
import android.app.Dialog
import androidx.core.net.toUri
import android.os.Message
import android.view.ViewGroup
import android.webkit.*
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
import org.json.JSONObject

// A message port belongs to exactly one session and only to the local main frame.
// No JavaScript interface, credential inspection, or native bridge on the sign-in window.
@SuppressLint("SetJavaScriptEnabled")
internal class AppleWeb(private val host: ComponentActivity, private val failed: () -> Unit) : AppleAudio {
    val root = FrameLayout(host)
    private val login = CompletableDeferred<String>()
    private val web = WebView(host)
    private var popup: Dialog? = null
    private var channel: WebMessagePort? = null
    private var closed = false
    private var generation = 0L
    private var configured = false
    override var position = 0L
        private set
    override var playing = false
        private set

    private fun fail() {
        if (closed) return
        playing = false
        if (!login.isCompleted) login.completeExceptionally(IllegalStateException("MusicKit"))
        else failed()
    }

    private fun event(message: String) {
        if (closed || web.url != APPLE_PAGE) return
        val data = runCatching { JSONObject(message) }.getOrNull() ?: return
        when (data.optString("kind")) {
            "ready" -> configured = true
            "authorized" -> {
                val user = data.optString("user")
                if (!configured || user.isBlank()) fail() else login.complete(user)
            }
            "error" -> if (!data.has("seq") || data.optLong("seq") == generation) fail()
            "state" -> if (generation > 0 && data.optLong("seq") == generation) {
                position = data.optLong("ms").coerceAtLeast(0)
                playing = data.optBoolean("playing")
            }
            "closed" -> release()
        }
    }

    suspend fun authorize(developer: String): String {
        val html = host.assets.open("apple/player.html").bufferedReader().use { it.readText() }
            .replace("NWAPPLE", java.util.UUID.randomUUID().toString()).toByteArray()
        web.setBackgroundColor(0)
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = r.isForMainFrame
            override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse? {
                if (r.isForMainFrame && r.url.toString() == APPLE_PAGE)
                    return WebResourceResponse("text/html", "UTF-8", 200, "OK",
                        mapOf("Cache-Control" to "no-store"), html.inputStream())
                if (r.isForMainFrame || r.url.scheme != "https")
                    return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), null)
                return null
            }
            override fun onPageFinished(v: WebView, url: String) {
                if (closed || channel != null) return
                if (url != APPLE_PAGE || v.url != APPLE_PAGE) return fail()
                val ports = v.createWebMessageChannel()
                channel = ports[0]
                ports[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
                    override fun onMessage(port: WebMessagePort, msg: WebMessage) {
                        if (port === channel) event(msg.data.orEmpty())
                    }
                })
                v.postWebMessage(WebMessage(developer, arrayOf(ports[1])), APPLE_ORIGIN.toUri())
            }
            override fun onReceivedError(v: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) fail()
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage) = true
            override fun onPermissionRequest(request: PermissionRequest) {
                if (!closed && web.url == APPLE_PAGE &&
                    allowedMediaRequest(request.origin.toString(), request.resources.toList()))
                    request.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID))
                else request.deny()
            }
            override fun onCreateWindow(v: WebView, dialog: Boolean, gesture: Boolean, reply: Message): Boolean {
                if (closed || !gesture || !configured || popup != null || login.isCompleted || v.url != APPLE_PAGE)
                    return false
                val transport = reply.obj as? WebView.WebViewTransport ?: return false
                val child = WebView(host)
                child.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                }
                val window = Dialog(host)
                child.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, r: WebResourceRequest) =
                        r.isForMainFrame && !trustedAppleUrl(r.url.toString())
                    override fun onPageStarted(view: WebView, url: String, icon: android.graphics.Bitmap?) {
                        if (url != "about:blank" && !trustedAppleUrl(url)) {
                            view.stopLoading()
                            window.cancel()
                        } else window.setTitle(url.toUri().host.orEmpty())
                    }
                }
                child.webChromeClient = object : WebChromeClient() {
                    override fun onCloseWindow(windowView: WebView) { window.dismiss() }
                    override fun onConsoleMessage(message: ConsoleMessage) = true
                }
                window.setContentView(child)
                window.setOnCancelListener { if (!login.isCompleted) fail() }
                window.setOnDismissListener {
                    popup = null
                    (child.parent as? ViewGroup)?.removeView(child)
                    child.destroy()
                }
                popup = window
                window.show()
                window.window?.setLayout(-1, -1)
                transport.webView = child
                reply.sendToTarget()
                return true
            }
        }
        root.addView(web, -1, -1)
        web.loadUrl(APPLE_PAGE)
        return withTimeout(180_000) { login.await() }
    }

    private fun send(op: String, value: String = "") {
        check(!closed && web.url == APPLE_PAGE && configured)
        val msg = JSONObject().put("op", op).put("value", value).put("seq", generation)
        requireNotNull(channel).postMessage(WebMessage(msg.toString()))
    }
    override fun start(catalogId: String) {
        generation++
        position = 0
        playing = false
        send("start", catalogId)
    }
    override fun resume() = send("play")
    override fun pause() = send("pause")
    override fun seek(ms: Long) = send("seek", ms.toString())
    fun signOut() {
        if (closed) return
        runCatching { send("logout") }.onFailure { release() }
        if (!closed) android.os.Handler(host.mainLooper).postDelayed({ release() }, 2500)
    }
    override fun release() {
        if (closed) return
        closed = true
        login.cancel()
        popup?.dismiss()
        channel?.close()
        channel = null
        root.removeView(web)
        web.stopLoading()
        web.destroy()
    }
}
