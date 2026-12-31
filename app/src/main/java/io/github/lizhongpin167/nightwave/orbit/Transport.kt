package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.JsonObject
import java.io.IOException

data class Now(val phone:String,val row:Row,val playing:Boolean,val pos:Int,val original:String?=null,val shuffle:Boolean=false,val repeat:String="off",val context:String?=null) {
    fun matches(id:String,uri:String)=phone==id && (row.uri==uri || original==uri)
}
fun now(j:JsonObject):Now? {
    val item=j.obj("item")?:return null
    val d=j.obj("device")?.str("id")?:return null
    val row=parsePage(Library.SAVED,JsonObject().apply{
        addProperty("offset",0);addProperty("total",1)
        add("items",com.google.gson.JsonArray().apply{add(j)})
    }).rows.single()
    return Now(d,row,j.str("is_playing")=="true",j.str("progress_ms")?.toIntOrNull()?:0,item.obj("linked_from")?.str("uri"),
        j.str("shuffle_state")=="true",j.str("repeat_state")?:"off",j.obj("context")?.str("uri")?.takeIf{it.isNotBlank()})
}
// Android may request pause just before the next SDK state starts playing.
// Only honor that race on the same renderer and track, once per request.
internal class PendingLocalPause {
    private var pending:Now?=null
    private var until=0L
    fun clear(){pending=null}
    fun arm(now:Now,time:Long){pending=now;until=time+2000}
    fun take(now:Now?,time:Long):Boolean{
        val target=pending?:return false
        val uri=target.row.uri
        if(time>until || uri==null || now?.matches(target.phone,uri)!=true){
            clear()
            return false
        }
        if(!now.playing)return false
        clear()
        return true
    }
}

class Moved:IOException()
class Offline:IOException()
internal fun requireTarget(id:String,available:List<Output>){
    if(available.none{it.id==id}) throw Offline()
}
fun confirmedStart(n:Now?,id:String,uri:String?)=
    n!=null && n.playing && uri!=null && n.matches(id,uri)

fun retryable(e:Exception)=when(e){
    is HttpError->e.status in 500..504
    else->e is IOException && e !is Expired && e !is Moved && e !is Offline
}
// First confirm target even for the original command. A 5xx is not evidence
// that the device ignored it. Retry at most once, only on a fresh positive match.
fun safePause(id:String,uri:String,read:()->Now?,pause:()->Unit,delay:()->Unit,log:(String)->Unit):Now? {
    fun checkTarget():Now {
        val n=read()
        if(n==null || !n.matches(id,uri)){log("目标变化，停止");throw Moved()}
        return n
    }
    var state=checkTarget()
    if(!state.playing){log("已暂停");return state}
    for(i in 0..1){
        var uncertain=false
        try{pause();log(if(i==0)"已送达" else "重试已送达")}
        catch(e:Exception){
            log(reason(e))
            if(!retryable(e))throw e
            uncertain=true
        }
        delay()
        state=checkTarget()
        if(!state.playing){log("已核实暂停");return state}
        if(i==1)break
        delay()
        state=checkTarget()
        if(!state.playing){log("已核实暂停");return state}
        if(!uncertain)break
        log("同机同曲仍播放，重试一次")
    }
    log("仍在播放")
    return state
}
internal const val WINDOW_SIZE = 50

// The renderer gets a bounded copy. Never resolve the starting entry by URI.
internal fun playWindow(order: List<String>, start: Int, loop: Boolean = false): List<String> {
    if (start !in order.indices) return emptyList()
    val count = minOf(WINDOW_SIZE, if (loop) order.size else order.size - start)
    return List(count) { offset -> order[(start + offset) % order.size] }
}

