package io.github.lizhongpin167.nightwave.orbit

import org.junit.Assert.*
import org.junit.Test

class PlaylistEditsTest {
    private val uri="spotify:track:"+"A".repeat(22)
    private val second=uri.replace('A','B')

    @Test fun newListsArePrivateAndEditingKeepsExistingVisibility() {
        val body=playlistText(" 雨夜 ","引号 \"\n",true)
        assertEquals("雨夜",body.str("name"))
        assertEquals("false",body.str("public"))
        assertFalse(playlistText("x","",false).has("public"))
        assertTrue(runCatching {playlistText("  ","",true)}.isFailure)
    }
    @Test fun moveUsesOriginalInsertIndex() {
        val last=movePlaylistItem(0,9,10,"abc")
        assertEquals("10",last.str("insert_before"))
        assertEquals("1",last.str("range_length"))
        assertEquals("abc",last.str("snapshot_id"))
        assertEquals("0",movePlaylistItem(9,0,10,"abc").str("insert_before"))
        assertTrue(runCatching{movePlaylistItem(0,10,10,"abc")}.isFailure)
        assertTrue(runCatching{movePlaylistItem(1,1,10,"abc")}.isFailure)
    }
    @Test fun protectsDuplicatesAndStaleSelections() {
        assertTrue(runCatching { playlistItemBody(uri,listOf(uri,uri),1,"a") }.isFailure)
        assertTrue(runCatching { playlistItemBody(uri,listOf(second,uri),0,"a") }.isFailure)
        assertTrue(runCatching { playlistItemBody(uri,listOf(uri),null,"a") }.isFailure)
    }
    @Test fun writeShapesAndUnavailableSlots() {
        val remove=playlistItemBody(uri,listOf(null,second,uri),2,"snapshot")
        assertEquals("snapshot",remove.str("snapshot_id"))
        assertEquals(uri,remove.getAsJsonArray("items").single().asJsonObject.str("uri"))
        val append=playlistItemBody(uri,listOf(second),null,"snapshot")
        assertEquals(uri,append.getAsJsonArray("uris").single().asString)
    }
    @Test fun pathRejectsWrongEntityAndArbitraryPaths() {
        assertTrue(runCatching {Row("","",uri).playlistPath}.isFailure)
        assertTrue(runCatching {Row("","","spotify:playlist:../x").playlistPath}.isFailure)
        assertEquals("/playlists/"+"A".repeat(22),Row("","",uri.replace("track","playlist")).playlistPath)
    }
}
