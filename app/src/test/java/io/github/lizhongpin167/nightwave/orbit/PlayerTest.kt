package io.github.lizhongpin167.nightwave.orbit

import org.junit.Test
import org.junit.Assert.*
import com.google.gson.JsonParser
import java.io.IOException
class PlayerTest{
    private fun sample(device:String="p",uri:String="u",playing:Boolean=true)=Now(device,Row("","",uri),playing,500)
    @Test fun uncertainButAlreadyPaused(){
        var calls=0
        val n=safePause("p","u",{sample(playing=calls==0)},{calls++;throw HttpError(502,null)},{},{})
        assertEquals(1,calls);assertFalse(n!!.playing)
    }
    @Test fun retryOnlyOnce(){
        var calls=0
        val log=mutableListOf<String>()
        val n=safePause("p","u",{sample(playing=calls<2)},{if(++calls==1)throw HttpError(502,null)},{},{log.add(it)})
        assertFalse(n!!.playing);assertEquals(2,calls);assertTrue("HTTP 502" in log)
    }
    @Test fun changedTarget(){
        for(b in listOf(sample(device="q"),sample(uri="v"),null)){
            var calls=0
            assertThrows(Moved::class.java){
                safePause("p","u",{if(calls==0) sample() else b},{calls++;throw HttpError(502,null)},{},{})
            }
            assertEquals(1,calls)
        }
    }
    @Test fun noRetryOnUnknownState(){
        var calls=0
        assertThrows(IOException::class.java){
            safePause("p","u",{if(calls==0) sample() else throw IOException()},{calls++;throw HttpError(502,null)},{},{})
        }
        assertEquals(1,calls)
    }
    @Test fun permanentErrors(){
        for(code in listOf(401,403,404,429)){
            var calls=0
            assertThrows(HttpError::class.java){safePause("p","u",{sample()},{calls++;throw HttpError(code,null)},{},{})}
            assertEquals(1,calls)
        }
    }
    @Test fun bounded(){
        var attempts=0
        val n=safePause("p","u",{sample()},{attempts++;throw HttpError(502,null)},{},{})
        assertTrue(n!!.playing);assertEquals(2,attempts)
    }
    @Test fun fullLibrary(){
        val result=collectPages{off->
            val end=minOf(off+50,746)
            Page((off until end).map{Row(it.toString(),"",null)},off,746,end.takeIf{it<746})
        }
        assertEquals(15,result.pages);assertEquals("745",result.rows.last().title)
    }
    @Test fun partialIsNotComplete(){
        for(p in listOf(Page(emptyList(),0,4,null),Page(emptyList(),0,4,0),Page(emptyList(),20,0,null))){
            assertThrows(Incomplete::class.java){collectPages{p}}
        }
    }
    @Test fun accountRefresh(){
        val obj=JsonParser.parseString("""{"access_token":"sample","expires_in":3600}""").asJsonObject
        val g=grant(obj,"old","scopes",0)
        assertEquals("old",g.refresh);assertEquals(3600000L,g.expires);assertEquals("scopes",g.scopes)
        obj.addProperty("refresh_token","renewed")
        assertEquals("renewed",grant(obj,"old").refresh)
    }
    @Test fun artwork(){
        val p=JsonParser.parseString("""{"offset":0,"total":1,"items":[{"item":{"album":{"images":[{"url":"picture"}]},"duration_ms":4300}}]}""").asJsonObject
        val row=parsePage(Library.SAVED,p).rows.single()
        assertEquals("picture",row.image);assertEquals(4300,row.duration)
    }
    @Test fun staleDevicesNeverMatchByName(){
        assertThrows(Offline::class.java){requireTarget("old",listOf(Output("new","same name","Smartphone",true)))}
        assertThrows(Offline::class.java){requireTarget("old",emptyList())}
        requireTarget("old",listOf(Output("old","renamed","Speaker",false)))
    }
    @Test fun delayedPlayIsOnlyAcknowledgedOnCorrectDeviceAndSong(){
        assertFalse(confirmedStart(null,"p","u"))
        assertFalse(confirmedStart(sample(playing=false),"p","u"))
        assertFalse(confirmedStart(sample("other"),"p","u"))
        assertFalse(confirmedStart(sample(uri="other"),"p","u"))
        assertTrue(confirmedStart(sample(),"p","u"))
    }
}