class Transport(private val api:Session, val id:String, private val internalPlayer:Boolean=false,
                private val preview:Boolean=false, private val engineName:String=ENGINE_NAME) {
    private val target=form("device_id" to id)
    internal var lastRead: JsonObject? = null
        private set

    fun read() = now(api.call("/me/player").also { lastRead = it })
    internal fun command(op:String,uri:String?=null,ms:Int=0,queue:List<String> = emptyList(),guard:String?=null,source:SourceStart?=null,
                         beforeWrite: (() -> Unit)? = null, trace:(String,String)->Unit):Now? {
        fun send(action:String,body:String?=null) {
            // Recheck the live device and restrictions before every write, including a pause retry.
            if (preview && (!api.auth.web || action != op || lastRead?.let { remoteAllowed(it,id,op) } != true))
                throw Moved()
            val extra=if(action=="seek")"&position_ms="+ms.coerceAtLeast(0) else ""
            beforeWrite?.invoke()
            api.call("/me/player/$action?$target$extra",if(action=="previous"||action=="next")"POST" else "PUT",body)
        }
        fun snapshot():Now? {
            try {
                val n=read()
                trace("进度",when{
                    n==null->"无活动曲目"
                    n.phone!=id->"其他设备"
                    else->(if(n.playing)"播放 " else "暂停 ")+n.pos+" ms"
                })
                return n
            }catch(e:Exception){trace("进度",reason(e));throw e}
        }
        if (preview && op == "start") throw Moved()
        if(op=="pause") return safePause(id,requireNotNull(uri),::snapshot,{send("pause")},{Thread.sleep(720)}){trace("暂停",it)}
        if(op!="start"){
            val before=snapshot()
            if(before==null || uri==null || !before.matches(id,uri)) throw Moved()
            if (preview && op == "play" && before.playing) return before
        }
        var sameItem = false
        val body=if(op=="start"){
            // The Connect device list expires while Spotify is idle. Never guess by name.
            val devices=api.call("/me/player/devices")
            if(internalPlayer){
                if(!verifiedEngine(devices,id,engineName))throw Offline()
            }else requireTarget(id, outputs(devices))

            if(source!=null) {
                require(queue.isEmpty() && source.track==uri)
                if(source.uri.kind()=="playlist") {
                    val list=source.uri.substringAfterLast(':')
                    source.verify(api.call("/playlists/$list/items?limit=1&offset="+source.position))
                }
            }
            if (guard != null) {
                val current = read() ?: throw Moved()
                if (!current.matches(id, guard) || !internalPlayer &&
                    lastRead?.let { remoteAllowed(it, id, "play") } != true) throw Moved()
                sameItem = uri != null && current.matches(id, uri)
            }
            source?.body() ?: run {
                require(queue.isNotEmpty() && queue.first()==uri && queue.size<=WINDOW_SIZE && queue.all{it.kind()=="track"})
                JsonObject().apply{add("uris",com.google.gson.JsonArray().apply{queue.forEach{add(it)}})}.toString()
            }
        }else null
        val stage=when(op){"next"->"下一首";"previous"->"上一首";"seek"->"定位";else->"播放"}
        try{send(if(op=="start")"play" else op,body);trace(stage,"已送达")}
        catch(e:Exception){
            trace(stage,reason(e))
            if (sameItem) throw e // The old occurrence cannot verify an ambiguous write.
            if(e is HttpError && e.status==404){
                // A delayed play can still take effect. Reconcile, don't send it twice.
                Thread.sleep(1100)
                val current=runCatching{snapshot()}.getOrNull()
                if(op=="start" && startMatches(current,id,uri,source)){
                    trace(stage,"404 后已核实播放")
                    return current
                }
                throw Offline()
            }
            if(!retryable(e))throw e
        }
        var n:Now?=null
        repeat(3){
            Thread.sleep(620)
            n=snapshot()
            val s=n
            if(s!=null && s.phone==id && uri!=null && when(op){
                "start"->startMatches(s,id,uri,source)
                "previous"->!s.matches(id,uri)||s.pos<2500
                "next"->!s.matches(id,uri)
                "seek"->s.matches(id,uri) && kotlin.math.abs(s.pos-ms)<3500
                else->s.matches(id,uri)&&s.playing
            }){trace(stage,"状态已核实");return s}
        }
        trace(stage,"未确认，不重发")
        return n
    }
}
