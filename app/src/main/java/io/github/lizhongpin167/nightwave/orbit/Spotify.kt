package io.github.lizhongpin167.nightwave.orbit

import android.content.Context
import androidx.core.content.edit
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import com.google.gson.JsonObject
import java.io.IOException

// The refresh grant remains in AndroidKeyStore-backed storage. An activity restart
// in the same process need not exchange it again. Never persist access tokens.
internal class WarmAccess {
    private var generation: String? = null
    private var access = ""
    private var expires = 0L

    @Synchronized fun update(key: String?, grant: Grant?) {
        generation = key
        access = grant?.access.orEmpty()
        expires = grant?.expires ?: 0L
    }
    @Synchronized fun restore(key: String?, refresh: String, scopes: String, now: Long): Grant {
        if (key != null && key == generation && expires > now + 90_000L && access.isNotBlank())
            return Grant(access, refresh, scopes, expires)
        return Grant("", refresh, scopes, 0)
    }
}

class Vault(context:Context) {
    private companion object { val warm = WarmAccess() }
    private val appContext = context.applicationContext
    internal val portraitOwner get() = libraryKey?.let { "spotify:$it" }.orEmpty()
    private var bound: String? = null
    internal fun rememberAccess(grant: Grant?) {
        if (bound != null && bound == libraryKey) warm.update(bound, grant)
    }
    private val store=context.getSharedPreferences("nw_spotify_config",Context.MODE_PRIVATE)
    var terms:List<String>
        get()=runCatching { com.google.gson.JsonParser.parseString(store.getString("searchTerms","[]"))
            .asJsonArray.map{it.asString}.take(12) }.getOrDefault(emptyList())
        set(value){store.edit { putString("searchTerms",com.google.gson.JsonArray().apply{ value.forEach{add(it)} }.toString()) }}
    val libraryKey get()=if(has)store.getString("libraryKey","existing") else null
    // Absent means automatic; an empty string means only the permanent favourites tile.
    internal var pins:List<String>?
        get()=store.getString("homePins",null)?.split(',')?.filter(String::isNotBlank)
        set(value){store.edit { putString("homePins",value?.joinToString(",")) }}
    // Only a pointer into the existing shelf, never a copied track or playback token.
    internal var lastLocalTrack: String?
        get() = store.getString("lastLocalTrack", null)
        set(value) { store.edit { putString("lastLocalTrack", value) } }
    private val limits=context.getSharedPreferences("orbit_limits",Context.MODE_PRIVATE)
    internal val cooldown=SpotifyCooldown(
        { key -> limits.getLong(key,0L) },
        { key, until -> limits.edit { putLong(key,until) } }
    )
    internal val cache=ShelfCache(context.noBackupFilesDir, context.cacheDir){libraryKey}
    private val alias="nightwave-spotify-v1"
    val id get()=store.getString("clientId","").orEmpty()
    val has get()=store.contains("sealed")
    internal var enabled: Boolean
        get() = store.getBoolean("enabled",true)
        set(value) { store.edit { putBoolean("enabled",value) } }

    // The stored grant is bound to the client id. Never rewrite one without the other.
    internal fun configureClient(value: String) {
        require(validClientId(value) && !has)
        store.edit { putString("clientId",value) }
    }
    private fun key():SecretKey {
        val ks=KeyStore.getInstance("AndroidKeyStore").apply{load(null)}
        return (ks.getKey(alias,null) as? SecretKey) ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes("GCM").setEncryptionPaddings("NoPadding").build())
            generateKey()
        }
    }
    fun save(id:String,g:Grant,newLogin:Boolean=false) {
        require(g.refresh.isNotBlank())
        if (!newLogin) check(bound!=null && bound==libraryKey)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        cipher.updateAAD(id.toByteArray())
        val data=cipher.iv+cipher.doFinal((g.scopes+"\n"+g.refresh).toByteArray())
        val update=store.edit().putString("clientId",id).putString("sealed",Base64.getEncoder().encodeToString(data))
        val oldPortrait = if (newLogin) portraitOwner else ""
        if(newLogin)update.remove("homePins").remove("lastLocalTrack").remove("searchTerms").putString("libraryKey",java.util.UUID.randomUUID().toString())
        check(update.commit())
        bound = libraryKey
        rememberAccess(g)
        if(newLogin) {
            cache.clear()
            if (oldPortrait.isNotEmpty()) io.github.lizhongpin167.nightwave.data.AccountPhotos.clear(appContext, oldPortrait)
        }
    }
    fun restore():Grant {
        bound = libraryKey
        val bytes=Base64.getDecoder().decode(store.getString("sealed",""))
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,bytes,0,12))
        cipher.updateAAD(id.toByteArray())
        val (scopes,refresh)=String(cipher.doFinal(bytes,12,bytes.size-12)).split('\n',limit=2)
        check(bound != null && bound == libraryKey)
        return warm.restore(bound,refresh,scopes,System.currentTimeMillis())
    }
    fun clear(){
        warm.update(null,null)
        bound=null
        val oldPortrait = portraitOwner
        check(store.edit().remove("enabled").remove("sealed").remove("homePins").remove("lastLocalTrack").remove("searchTerms").remove("libraryKey").commit())
        cache.clear()
        if (oldPortrait.isNotEmpty()) io.github.lizhongpin167.nightwave.data.AccountPhotos.clear(appContext, oldPortrait)
    }
}
class Expired:IOException()
// Use a single retry budget even when different transient errors occur in succession.
internal fun shouldRetryRead(method: String, path: String, retried: Boolean, error: IOException): Boolean {
    if (retried || method != "GET") return false
    if (error is HttpError) return error.status in 502..504
    return path.startsWith("/artists/") && (error is java.net.SocketTimeoutException ||
        error is java.net.SocketException || error is java.io.EOFException)
}

