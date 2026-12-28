package io.github.lizhongpin167.nightwave.orbit

import org.junit.Test
import org.junit.Assert.*
import com.google.gson.JsonParser
import java.net.URLDecoder

class EngineTest {
    @Test fun systemArtworkAndAlbumSurviveLocalPlayback(){
        val payload="""{"uri":"spotify:track:1234567890123456789012","title":"T","album":"Heal EP","paused":false,"position":3,"duration":40,"image":"https://i.scdn.co/image/test"}"""
        val row=requireNotNull(localState("local",payload)).row
        assertEquals("Heal EP",row.album)
        assertEquals("https://i.scdn.co/image/test",row.image)
        assertNull(localState("local",payload.replace("i.scdn.co","other.invalid"))?.row?.image)
    }

    private val held=Now("local",Row("test","artist","track"),false,7503)
    @Test fun pauseArrivingBeforeDelayedSdkPlayIsHonoredOnce(){
        val guard=PendingLocalPause()
        guard.arm(held,5300)
        assertFalse(guard.take(held,5600))
        assertTrue(guard.take(held.copy(playing=true),6100))
        assertFalse(guard.take(held.copy(playing=true),6200))
    }
    @Test fun pauseDoesNotFollowAnotherTrackDeviceOrExplicitResume(){
        val guard=PendingLocalPause()
        val playing=held.copy(playing=true)
        for(other in listOf(playing.copy(phone="other"),playing.copy(row=held.row.copy(uri="new")),null)){
            guard.arm(held,0)
            assertFalse(guard.take(other,100))
            assertFalse(guard.take(playing,400))
        }
        guard.arm(held,0)
        assertFalse(guard.take(playing,2100))
        guard.arm(held,0)
        guard.clear()
        assertFalse(guard.take(playing,300))
    }

