package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class LabTest {
    private val id = "a".repeat(32)
    private fun flow() = Login(id,state="local")
    private fun page(type:Library, json:String) = parsePage(type, JsonParser.parseString(json).asJsonObject)

    @Test fun requestContainsOnlyReadScopesAndNoPrivateValues() {
        val u=Login(id,verifier="V".repeat(50)).authorize()
        assertTrue(u.startsWith("https://accounts.spotify.com/authorize?"))
        for(s in listOf("S256","user-library-read","playlist-read-private","playlist-read-collaborative","response_type=code"))
            assertTrue(u.contains(s))
        for(s in listOf("client_secret","V".repeat(50),"modify","email","token="))
            assertFalse(u.contains(s))
        assertNotEquals(Login(id).authorize(),Login(id).authorize())
    }
    @Test fun remoteScopeIsOptInAndAddsOnlyPlaybackControl() {
        fun scopes(enabled:Boolean) = java.net.URLDecoder.decode(
            Login(id,remoteRequested=enabled).authorize().substringAfter("&scope=").substringBefore("&"),"UTF-8"
        ).split(" ").toSet()
        val read=setOf("user-library-read","playlist-read-private","playlist-read-collaborative")
        assertEquals(read,scopes(false))
        assertEquals(read+"app-remote-control",scopes(true))
    }
    @Test fun webOnlyWhenRequested() {
        val url=Login(id,webRequested=true).authorize()
        assertTrue("user-read-playback-state" in url && "user-modify-playback-state" in url)
        assertFalse("app-remote-control" in url || "playlist-modify" in url)
    }
    @Test fun availablePhonesAndSpeakersButNotRestrictedOrMissingIds() {
        val data=JsonParser.parseString("""{"devices":[{"type":"Smartphone","id":"yes","is_restricted":false},
            {"type":"Smartphone","id":"no","is_restricted":true},{"type":"Speaker","id":"speaker","is_restricted":false},
            {"type":"Smartphone","id":null,"is_restricted":false}]}""").asJsonObject
        assertEquals(listOf("yes","speaker"),outputs(data).map{it.id})
    }
    @Test fun verifyPhoneAndTrackTogether() {
        val s=Now("a",Row("title","artist","b"),true,0,original="linked")
        assertTrue(s.matches("a","b"))
        assertFalse(s.matches("x","b"))
        assertFalse(s.matches("a","x"))
        assertTrue(s.matches("a","linked"))
        assertFalse(s.matches("x","linked"))
    }
    @Test fun emptyFragmentIsNotASecondParameterChannel() {
        assertEquals("sample",flow().accept("$REDIRECT?code=sample&state=local#"))
    }
    @Test fun normalizedRootPath() {
        assertEquals("sample",flow().accept("$REDIRECT/?state=local&code=sample"))
    }
    @Test fun rootAndTrailingSeparator() {
        assertNull(flow().accept("$REDIRECT/?state=local&error=access_denied&#"))
    }
    @Test fun noRedirectConfusion() {
        listOf("://callback.evil", "://callback:80", "://other@callback", "://callback//",
            "://callback/path", "://callback/../", "://callback%2F").forEach {
            assertTrue(runCatching { flow().accept("io.nightwave.orbitlab.nw$it?state=local&code=t") }.isFailure)
        }
    }
    @Test fun staleReturnDoesNotConsumeCurrentLogin() {
        val login=flow()
        for (bad in listOf("state=wrong&code=x","state=local&code=x&%73tate=local","state=local&code=x#error=foo")) {
            assertTrue(runCatching { login.accept("$REDIRECT?$bad") }.isFailure)
        }
        assertEquals("a=b",login.accept("$REDIRECT?state=local&code=a%3Db"))
    }
    @Test fun emptyIdFails() { assertTrue(runCatching { Login("") }.isFailure) }
    @Test fun validCallbackIsSingleUse() {
        val f=flow()
        val cb="$REDIRECT?state=local&code=sample%2Btest"
        assertEquals("sample+test",f.accept(cb))
        assertTrue(runCatching { f.accept(cb) }.isFailure)
    }
    @Test fun denied() { assertNull(flow().accept("$REDIRECT?state=local&error=access_denied")) }
    @Test fun rejectInvalidReturns() {
        listOf("x?state=local&code=a","?code=a","?state=other&code=a","?state=local&code=a#z",
            "?state=local&code=z&code=a","?state=local&code=z&error=x","?state=local&code=",
            "?state=other&state=local&code=x","?state=local&code=%XX").forEach {
            assertTrue(runCatching { flow().accept(REDIRECT+it) }.isFailure)
        }
    }
    @Test fun savedWithNullTrackAndAlternateKey() {
        val p=page(Library.SAVED,"""{"items":[{"track":null},{"item":{"name":"One","artists":[{"name":"A"},{"name":"B"}],"uri":"spotify:track:0123456789abcdefghijkl"}}],"total":3,"offset":0,"next":"not a URL"}""")
        assertEquals(2,p.next);assertNull(p.rows.first().uri)
        assertEquals("A / B",p.rows.last().subtitle);assertNotNull(p.rows.last().uri)
    }
    @Test fun playlistLastPage() {
        val p=page(Library.LISTS,"""{"items":[{"name":"List","uri":"spotify:playlist:0123456789abcdefghijkl","owner":{"display_name":"Tester"}}],"total":21,"offset":20,"next":null}""")
        assertEquals(21,p.total);assertNull(p.next);assertEquals("Tester",p.rows.first().subtitle)
        assertTrue(p.rows.first().uri!!.startsWith("spotify:playlist:"))
    }
    @Test fun empty() {
        val p=page(Library.LISTS,"""{"items":[],"total":0,"offset":0,"next":null}""")
        assertTrue(p.rows.isEmpty());assertNull(p.next)
    }
    @Test fun unavailableAndExternal() {
        val p=page(Library.SAVED,"""{"items":[{"track":{"uri":"spotify:track:0123456789abcdefghijkl","is_playable":false}},{"track":{"uri":"file:///example"}},{"is_local":true,"track":{"uri":"spotify:track:0123456789abcdefghijkl"}}],"total":3,"offset":0}""")
        assertTrue(p.rows.all { it.uri==null })
    }
}
