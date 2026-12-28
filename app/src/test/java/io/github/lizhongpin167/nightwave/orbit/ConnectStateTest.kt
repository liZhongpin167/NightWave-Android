package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class ConnectStateTest {
    private val uri="spotify:track:"+"A".repeat(22)
    private val output=Output("phone","Phone","smartphone",true)
    private fun json(text:String)=JsonParser.parseString(text).asJsonObject
    private fun state(volume:Int=40, capability:Boolean=true, privacy:Boolean=false) = parseConnect(listOf(output),
        json("""{"device":{"id":"phone","is_active":true,"is_restricted":false,"is_private_session":$privacy,
            "volume_percent":$volume,"supports_volume":$capability},"context":{"uri":"spotify:collection:tracks"},
            "item":{"uri":"$uri","name":"A"}}"""))

    @Test fun verifiedRendererCanBeMissingFromDeviceListing() {
        val data = json("""{"device":{"id":"desk","name":"Studio","is_active":true,
            "is_restricted":false,"is_private_session":false},"item":{"uri":"$uri","name":"A"}}""")
        val info = parseConnect(listOf(output),data)
        assertEquals("desk", info.active?.id)
        assertEquals(2, info.devices.size)
        assertEquals(2, parseConnect(info.devices,data).devices.size)
        for (key in listOf("is_private_session","is_restricted")) {
            data.obj("device")!!.addProperty(key,true)
            assertNull(parseConnect(emptyList(),data).active)
            data.obj("device")!!.addProperty(key,false)
        }
        data.obj("device")!!.remove("id")
        assertNull(parseConnect(listOf(output),data).active)
    }

    @Test fun preservesDuplicatesAndEpisodes() {
        val track="""{"name":"A","uri":"$uri","type":"track"}"""
        val q=json("""{"currently_playing":$track,"queue":[$track,$track,null,{"type":"episode","name":"Talk"}]}""")
        val rows=connectQueue(state().current!!,q)
        assertEquals(listOf("A","A","Talk"),rows.map{it.title})
        assertEquals("spotify:collection:tracks",state().context)
    }

    @Test fun staleQueueOrPrivateDeviceIsNotExposed() {
        assertNull(state(privacy=true).current)
        val data=json("""{"currently_playing":{"uri":"new"},"queue":[]}""")
        assertTrue(runCatching {connectQueue(state().current!!,data)}.exceptionOrNull() is Moved)
    }

    @Test fun noVolumeWriteAfterHandoffOrExternalAdjustment() {
        val before=state()
        for (changed in listOf(state(50),state(capability=false),state(-1),state(privacy=true),
            before.copy(current=before.current!!.copy(phone="computer")))){
            val error=runCatching {connectWrite(before,changed,ConnectWrite.Volume(41))}.exceptionOrNull()
            assertTrue(error is Moved)
        }
        assertEquals("PUT" to "/me/player/volume?device_id=phone&volume_percent=41",
            connectWrite(before,before,ConnectWrite.Volume(41)))
        assertTrue(runCatching {connectWrite(before,before,ConnectWrite.Volume(101))}.isFailure)
    }

    @Test fun addBindsTrackToLiveRenderer() {
        val before=state()
        val add=ConnectWrite.Add(uri)
        val (method,path)=connectWrite(before,before,add)
        assertEquals("POST",method)
        assertTrue(path.startsWith("/me/player/queue?device_id=phone&uri=spotify%3Atrack%3A"))
        assertTrue(runCatching {connectWrite(before,before,ConnectWrite.Add("invalid"))}.isFailure)
        assertTrue(runCatching {connectWrite(before,before.copy(current=null),add)}.exceptionOrNull() is Moved)
    }
}
