package io.github.lizhongpin167.nightwave.orbit

import io.github.lizhongpin167.nightwave.ui.androidLabel

import androidx.core.net.toUri
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.*
import android.widget.FrameLayout
import com.google.gson.JsonObject
import java.util.UUID
import java.util.concurrent.Executors

const val ENGINE_NAME="NightWave"
internal fun playerName(value: String): String? = value.trim().takeIf { name ->
    name.isNotEmpty() && name.length <= 32 && name.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }
}
private const val ORIGIN="https://appassets.androidplatform.net"
private const val INDEX="$ORIGIN/orbit/index.html"

internal fun mediaSite(origin:String,resources:Array<String>):String? {
    if(resources.singleOrNull()!=PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)return null
    return listOf("sdk.scdn.co","open.spotify.com","appassets.androidplatform.net").firstOrNull {
        origin.removeSuffix("/") in setOf("https://$it","https://$it:443")
    }
}

internal fun temporaryReadFailure(e: Throwable?) = e is java.net.SocketTimeoutException ||
    e is java.net.SocketException || e is java.net.UnknownHostException || e is java.io.EOFException

enum class Match { EXACT, WRONG_NAME, MISSING }

// A late device registration and a dropped read share one bounded retry budget.
// Session.call already retries 502..504; never loop on authorization or malformed data.
internal fun verificationDelay(index: Int, result: Result<Match>): Long? {
    if (index !in 0..2) return null
    val failure = result.exceptionOrNull()
    if (failure is HttpError) {
        if (failure.status != 429 || failure.quota || index != 0) return null
        val seconds = failure.retry ?: 30
        return if (seconds in 1..60) seconds * 1000L else null
    }
    if (result.getOrNull() != Match.MISSING && !temporaryReadFailure(failure)) return null
    return 1500L shl index
}

fun checkDevice(list:JsonObject,id:String,expected:String=ENGINE_NAME):Match {
    if(id.isBlank())return Match.MISSING
    val obj=list.getAsJsonArray("devices")?.firstOrNull{
        it.isJsonObject && it.asJsonObject.str("id")==id
    }?.asJsonObject ?: return Match.MISSING
    return if(obj.str("name")==expected) Match.EXACT else Match.WRONG_NAME
}
fun isDeviceId(value:String)=value.matches(Regex("[A-Za-z0-9._~-]{1,256}"))
fun verifiedEngine(list:JsonObject,id:String,expected:String=ENGINE_NAME)=isDeviceId(id) && checkDevice(list,id,expected)==Match.EXACT &&
    list.getAsJsonArray("devices").singleOrNull{it.isJsonObject && it.asJsonObject.str("id")==id}
        ?.asJsonObject?.str("is_restricted")=="false"

fun localState(id:String,payload:String):Now?=runCatching{
    val j=com.google.gson.JsonParser.parseString(payload).asJsonObject
    val track=Regex("spotify:track:[a-zA-Z0-9]{22}")
    val uri=requireNotNull(j.str("uri")?.takeIf(track::matches))
    val duration=j.get("duration").asInt.also{require(it>0)}
    val row=Row(j.str("title").orEmpty(), j.str("artist").orEmpty(),uri,
        j.str("image")?.takeIf{it.startsWith("https://i.scdn.co/")},duration,j.str("album"),albumUri=j.str("albumUri"))
    val paused=requireNotNull(j.str("paused")?.toBooleanStrictOrNull())
    Now(id,row,!paused && j.str("loading")!="true",j.get("position").asInt.coerceIn(0,duration),
        j.str("original")?.takeIf(track::matches),j.str("shuffle")=="true",
        when(j.str("repeat")) { "1"->"context";"2"->"track";else->"off" },j.str("context")?.takeIf{it.isNotBlank()})
}.getOrNull()

