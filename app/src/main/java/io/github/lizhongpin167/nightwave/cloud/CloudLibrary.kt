package io.github.lizhongpin167.nightwave.cloud

import androidx.core.content.edit
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import io.github.lizhongpin167.nightwave.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

val Track.cloud get() = sourceId.startsWith("js:")
val qualities = linkedMapOf("auto" to "自动","low" to "低","standard" to "标准","high" to "高品质","super" to "无损")

data class Plugin(val name:String, val version:String, val code:String, val url:String,
                  val hosts:Set<String>, val lyrics:Boolean, val enabled:Boolean=true) {
    val id = "js:"+trackId("provider",url.ifBlank { name })
    fun encode() = JSONObject().put("name",name).put("version",version).put("code",code)
        .put("url",url).put("hosts",JSONArray(hosts.toList())).put("lyrics",lyrics).put("enabled",enabled).toString()
    companion object {
        fun decode(data:String) = JSONObject(data).run {
            val list=getJSONArray("hosts")
            Plugin(getString("name"),getString("version"),getString("code"),getString("url"),
                (0 until list.length()).map { list.getString(it) }.toSet(),getBoolean("lyrics"),getBoolean("enabled"))
        }
    }
}

fun readScript(input:InputStream) = input.use {
    val bytes=ByteArray(524289)
    var n=0
    while(n<bytes.size) {
        val count=it.read(bytes,n,bytes.size-n)
        if(count<0) break
        n+=count
    }
    require(n<bytes.size) { "插件不能超过 512 KiB" }
    String(bytes,0,n,Charsets.UTF_8)
}

fun subscription(text:String):List<String> {
    val items=if(text.trimStart().startsWith("[")) JSONArray(text) else JSONObject(text).getJSONArray("plugins")
    require(items.length() in 1..100)
    return (0 until items.length()).map { i ->
        val entry=items.get(i)
        val url=if(entry is JSONObject) entry.optString("url").ifBlank { entry.getString("srcUrl") } else entry.toString()
        CloudHttp.checkUrl(url.toHttpUrl(),null)
        url
    }.distinct()
}

data class SearchPage(val songs:List<Track>,val end:Boolean)

interface MusicProvider {
    suspend fun search(query:String,page:Int):SearchPage
    suspend fun resolve(track:Track,quality:String):String
    suspend fun lyrics(track:Track):String
}

class CloudLibrary(private val context:Context) {
    val prefs=context.getSharedPreferences("cloud_settings",Context.MODE_PRIVATE)
    private val store=context.getSharedPreferences("music_plugins",Context.MODE_PRIVATE)
    private val js=MusicFree(context)
    val plugins=MutableStateFlow(store.all.values.map { Plugin.decode(it as String) })
    val updates=MutableStateFlow(prefs.getStringSet("changed",emptySet()).orEmpty().toSet())
    val feeds=MutableStateFlow(prefs.getStringSet("subscriptions",emptySet()).orEmpty().toSet())

    @Synchronized fun save(plugin:Plugin, remove:Boolean=false) {
        val remaining=plugins.value.filterNot { it.id==plugin.id }
        if(remove) store.edit { remove(plugin.id) }
        else {
            require(remaining.size<20) { "最多安装 20 个插件" }
            store.edit { putString(plugin.id,plugin.encode()) }
        }
        plugins.value=if(remove) remaining else (remaining+plugin).sortedBy { it.name }
        updates.value=updates.value-plugin.id
        prefs.edit { putStringSet("changed",updates.value) }
    }

    fun feed(url:String,remove:Boolean=false) {
        feeds.value=if(remove) feeds.value-url else feeds.value+url
        prefs.edit { putStringSet("subscriptions",feeds.value) }
    }

    suspend fun checkUpdates(force:Boolean=false)=withContext(Dispatchers.IO) {
        val now=System.currentTimeMillis()
        if(!force && now-prefs.getLong("checked",0)<86400000) return@withContext
        val changed=mutableSetOf<String>()
        var failures=0
        plugins.value.filter { it.enabled && it.url.isNotBlank() }.forEach { p ->
            try { if(CloudHttp.fetch(p.url)!=p.code) changed+=p.id } catch(e:Exception){ failures++ }
        }
        updates.value=changed
        if(failures==0) prefs.edit { putLong("checked",now).putStringSet("changed",changed) }
        if(force) require(failures==0) { "有 "+failures+" 个更新地址访问失败" }
    }

    suspend fun inspect(code:String,url:String):Plugin {
        val meta=js.invoke(code,emptySet(),"info").getJSONObject("done")
        val hosts=Regex("""https://([a-zA-Z0-9.-]+)""").findAll(code).map { it.groupValues[1].lowercase() }
            .filter { '.' in it }.take(24).toSet()
        val name=meta.getString("name").trim()
        require(name.length in 1..64)
        return Plugin(name,meta.optString("version","未知").take(32),code,url,hosts,meta.optBoolean("lyrics"))
    }

    fun enabled(id:String)=plugins.value.firstOrNull { it.id==id && it.enabled }
    fun serverBitrate():Int {
        val cm=context.getSystemService(ConnectivityManager::class.java)
        val caps=cm.getNetworkCapabilities(cm.activeNetwork)
        val wifi=caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true ||
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)==true ||
            (caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)==true && !cm.isActiveNetworkMetered)
        return prefs.getInt(if(wifi)"server_wifi" else "server_mobile",0)
            .takeIf { it in setOf(64,128,192,320) } ?: 0
    }

    fun quality():String {
        val cm=context.getSystemService(ConnectivityManager::class.java)
        val wifi=cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)==true
        return if(wifi) prefs.getString("wifi","auto")!! else prefs.getString("mobile","standard")!!
    }

    fun provider(p:Plugin):MusicProvider = object:MusicProvider {
        suspend fun call(method:String,vararg args:Any):JSONObject {
            check(enabled(p.id)==p)
            return js.invoke(p.code,p.hosts,method,*args).also { check(enabled(p.id)==p) }
        }
        fun item(track:Track)=JSONObject(track.path)
        override suspend fun search(query:String,page:Int):SearchPage {
            val result=call("search",query,page,"music").getJSONObject("done")
            val rows=result.getJSONArray("data")
            val tracks=(0 until minOf(rows.length(),50)).mapNotNull { i ->
                val row=rows.optJSONObject(i) ?: return@mapNotNull null
                val id=row.optString("id")
                val title=row.optString("title")
                if(id.isBlank() || title.isBlank() || row.toString().length>16384) return@mapNotNull null
                // Only plugin-owned fields go back into the sandbox. Never pass a Room entity.
                Track(trackId(p.id,id),p.id,id,row.toString(),title.take(200),
                    row.optString("artist").take(200),row.optString("album").take(200),
                    row.optLong("duration").coerceIn(0,86400)*1000,metadataKey=p.name)
            }.distinctBy { it.id }
            return SearchPage(tracks,tracks.isEmpty() || result.optBoolean("isEnd"))
        }
        override suspend fun resolve(track:Track,quality:String):String {
            val row=item(track)
            val chosen=if(quality=="auto") listOf("super","high","standard","low").firstOrNull {
                row.optJSONObject("qualities")?.has(it)==true
            } ?: "standard" else quality
            val url=call("getMediaSource",row,chosen).getJSONObject("done").getString("url")
            CloudHttp.checkUrl(url.toHttpUrl(),p.hosts)
            return url
        }
        override suspend fun lyrics(track:Track):String {
            if(!p.lyrics) return ""
            return call("getLyric",item(track)).optJSONObject("done")?.optString("rawLrc").orEmpty().take(100000)
        }
    }
}