class Session(val id:String,private val vault:Vault,initial:Grant,private val clearOnExpiry:Boolean=true){
    @Volatile var auth=initial
        private set
    @Volatile private var closed=false
    private val gate=Any()
    fun close()=synchronized(gate){closed=true;vault.clear()}
    fun persist()=synchronized(gate){check(!closed);vault.save(id,auth,newLogin=true)}
    // A scope upgrade must not replace the user's library with another account.
    @Synchronized fun upgrade(next: Grant): Boolean {
        require(next.web && next.streaming && next.personal)
        val currentId = call("/me").str("id") ?: throw Incomplete()
        if (request(API+"/me", next.access).str("id") != currentId) return false
        synchronized(gate) {
            check(!closed)
            vault.save(id, next)
            auth = next
        }
        return true
    }
    @Synchronized fun refresh(stale:Grant?=null,force:Boolean=false):Grant {
        check(!closed)
        val current=auth
        if(!force && (stale!=null && stale!==current || stale==null && current.expires>System.currentTimeMillis()+90000))return current
        vault.rememberAccess(null)
        val next=try {renew(id,current)}catch(e:HttpError){
            if(e.status==400){if(clearOnExpiry)close();throw Expired()}
            throw e
        }
        synchronized(gate){
            check(!closed)
            if(current.refresh!=next.refresh || current.scopes!=next.scopes) vault.save(id,next)
            else vault.rememberAccess(next)
            auth=next
        }
        return next
    }
    fun call(path:String,method:String="GET",body:String?=null,contentType:String?=null,
             onConnect:((javax.net.ssl.HttpsURLConnection)->Unit)?=null):JsonObject {
        require(path.startsWith("/") && !path.startsWith("//"))
        vault.cooldown.check(path)
        var g=refresh()
        var tried=false
        var readRetry=false
        while(true) {
            check(!closed)
            vault.cooldown.check(path)
            try{return request(API+path,g.access,body,method,contentType,onConnect)}
            catch(e:IOException){
                when {
                    e is HttpError && e.status==401 && !tried->{g=refresh(g);tried=true}
                    e is HttpError && e.status==429->{vault.cooldown.record(path,e);throw e}
                    shouldRetryRead(method,path,readRetry,e)->{readRetry=true;Thread.sleep(600)}
                    else->throw e
                }
            }
        }
    }
}
internal const val NETWORK_ERROR = "网络异常"
fun reason(e:Throwable):String=when(e){
    is HttpError -> if(e.status != 429) "HTTP "+e.status else {
        val seconds = (e.retry ?: 30).coerceAtLeast(1).toLong()
        val until = java.time.LocalDateTime.now().plusSeconds(seconds+59)
        val wait = if (seconds < 60) "$seconds 秒后" else
            until.format(java.time.format.DateTimeFormatter.ofPattern("M月d日 HH:mm"))+" 后"
        (if(e.quota)"Spotify 接口配额已用尽" else "Spotify 暂时限流")+" · ${wait}可重试"
    }
    is Incomplete->"分页不完整，刷新重试"
    is Expired->"授权已过期，请重新登录"
    is IOException->NETWORK_ERROR
    is java.security.GeneralSecurityException->"本机凭据不可用，请重新登录"
    else->"暂不可用 · "+e.javaClass.simpleName
}
// Explicit endpoint quotas are distinct from the app-wide sliding-window limit.
// Persist deadlines only. Never store URLs, search terms, device or account IDs.
internal class SpotifyCooldown(
    private val read:(String)->Long, private val save:(String,Long)->Unit
) {
    private fun group(path:String):String {
        val parts = path.substringBefore('?').trim('/').split('/')
        return when(parts.first()) {
            "me" -> when(parts.getOrNull(1)) {
                "player" -> when(parts.getOrNull(2)) {
                    "devices" -> "devices"
                    "queue" -> "queue"
                    "recently-played" -> "history"
                    null -> "playback"
                    else -> "controls"
                }
                "top" -> "top"
                "library","tracks","albums","following","playlists" -> "library"
                else -> "profile"
            }
            "albums","playlists","tracks","artists","search" -> parts.first()
            else -> "other"
        }
    }

    @Synchronized fun check(path:String, now:Long=System.currentTimeMillis()) {
        for (key in listOf("all",group(path))) {
            val remaining = read(key) - now
            if (remaining > 0) throw HttpError(429, ((remaining+999)/1000).toInt(), key != "all")
        }
    }

    @Synchronized fun record(path:String, error:HttpError, now:Long=System.currentTimeMillis()) {
        val key = if (error.quota) group(path) else "all"
        val deadline = now + 1000L * (error.retry ?: 30).coerceAtLeast(1)
        if (deadline > read(key)) save(key, deadline)
    }
}