internal class WebProbe(private val controller:OrbitController, private val host:FrameLayout,
               private val session:Session, private val route:(String?)->Unit,
               private val onState:(Now?,Boolean)->Unit, private val status:(String)->Unit) {
    private val activity=controller.activity
    private var registeredName=controller.deviceName
    private var renameSeq=0L
    private var renameResult: ((Boolean)->Unit)?=null
    private val nameTimeout=Runnable { finishName(null) }

    private fun finishName(name:String?) {
        val answer=renameResult ?: return
        handler.removeCallbacks(nameTimeout)
        renameResult=null
        if (name!=null) registeredName=name
        answer(name!=null)
    }

    fun rename(name:String, answer:(Boolean)->Unit) {
        val port=channel
        if (!active || device==null || port==null || renameResult!=null) { answer(false); return }
        renameResult = { accepted -> answer(accepted && registeredName==name) }
        handler.postDelayed(nameTimeout, 10000)
        runCatching { port.postMessage(WebMessage("cmd:rename:"+ (++renameSeq)+":"+name)) }.onFailure { finishName(null) }
    }
    private val handler=Handler(Looper.getMainLooper())
    private val io=Executors.newSingleThreadExecutor()
    private var channel:WebMessagePort?=null
    private var device:String?=null
    private var view:WebView?=null
    private var active=true
    private var attempt=0
    var verificationIssue: String? = null
        private set
    private var permission:PermissionRequest?=null
    private var prompt:AlertDialog?=null
    private var failed=false
    // SDK startup can report authentication_error before completing its own retry.
    private val authTimeout=Runnable{if(active && permission==null && !failed)error("W3 · SDK 授权失败")}
    private val timeout=Runnable{
        if(device==null && !failed) status("W8 · 未收到 ready，可停止后重试")
    }
    private fun error(msg:String) {
        if(!active)return
        route(null)
        failed=true
        verificationIssue=null
        device=null
        attempt++
        handler.removeCallbacks(timeout)
        status(msg)
    }

    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    fun start(){
        check(session.auth.streaming)
        val v=WebView(activity)
        view=v
        v.settings.apply{
            javaScriptEnabled=true
            mediaPlaybackRequiresUserGesture=false
            domStorageEnabled=true
            allowFileAccess=false
            allowContentAccess=false
            mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically=false
            setSupportMultipleWindows(false)
        }
        fun asset(file:String)=activity.assets.open("orbit/"+file).bufferedReader().use{it.readText()}
        val html=asset("probe.html").replace("ORBITNONCE",UUID.randomUUID().toString())
            .replace("/*ORBITSDK*/",asset("player.js")).toByteArray()
        v.webViewClient=object:WebViewClient(){
            override fun shouldInterceptRequest(web:WebView,request:WebResourceRequest):WebResourceResponse? {
                if(request.url.toString()==INDEX && request.isForMainFrame)
                    return WebResourceResponse("text/html","UTF-8",200,"OK",
                        mapOf("Cache-Control" to "no-store","X-Content-Type-Options" to "nosniff"),
                        html.inputStream())
                if(request.url.host=="appassets.androidplatform.net" || request.isForMainFrame)
                    return WebResourceResponse("text/plain","UTF-8",403,"Forbidden",emptyMap(),null)
                return null
            }
            override fun onReceivedError(v:WebView,r:WebResourceRequest,e:WebResourceError) {
                if(!active)return
                if(r.isForMainFrame)error("W0 · 本地页面错误 "+e.errorCode)
                // player.js handles script load errors. A failed subresource is not a disconnect.
            }
            override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest)=r.isForMainFrame
            override fun onRenderProcessGone(v:WebView,d:RenderProcessGoneDetail):Boolean {
                error("W9 · 网页进程已停止");close();return true
            }
            override fun onPageFinished(v:WebView,url:String){
                if(!active || channel!=null)return
                if(url!=INDEX || v.url!=INDEX){error("W0 · 页面来源不一致");return}
                val ports=v.createWebMessageChannel()
                channel=ports[0]
                ports[0].setWebMessageCallback(object:WebMessagePort.WebMessageCallback(){
                    override fun onMessage(port:WebMessagePort,msg:WebMessage){
                        if(active && ports[0]===channel && v.url==INDEX) event(msg.data.orEmpty())
                    }
                })
                v.postWebMessage(WebMessage("orbit:start:"+registeredName,arrayOf(ports[1])),ORIGIN.toUri())
                status("正在连接本地页面…")
            }
        }
        v.webChromeClient=object:WebChromeClient(){
            override fun onConsoleMessage(msg:ConsoleMessage)=true
            override fun onPermissionRequest(p:PermissionRequest){
                val site=mediaSite(p.origin.toString(),p.resources)
                if(!active || site==null || permission!=null || activity.isFinishing || v.url!=INDEX){
                    p.deny();return
                }
                permission=p
                handler.removeCallbacks(timeout)
                handler.removeCallbacks(authTimeout)
                if(site=="sdk.scdn.co" && controller.rememberMedia){
                    stage("media permission remembered")
                    answer(p,true);return
                }
                stage("media permission prompt")
                status("等待确认受保护媒体")
                val dialog=AlertDialog.Builder(activity).setTitle(androidLabel(activity,"允许播放受保护的音乐？"))
                    .setMessage(androidLabel(activity,"Spotify 需要使用受保护媒体标识。授权仅限 $site。"))
                    .setPositiveButton(androidLabel(activity,"仅本次")){_,_->answer(p,true)}
                    .setNegativeButton(androidLabel(activity,"取消")){_,_->answer(p,false)}
                    .setOnCancelListener{answer(p,false)}
                if(site=="sdk.scdn.co")dialog.setNeutralButton(androidLabel(activity,"允许并记住")){_,_->answer(p,true,true)}
                prompt=dialog.show()
            }
            override fun onPermissionRequestCanceled(p:PermissionRequest){
                if(p===permission){
                    permission=null;prompt?.dismiss();prompt=null
                    if(active && device==null)handler.postDelayed(timeout,40000)
                }
            }
        }
        host.addView(v,FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.MATCH_PARENT))
        handler.postDelayed(timeout,40000)
        v.loadUrl(INDEX)
    }
    private fun answer(p:PermissionRequest,allow:Boolean,remember:Boolean=false){
        if(permission!==p)return
        permission=null;prompt=null
        if(!active || !allow || view?.url!=INDEX){
            p.deny()
            if(active)error("未允许受保护媒体，可在管理中重新连接")
            return
        }
        if(remember)controller.setMediaConsent(true)
        if(device==null){
            failed=false
            status("正在连接 Spotify…")
            handler.postDelayed(timeout,40000)
        }
        p.grant(arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID))
    }
    private fun event(message:String){
        if(message.length>16384)return
        val id=message.substringAfter(':',"")
        when(message.substringBefore(':')){
            "changed","sample"->device?.let { target ->
                localState(target,id)?.let{onState(it,message.startsWith("changed:"))}
            }
            "renamed"->if(id.substringBefore(':')==renameSeq.toString())finishName(playerName(id.substringAfter(':',"")))
            "rename_error"->if(id==renameSeq.toString())finishName(null)
            "idle"->onState(null,false)
            "control_error"->status("SDK 控制失败")
            "autoplay_failed"->status("SDK 阻止了自动播放")
            "bound"->status("网页已连接 · 加载官方脚本…")
            "token"->io.execute {
                val result=runCatching{session.refresh().also{check(it.streaming)}}
                handler.post{
                    if(active)result.fold({
                        channel?.postMessage(WebMessage("bearer:"+it.access))
                    },{error("W7 · 续期失败，请检查授权")})
                }
            }
            "connecting"->status("SDK 已加载 · 等待 ready")
            "ready"->{
                if(!isDeviceId(id)){error("W6 · ID 格式异常");return}
                if(device!=id)route(null)
                device=id;failed=false;handler.removeCallbacks(timeout);handler.removeCallbacks(authTimeout)
                verificationIssue=null
                status("正在确认本机播放设备…")
                verify(id,++attempt,0)
            }
            "not_ready"->if(device==null || id.isBlank() || id==device)error("W5 · 设备已离线")
            "script_error"->error("W1 · 官方脚本未加载")
            "initialization_error"->error("W2 · 浏览器媒体初始化失败")
            "authentication_error"->if(permission==null && !failed){
                handler.removeCallbacks(authTimeout)
                handler.postDelayed(authTimeout,if(device==null)35000L else 6500L)
                status("等待 SDK 完成授权…")
            }
            "account_error"->error("W4 · 请检查 Premium 资格")
            "empty_id"->error("W6 · ready 未返回有效 ID")
            "renew_error"->error("W7 · 授权续期失败")
            "connect_failed"->if(permission==null && !failed && device==null)error("W8 · SDK 未连接")
            "playback_error"->status("W9 · SDK 媒体错误")
        }
    }
    private fun verify(id:String,revision:Int,index:Int){
        val expected=registeredName
        io.execute{
            val result=runCatching{
                val list=session.call("/me/player/devices")
                checkDevice(list,id,expected).also { if (it == Match.EXACT && !verifiedEngine(list,id,expected)) throw Offline() }
            }
            handler.post{
                if(!active || revision!=attempt || id!=device)return@post
                val wait = verificationDelay(index, result)
                if (wait != null) {
                    status("正在重新确认本机播放设备…")
                    handler.postDelayed({
                        if (active && revision == attempt && id == device) verify(id,revision,index+1)
                    }, wait)
                    return@post
                }
                verificationIssue = when (result.getOrNull()) {
                    Match.EXACT -> { route(id); null }
                    Match.WRONG_NAME -> "设备名称不符，请重新连接"
                    Match.MISSING -> "暂未找到本机播放设备，请重新连接"
                    null -> when (val cause = result.exceptionOrNull()!!) {
                        is Offline -> "本机设备当前不可用，请重新连接"
                        else -> "暂时无法确认本机设备 · " + reason(cause)
                    }
                }
                status(verificationIssue ?: "本机已连接")
            }
        }
    }
    // A later manual refresh may find a renderer whose initial verification timed out.
    fun confirm(list:JsonObject) {
        val id = device ?: return
        if (!active || failed || !verifiedEngine(list,id,registeredName)) return
        attempt++
        verificationIssue = null
        route(id)
        status("本机已连接")
    }
    fun control(op:String,ms:Int=0){
        if(active && device!=null)channel?.postMessage(WebMessage("cmd:"+if(op=="seek")"seek:"+ms.coerceAtLeast(0) else op))
    }
    fun close(){
        finishName(null)
        if(!active)return
        active=false;device=null;handler.removeCallbacksAndMessages(null)
        permission?.deny();permission=null;prompt?.dismiss();prompt=null
        runCatching{channel?.postMessage(WebMessage("stop"));channel?.close()}
        channel=null
        view?.let{host.removeView(it);it.destroy()}
        view=null
        io.shutdownNow()
    }
}