    @Test fun catalogUsesRawTracksAndKeepsAvailability(){
        val data=JsonParser.parseString("""{"tracks":{"items":[null,{"name":"Night","artists":[{"name":"Sea"}],"duration_ms":123456,"uri":"spotify:track:1234567890123456789012","album":{"name":"Moon","images":[{"url":"https://i.scdn.co/image/a"}]}},{"name":"Off","is_playable":false,"uri":"spotify:track:1234567890123456789012"}]}}""").asJsonObject
        val rows=catalogRows(data)
        assertEquals(2,rows.size)
        assertEquals("Sea",rows.first().subtitle)
        assertEquals(123456,rows.first().duration)
        assertEquals("Moon",rows.first().album)
        assertEquals("https://i.scdn.co/image/a",rows.first().image)
        assertNotNull(rows.first().uri)
        assertNull(rows.last().uri)
    }
    @Test fun mediaPermissionIsOriginAndResourceBound(){
        val media="android.webkit.resource.PROTECTED_MEDIA_ID"
        fun site(url:String)=mediaSite(url,arrayOf(media))
        assertEquals("sdk.scdn.co",site("https://sdk.scdn.co"))
        assertEquals("sdk.scdn.co",site("https://sdk.scdn.co:443/"))
        for(url in listOf("http://sdk.scdn.co","https://sdk.scdn.co:8443","https://sdk.scdn.co.example","https://sdk.scdn.co@example.org","https://example.org"))assertNull(site(url))
        assertNull(mediaSite("https://sdk.scdn.co",arrayOf(media,"android.webkit.resource.AUDIO_CAPTURE")))
        assertNull(mediaSite("https://sdk.scdn.co",emptyArray()))
    }
    private fun scopes(flow:Login)=URLDecoder.decode(flow.authorize().substringAfter("&scope=").substringBefore('&'),"UTF-8").split(' ')
    @Test fun exactUnrestrictedOnly(){
        fun check(s:String)=verifiedEngine(JsonParser.parseString("""{"devices":[{"id":"sdk","name":"NightWave","is_restricted":$s}]}""").asJsonObject,"sdk")
        assertTrue(check("false"))
        assertFalse(check("true"))
        assertFalse(check("null"))
    }
    @Test fun queueBoundaries(){
        val all=(1..80).map{it.toString()}
        assertEquals(50,playWindow(all,0).size)
        assertEquals("49",playWindow(all,48).first())
        assertEquals("51",playWindow(all,50).first())
        assertTrue(playWindow(all,-1).isEmpty())
        assertTrue(playWindow(all,80).isEmpty())
        assertEquals(listOf("80","1","2"),playWindow(all,79,loop=true).take(3))
    }
    @Test fun sdkState(){
        val uri="spotify:track:"+"b".repeat(22)
        val payload="""{"uri":"$uri","duration":500,"position":900,"paused":false,"image":"http://test.invalid"}"""
        val n=localState("sdk",payload)!!
        assertTrue(n.playing && n.matches("sdk",uri))
        assertEquals(500,n.pos)
        assertNull(n.row.image)
        assertNull(localState("sdk",payload.replace(uri,"bad")))
        assertFalse(localState("sdk",payload.replace("false","true"))!!.playing)
    }
    private val client="a".repeat(32)
    @Test fun optIn(){
        assertFalse("streaming" in scopes(Login(client,webRequested=true,remoteRequested=true)))
        val s=scopes(Login(client,streamRequested=true))
        assertEquals(1,s.count{it=="streaming"})
        assertTrue("user-read-playback-state" in s)
        assertFalse(s.any{it=="app-remote-control" || it.startsWith("playlist-modify")})
    }
    @Test fun onlyGrantedScopes(){
        fun has(s:String)=Grant("","",s,0).streaming
        assertFalse(has("streaming-x"))
        assertTrue(has("streaming other"))
        assertFalse(has(""))
    }
    @Test fun registrationAndTransientReadsShareOneBudget() {
        val timeout = Result.failure<Match>(java.net.SocketTimeoutException())
        assertEquals(1500L, verificationDelay(0, timeout))
        assertEquals(3000L, verificationDelay(1, Result.success(Match.MISSING)))
        assertEquals(6000L, verificationDelay(2, Result.failure(java.net.UnknownHostException())))
        assertNull(verificationDelay(3, timeout))
        assertNull(verificationDelay(1, Result.success(Match.EXACT)))
    }

    @Test fun permanentVerificationErrorsAndRateLimitsDoNotSpin() {
        for (e in listOf(Expired(), Offline(), HttpError(403,null), HttpError(503,null),
            javax.net.ssl.SSLHandshakeException("test"), IllegalStateException())) {
            assertNull(verificationDelay(0, Result.failure(e)))
        }
        assertNull(verificationDelay(0, Result.success(Match.WRONG_NAME)))
        val limited = Result.failure<Match>(HttpError(429, 14))
        assertEquals(14000L, verificationDelay(0, limited))
        assertNull(verificationDelay(1, limited))
        assertNull(verificationDelay(0, Result.failure(HttpError(429, 120))))
    }

    @Test fun matchIdNotJustTitle(){
        val j=JsonParser.parseString("""{"devices":[{"id":"old","name":"NightWave"},{"id":"second","name":"Phone"},{"id":null}]}""").asJsonObject
        assertEquals(Match.MISSING,checkDevice(j,"new"))
        assertEquals(Match.WRONG_NAME,checkDevice(j,"second"))
        assertEquals(Match.EXACT,checkDevice(j,"old"))
        assertFalse(isDeviceId(""))
        assertFalse(isDeviceId("x/newline"))
    }
    @Test fun refreshRetainsOrReplacesScope(){
        val payload=JsonParser.parseString("""{"access_token":"sample"}""").asJsonObject
        assertTrue(grant(payload,"old","streaming").streaming)
        payload.addProperty("scope","user-library-read")
        assertFalse(grant(payload,"old","streaming").streaming)
    }
}