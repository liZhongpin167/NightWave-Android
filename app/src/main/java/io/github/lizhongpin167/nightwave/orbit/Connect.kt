package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.JsonObject
import com.google.gson.JsonArray

internal data class Output(val id:String,val name:String,val kind:String,val active:Boolean)
internal fun outputs(data:JsonObject):List<Output> =
    data.getAsJsonArray("devices")?.mapNotNull {
        val o=it.takeIf{it.isJsonObject}?.asJsonObject ?: return@mapNotNull null
        val id=o.str("id")?.takeIf(::isDeviceId) ?:return@mapNotNull null
        if(o.str("is_restricted")!="false" || o.str("is_private_session")=="true") return@mapNotNull null
        Output(id,o.str("name")?:"Spotify",o.str("type").orEmpty(),o.str("is_active")=="true")
    }?.distinctBy{it.id}.orEmpty()

internal fun transferBody(id:String)=JsonObject().apply {
    require(isDeviceId(id))
    add("device_ids",JsonArray().apply{add(id)})
    addProperty("play",false)
}.toString()

internal fun samePlayback(old:Now,after:Now?,dest:String):Boolean =
    old.row.uri?.let { after!=null && after.matches(dest,it) && after.playing==old.playing }==true

// Never retry a transfer blindly: an intermediate failure may have switched the device.
internal fun handoff(s:Session, expected:Now, to:String):JsonObject {
    val devices = outputs(s.call("/me/player/devices"))
    requireTarget(to, devices)
    return transferAndConfirm(expected, to, { s.call("/me/player") },
        { body -> s.call("/me/player","PUT",body) }, Thread::sleep)
}

// Return the confirmed snapshot itself. A redundant GET after success could fail
// with 429 or show a different renderer and leave the old queue in the UI.
internal fun transferAndConfirm(
    expected:Now, to:String, read:()->JsonObject, send:(String)->Unit, wait:(Long)->Unit
):JsonObject {
    val state=read()
    val before=now(state) ?: throw Moved()
    if (activeOutput(state)?.id != expected.phone || !samePlayback(expected,before,expected.phone))
        throw Moved()
    if (before.phone==to) return state
    try { send(transferBody(to)) }
    catch(e:Exception) {
        if(e is HttpError && e.status==404) throw Offline()
        if(!retryable(e)) throw e
    }
    var accepted:JsonObject?=null
    repeat(8) { round ->
        wait(if(round==0) 700L else 1450L)
        val snapshot=try { read() } catch(e:Exception) {
            if(!retryable(e)) throw e
            return@repeat
        }
        val after=now(snapshot) ?: return@repeat
        if (after.phone != to && after.phone != before.phone) throw Moved()
        if (activeOutput(snapshot)?.id==to && after.matches(to,before.row.uri ?: throw Moved())) {
            if (samePlayback(before,after,to)) return snapshot
            accepted=snapshot
        } else if (accepted!=null) throw Moved()
    }
    return accepted ?: throw Moved()
}
internal fun stage(message:String){
    if(io.github.lizhongpin167.nightwave.BuildConfig.DEBUG)
        android.util.Log.i("NightOrbit",message)
}
