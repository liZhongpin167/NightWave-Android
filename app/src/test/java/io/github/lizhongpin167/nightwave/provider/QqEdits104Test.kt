package io.github.lizhongpin167.nightwave.provider

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.provider.qq.QqEdits
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** In-memory request contract tests. No user session or HTTP transport. */
class QqEdits104Test {
    private val list = MusicPlaylistSummary(MusicResourceId(MusicSource.QQMusic, "9123"), "A",
        isEditable = true, dirId = 7)
    private val track = Track("t", "qqmusic:fixture", "sample", "", "sample", metadataKey = "23|[5,\"\",[]]")
    private val writes = mutableListOf<Pair<String, JSONObject>>()
    private var result = JSONObject().put("retCode", 0)
    private val current = JSONObject().put("tid", 9123).put("dirid", 7).put("title", "A").put("desc", " notes ")
        .put("dir_show", 2).put("picurl", "first").put("picurl2", "second")
        .put("tag", JSONArray().put(JSONObject().put("id", 42)))
    private val edits = QqEdits(track.sourceId, { _, method, args ->
        assertEquals("uniform_get_Dissinfo", method)
        assertEquals(7, args.getInt("dirid"))
        JSONObject().put("dirinfo", current)
    }, { _, method, args ->
        writes += method to args
        result
    }, { "fixture" })

    @Test fun creationDefaultsToPrivateAndTrimsName() = runBlocking {
        edits.create(" Test ")
        val (action, args) = writes.single()
        assertEquals("AddPlaylist", action)
        assertEquals("Test", args.getString("dirName"))
        assertEquals(2, args.getInt("dirShow"))
    }

    @Test fun renamePreservesEveryOtherField() = runBlocking {
        edits.rename(list, "B")
        val (action, args) = writes.single()
        assertEquals("EditPlaylist", action)
        assertEquals("B", args.getString("dirNewName"))
        assertEquals(" notes ", args.getString("dirNewDesc"))
        assertEquals("first", args.getString("dirNewPicUrl"))
        assertEquals("second", args.getString("dirNewPicUrl2"))
        assertEquals(2, args.getInt("dirShow"))
        assertEquals("42", args.getString("dirNewtaglist"))
    }

    @Test fun neverRenameAnIncompleteOrStalePlaylist() {
        for (key in listOf("picurl", "picurl2", "dir_show", "desc", "title", "tid", "dirid", "tag")) {
            val value = current.remove(key)
            assertThrows(IOException::class.java) { runBlocking { edits.rename(list, "B") } }
            current.put(key, value)
        }
        current.put("tid", 100)
        assertThrows(IOException::class.java) { runBlocking { edits.rename(list, "B") } }
        assertTrue(writes.isEmpty())
    }

    @Test fun likesUseTheSystemDirectoryWithoutAllowingRename() {
        val liked = list.copy(dirId = 201, isEditable = false)
        runBlocking { edits.song(liked, track, true); edits.song(liked, track, false) }
        assertEquals(listOf("AddSonglist", "DelSonglist"), writes.map { it.first })
        for ((_, args) in writes) {
            assertEquals(201, args.getInt("dirId"))
            val song = args.getJSONArray("v_songInfo").getJSONObject(0)
            assertEquals(23L, song.getLong("songId"))
            assertEquals(5, song.getInt("songType"))
        }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { edits.rename(liked, "B") } }
    }

    @Test fun foreignTracksMissingIdsAndOtherUsersListsCannotBeWritten() {
        for (wrong in listOf(track.copy(sourceId = "qqmusic:old"), track.copy(metadataKey = "|[5]"))) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { edits.song(list, wrong, true) } }
        }
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { edits.song(list.copy(isEditable = null), track, false) }
        }
        assertTrue(writes.isEmpty())
    }

    @Test fun externalCollectionAndFollowCommandsAreExplicit() = runBlocking {
        result = JSONObject().put("result", 0)
        edits.album(41, true)
        edits.saveList(9123, false)
        result = JSONObject().put("code", 0)
        edits.follow("artist", true)
        edits.follow("artist", false)
        assertEquals(listOf("FavAlbum", "CancelFavPlaylist", "cgi_concern_user_v2", "cgi_concern_user_v2"),
            writes.map { it.first })
        assertEquals(41, writes[0].second.getJSONArray("v_albumId").getInt(0))
        assertEquals("fixture", writes[1].second.getString("uin"))
        assertEquals(9123, writes[1].second.getJSONArray("v_playlistId").getInt(0))
        assertEquals(0, writes[2].second.getInt("opertype"))
        assertEquals(1, writes[3].second.getInt("opertype"))
    }

    @Test fun noSuccessWithoutBusinessAcknowledgementOrWhenAnIdFailed() {
        result = JSONObject()
        assertThrows(IOException::class.java) { runBlocking { edits.follow("artist", true) } }
        result = JSONObject().put("result", 0).put("v_failedAlbumId", JSONArray().put(41))
        assertThrows(IOException::class.java) { runBlocking { edits.album(41, true) } }
        result = JSONObject().put("retCode", 2)
        assertThrows(IOException::class.java) { runBlocking { edits.song(list, track, true) } }
        assertEquals(3, writes.size)
    }

    @Test fun ambiguousWriteIsNotRetried() {
        var calls = 0
        val timeout = QqEdits(track.sourceId, { _, _, _ -> error("unexpected read") },
            { _, _, _ -> calls++; throw SocketTimeoutException() }, { error("unexpected ID lookup") })
        assertThrows(SocketTimeoutException::class.java) { runBlocking { timeout.create("B") } }
        assertEquals(1, calls)
    }
}
