package io.github.lizhongpin167.nightwave.provider

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.provider.qq.QqEdits
import io.github.lizhongpin167.nightwave.provider.qq.QqWriteRejected
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Capture the write contract in memory. No account lookup or transport. */
class QqFavoriteWriteTest {
    private val liked = MusicPlaylistSummary(MusicResourceId(MusicSource.QQMusic, "8589934593"),
        "Fixture", dirId = 201, isEditable = false)
    private fun track(type: Int) = Track("fixture", "qqmusic:one", "mid", "", "Song",
        metadataKey = """4294967297|[$type,"",[]]""")
    private val writes = mutableListOf<Pair<String, JSONObject>>()
    private var reply: () -> JSONObject = {
        JSONObject().put("retCode", "0").put("v_failedSongId", JSONArray())
    }
    private val edits = QqEdits("qqmusic:one", { _, _, _ -> error("Unexpected read") },
        { module, method, body ->
            assertEquals("music.musicasset.PlaylistDetailWrite", module)
            writes += method to body
            reply()
        }, { error("Unexpected account lookup") })

    @Test fun systemLikesUseTheDirectoryAndUnmodifiedTypeInBothDirections() = runBlocking {
        for ((add, type) in listOf(true to 1, false to 9)) {
            edits.song(liked, track(type), add)
            val (method, body) = writes.last()
            assertEquals(if (add) "AddSonglist" else "DelSonglist", method)
            assertEquals(201, body.getInt("dirId"))
            assertEquals(0L, body.getLong("tid"))
            assertEquals("normal", body.getString("source"))
            assertTrue(body.getBoolean("bFmtUtf8"))
            val entries = body.getJSONArray("v_songInfo")
            assertEquals(1, entries.length())
            assertEquals(4294967297L, entries.getJSONObject(0).getLong("songId"))
            assertEquals(type, entries.getJSONObject(0).getInt("songType"))
        }
        assertEquals(2, writes.size)
    }

    @Test fun editableListsKeepTheirIdAndExistingTypeMapping() = runBlocking {
        val list = liked.copy(dirId = 7, isEditable = true)
        for ((type, expected) in listOf(1 to 0, 5 to 5, 9 to 1, 112 to 112)) {
            edits.song(list, track(type), true)
            val body = writes.last().second
            assertEquals(7, body.getInt("dirId"))
            assertEquals(8589934593L, body.getLong("tid"))
            assertFalse(body.has("source"))
            assertEquals(expected, body.getJSONArray("v_songInfo").getJSONObject(0).getInt("songType"))
        }
    }

    @Test fun zeroOnTheWireDoesNotRelaxTrackOrDirectoryChecks() {
        val song = track(1)
        for (bad in listOf(song.copy(sourceId = "qqmusic:two"), song.copy(remoteId = ""),
            song.copy(metadataKey = "0"), song.copy(metadataKey = "-1"), track(-1))) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { edits.song(liked, bad, true) } }
        }
        for (bad in listOf(liked.copy(dirId = 0), liked.copy(dirId = 7),
            liked.copy(id = MusicResourceId(MusicSource.QQMusic, "0")),
            liked.copy(id = MusicResourceId(MusicSource.Spotify, "123")))) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { edits.song(bad, song, false) } }
        }
        assertTrue(writes.isEmpty())
    }

    @Test fun aNegativeStatusOrAnExplicitFailureListIsARefusal() {
        val cases = listOf(JSONObject().put("retCode", 2), JSONObject().put("code", "-1"),
            JSONObject().put("retCode", 0).put("retcode", 3),
            JSONObject().put("retCode", 0).put("v_failedSongInfo", JSONArray().put(4294967297L)))
        for (response in cases) {
            reply = { response }
            assertThrows(QqWriteRejected::class.java) { runBlocking { edits.song(liked, track(1), true) } }
        }
        assertEquals(cases.size, writes.size)
    }

    @Test fun missingOrUnreadableAcknowledgementsAndTimeoutsAreNotRetried() {
        val cases = listOf(JSONObject().put("code", 0), JSONObject().put("retCode", JSONObject.NULL),
            JSONObject().put("retCode", "unknown"), JSONObject().put("retCode", 0).put("v_failedSongId", "bad"))
        for (response in cases) {
            reply = { response }
            val error = assertThrows(IOException::class.java) { runBlocking { edits.song(liked, track(1), false) } }
            assertFalse(error is QqWriteRejected)
        }
        reply = { throw JSONException("Unreadable reply") }
        val malformed = assertThrows(IOException::class.java) { runBlocking { edits.song(liked, track(1), false) } }
        assertFalse(malformed is QqWriteRejected)
        reply = { throw SocketTimeoutException() }
        assertThrows(SocketTimeoutException::class.java) { runBlocking { edits.song(liked, track(1), false) } }
        assertEquals(cases.size + 2, writes.size)
    }
}
