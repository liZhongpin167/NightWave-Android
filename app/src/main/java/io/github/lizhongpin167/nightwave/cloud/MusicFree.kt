package io.github.lizhongpin167.nightwave.cloud

import android.content.Context
import android.os.SystemClock
import androidx.javascriptengine.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal class MusicFree(private val context: Context) {
    private val bridge by lazy { context.assets.open("music-bridge.js").bufferedReader().use { it.readText() } }
    private val slots = Semaphore(3)
    private var sandbox: JavaScriptSandbox? = null
    private var users = 0

    @Synchronized private fun acquire(): JavaScriptSandbox {
        require(JavaScriptSandbox.isSupported()) { "当前系统不支持 JS 隔离，请更新 Android System WebView" }
        val js = sandbox ?: JavaScriptSandbox.createConnectedInstanceAsync(context).get(8,TimeUnit.SECONDS)
        if (!js.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_TERMINATION) ||
            !js.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
            js.close()
            error("沙箱不支持资源限制")
        }
        sandbox=js
        users++
        return js
    }

    @Synchronized private fun release() {
        if (--users == 0) {
            sandbox?.close()
            sandbox=null
        }
    }

    suspend fun invoke(code:String, hosts:Set<String>, method:String, vararg args:Any): JSONObject =
        withContext(Dispatchers.IO) {
            slots.withPermit {
                val js=acquire()
                try {
                    val params=IsolateStartupParameters().apply {
                        if (js.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_ISOLATE_MAX_HEAP_SIZE)) {
                            setMaxHeapSizeBytes(32L*1024*1024)
                        } else error("当前 WebView 不支持沙箱内存限制")
                        if (js.isFeatureSupported(JavaScriptSandbox.JS_FEATURE_EVALUATE_WITHOUT_TRANSACTION_LIMIT)) {
                            setMaxEvaluationReturnSizeBytes(512*1024)
                        } else error("请更新 Android System WebView 以支持插件结果大小限制")
                    }
                    js.createIsolate(params).use { isolate ->
                        fun eval(script:String)=isolate.evaluateJavaScriptAsync(script).get(3,TimeUnit.SECONDS)
                        eval(bridge)
                        eval("(function(module,exports,require){\n"+code+"\n})(module,exports,require);void 0")
                        eval("invoke("+JSONObject.quote(method)+","+JSONArray(args.toList())+");void 0")
                        val deadline=SystemClock.elapsedRealtime()+16000
                        var requests=0
                        var failed=false
                        var reason=""
                        while(true) {
                            ensureActive()
                            check(SystemClock.elapsedRealtime()<deadline)
                            val job=JSONObject(eval("poll()"))
                            if(job.has("done")) {
                                if(failed && (job.isNull("done") || job.optJSONObject("done")?.optJSONArray("data")?.length()==0))
                                    throw IllegalStateException(reason.ifEmpty { "网络访问失败" })
                                return@withPermit job
                            }
                            check(!job.has("failed"))
                            if(!job.has("id")) { delay(12); continue }
                            check(method!="info" && ++requests<=10)
                            val reply=try { CloudHttp.exchange(job,hosts) } catch(e:Exception) {
                                failed=true
                                if(e.message=="音源搜索接口格式已变化") reason=e.message.orEmpty()
                                JSONObject().put("error","request failed")
                            }
                            eval("respond("+job.getInt("id")+","+reply+");void 0")
                        }
                        @Suppress("UNREACHABLE_CODE")
                        error("插件执行中断")
                    }
                } finally { release() }
            }
        }
}
