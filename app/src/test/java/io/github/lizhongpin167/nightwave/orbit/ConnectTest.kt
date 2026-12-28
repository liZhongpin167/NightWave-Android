package io.github.lizhongpin167.nightwave.orbit

import org.junit.Test
import org.junit.Assert.*
import com.google.gson.JsonParser

class ConnectTest{
    @Test fun restrictedOrPrivate(){
        val data=JsonParser.parseString("""{"devices":[
            {"name":"NightWave","id":"same","is_restricted":true},
            {"name":"NightWave","id":"valid","is_restricted":false},
            {"id":"USB","is_restricted":false,"is_private_session":true},
            {"id":null,"is_restricted":false},
            {"id":"another","is_restricted":false,"type":"Speaker"}
        ]}""").asJsonObject
        assertEquals(listOf("valid","another"),outputs(data).map{it.id})
    }
    @Test fun oneTargetAndPreserve(){
        val body=JsonParser.parseString(transferBody("one")).asJsonObject
        assertFalse(body.get("play").asBoolean)
        assertEquals(1,body.getAsJsonArray("device_ids").size())
        assertEquals("one",body.getAsJsonArray("device_ids")[0].asString)
        assertTrue(runCatching{transferBody("")}.isFailure)
    }
    private fun live(id:String, playing:Boolean) = JsonParser.parseString("""
        {"device":{"id":"$id","name":"test","is_active":true,"is_restricted":false,"is_private_session":false},
         "is_playing":$playing,"item":{"name":"song","uri":"spotify:track:1234567890123456789012","artists":[]}}
    """).asJsonObject

    @Test fun transferIsSentOnceInEitherDirectionAndReusesConfirmation(){
        for (playing in listOf(true,false)) for ((from,to) in listOf("phone" to "pad","pad" to "phone")) {
            val original=live(from,playing)
            val confirmed=live(to,playing)
            val replies=listOf(original,original,confirmed).iterator()
            var sends=0
            val data=transferAndConfirm(now(original)!!,to,{replies.next()},{
                sends++
                assertEquals(transferBody(to),it)
                throw java.net.SocketTimeoutException()
            },{})
            assertSame(confirmed,data)
            assertEquals(1,sends)
        }
    }

    @Test fun changedSourceOrPausedBeforeRequestStopsTransfer(){
        val old=now(live("phone",true))!!
        for (changed in listOf(live("other",true), live("phone",false))) {
            val failure=runCatching{transferAndConfirm(old,"pad",{changed},{fail("unexpected write")},{})}
            assertTrue(failure.exceptionOrNull() is Moved)
        }
    }

    @Test fun validateHandoff(){
        val old=Now("first",Row("","","a"),false,12100)
        val next=old.copy(phone="second")
        assertTrue(samePlayback(old,next,"second"))
        assertFalse(samePlayback(old,next.copy(playing=true),"second"))
        assertFalse(samePlayback(old,old,"second"))
        assertFalse(samePlayback(old,next.copy(row=Row("","","b")),"second"))
        assertFalse(samePlayback(old,null,"second"))
    }
}
