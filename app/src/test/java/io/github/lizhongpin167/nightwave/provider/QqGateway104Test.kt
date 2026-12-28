package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.provider.qqmusic.*
import com.lladlam.melox.core.music.model.ProviderTrackMetadata
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.io.RandomAccessFile

class QqGateway104Test {
    @get:Rule val folder = TemporaryFolder()

    private fun inventory(count: Int, expected: Int = count) {
        val calls = mutableListOf<String>()
        val items = JSONArray()
        for (i in 1..count) items.put(JSONObject().put("tid", 5000+i).put("id", i)
            .put("dirId", if (i == 1) 201 else i).put("dirName","Set $i"))
        val data = JSONObject().put("total",expected).put("v_playlist",items)
        val reply = JSONObject().put("code",0).put("req_0",JSONObject().put("code",0).put("data", data))
        val mock = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val payload = Buffer().also { request.body!!.writeTo(it) }.readUtf8()
            calls += JSONObject(payload).getJSONObject("req_0").getString("method")
            Response.Builder().request(request).code(200).protocol(Protocol.HTTP_1_1)
                .message("OK").body(reply.toString().toResponseBody()).build()
        }.build()
        val api = QQMusicApiClient({ QQMusicSession("", "12345", "synthetic") }, mock)
        val rows = runBlocking { api.directory() }
        assertEquals(listOf("GetPlaylistByUin"), calls)
        assertEquals(count, rows.size)
        assertEquals("5001", rows.first().id.value)
        assertEquals(false, rows.first().isEditable)
        assertEquals(true, rows.last().isEditable)
    }
    @Test fun once50() = inventory(50)
    @Test fun once51() = inventory(51)
    @Test fun once101() = inventory(101)
    @Test(expected = IOException::class) fun incompleteDoesNotReplaceDirectory() = inventory(3, 5)

    private val gateway = QqGateway("qqmusic:fixture") { error("no account requests") }
    private fun song() = gateway.track(JSONObject("""{"id":42,"type":9,"mid":"test","name":"Test",
        "singer":[{"mid":"a","name":"A|A"},{"mid":"b","name":"B"}],"album":{"mid":"al","name":"Album"}}"""))!!

    @Test fun preservesNumericIdAndDistinctCredits() {
        val track = song()
        val refs = track.qqRefs()
        assertEquals(listOf("a", "b"), refs.artists.map { it.id })
        assertEquals("A|A",refs.artists.first().title)
        assertEquals("al",refs.album?.id)
        val restored = track.providerTrack().providerMetadata as ProviderTrackMetadata.QQMusic
        assertEquals(9, restored.songType)
        assertEquals(42L, restored.numericSongId)
        val legacy = track.copy(metadataKey = "42")
        assertEquals(42L, (legacy.providerTrack().providerMetadata as ProviderTrackMetadata.QQMusic).numericSongId)
        assertEquals(QqRefs(),legacy.qqRefs())
        assertEquals(QqRefs(),track.copy(metadataKey = "42|[").qqRefs())
    }

    @Test fun upgradeShowsOldRowsBeforeRefreshingOnce() = runBlocking {
        val root = folder.newFolder()
        val song = song()
        val owner = song.sourceId
        val old = song.copy(metadataKey = "42")
        QqPlaylistCache(root).load(owner, "1", 1, false, {}) { it(listOf(old)) }
        val file = root.walk().single { it.isFile }
        RandomAccessFile(file, "rw").use { it.writeInt(1) }
        val observed = mutableListOf<String>()
        var loads = 0
        repeat(2) {
            QqPlaylistCache(root).load(owner, "1", 1, false, { rows -> observed.add(rows.single().metadataKey) }) {
                loads++
                it(listOf(song))
            }
        }
        assertEquals(1,loads)
        assertEquals(listOf("42", song.metadataKey, song.metadataKey), observed)
    }

    @Test fun missingVipIsNotAClaimOfMembership() {
        fun vip(value: Int) = JSONObject().put("identity",JSONObject().put("vip", value))
        assertNull(mergeVip(null,JSONObject()))
        assertNull(mergeVip(null,vip(-1)))
        val member = mergeVip(null,vip(1))!!
        assertEquals(MusicMembership.VIP,member.tier)
        assertFalse(member.green)
        assertEquals(MusicMembership.STANDARD,mergeVip(null,vip(0))?.tier)
        val deluxe = MusicBenefits(MusicMembership.SUPER_VIP,true)
        assertEquals(deluxe, mergeVip(deluxe,vip(1)))
    }

    @Test fun legacyProfileCanSupplyCollectionIdWithoutRelogin() = runBlocking {
        assertNull(collectionIdOf(JSONObject("""{"uin":"12345","nick":"sample","euin":"null"}""")))
        val publicId = collectionIdOf(null,JSONObject("""{"encrypt_uin":"stored-profile"}"""))
        val older = QqGateway("qqmusic:previous") { QQMusicSession("", "12345", "test") }
        assertEquals("stored-profile",older.collectionId(publicId))
        assertEquals("stored-profile",older.encryptedId())
        val other = QqGateway("qqmusic:other") { QQMusicSession("euin=other-user", "12346", "test") }
        assertEquals("other-user",other.collectionId(publicId))
    }

    @Test fun artistOffsetsAdvanceByActualRows() = runBlocking {
        val offsets = mutableListOf<Int>()
        val page = readPersonal(QqGroup.ARTISTS, "user", { _, method, args ->
            assertEquals("GetFollowSingerList",method)
            assertEquals("user",args.getString("HostUin"))
            offsets.add(args.getInt("From"))
            JSONObject("""{"Total":2,"List":[{"MID":"s${offsets.size}","Name":"Same"}]}""")
        }, gateway::playlist)
        assertEquals(listOf(0,1),offsets)
        assertEquals(listOf("s1","s2"),page.artists.map { it.id })
    }

    @Test fun albumsAndSavedListsAreDistinct() = runBlocking {
        val saved = readPersonal(QqGroup.SAVED, "user", { _, _, args ->
            assertEquals("user",args.getString("uin"))
            JSONObject("""{"v_list":[{"tid":28,"dirName":"List"}],"total":1}""")
        },gateway::playlist)
        val albums = readPersonal(QqGroup.ALBUMS, "user", { _, _, args ->
            assertEquals("user",args.getString("euin"))
            JSONObject("""{"v_list":[{"mid":"al","name":"Album","id":28}],"total":1}""")
        },gateway::playlist)
        assertEquals("28",saved.playlists.single().id.value)
        assertEquals(28L,albums.albums.single().numericId)
        assertTrue(saved.albums.isEmpty() && albums.playlists.isEmpty())
    }

    @Test fun duplicatePageStopsWithoutPublishingPartialLibrary() = runBlocking {
        var calls = 0
        val error = runCatching {
            readPersonal(QqGroup.SAVED, "user", { _, _, _ ->
                calls++
                JSONObject("""{"v_list":[{"tid":28,"dirName":"List"}],"total":100}""")
            },gateway::playlist)
        }.exceptionOrNull()
        assertTrue(error is IOException)
        assertEquals(2,calls)
    }
}
