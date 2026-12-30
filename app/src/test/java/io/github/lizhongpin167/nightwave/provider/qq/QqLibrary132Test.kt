package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import com.lladlam.melox.core.provider.qqmusic.*
import io.github.lizhongpin167.nightwave.data.Track
import java.io.IOException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class QqLibrary132Test {
    @get:org.junit.Rule val folder = org.junit.rules.TemporaryFolder()
    private val owner = "qqmusic:fixture"
    private val list = MusicPlaylistSummary(MusicResourceId(MusicSource.QQMusic, "42"), "Likes", dirId = 201)
    private fun track(i: Int) = Track("t$i", owner, "s$i", "", "Song", metadataKey = (1000 + i).toString())
    private val calls = mutableListOf<JSONObject>()
    private fun gateway(response: (JSONObject) -> JSONObject): QqGateway {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
            calls.add(body)
            assertNull(request.url.query)
            val data = response(body.getJSONObject("req_0"))
            val envelope = JSONObject().put("code", 0).put("req_0", JSONObject().put("code", 0).put("data", data))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(envelope.toString().toResponseBody()).build()
        }.build()
        return QqGateway(owner, http) { QQMusicSession("login_type=1", "42", "test-only") }
    }

    @Test fun changingOneListPreservesOtherQqPlaylistsOnDiskAndInMemory() = runBlocking {
        val root = folder.newFolder()
        val cache = QqPlaylistCache(root) { 1000L }
        var hits = 0
        suspend fun open(c: QqPlaylistCache, key: String) {
            c.load(owner, key, 2, false, { assertEquals(2, it.size) }) {
                hits++
                it(listOf(track(1), track(2)))
            }
        }
        open(cache, "mine")
        open(cache, "saved")
        cache.evict(owner, "42")
        open(cache, "mine")
        open(cache, "saved")
        cache.evict(owner, "mine")
        val restart = QqPlaylistCache(root) { 1200L }
        open(restart, "saved")
        assertEquals(2, hits)
        open(restart, "mine")
        assertEquals(3, hits)
    }

    private suspend fun panels(probe: Int, refuseSinger: Boolean = false): QqShelf {
        val attempts = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val fake = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val raw = if (request.method == "GET") {
                assertEquals("c.y.qq.com", request.url.host)
                assertEquals("42", request.url.queryParameter("userid"))
                assertFalse(request.url.toString().contains("private"))
                val type = request.url.queryParameter("reqtype")
                val start = request.url.queryParameter("sin")!!.toInt()
                assertEquals((start+49).toString(), request.url.queryParameter("ein"))
                attempts.add("profile:" + type)
                when (type) {
                    "3" -> """{"code":0,"data":{"cdlist":[{"dissid":"75","dissname":"Saved"}],"number":1}}"""
                    "2" -> """{"code":0,"data":{"albumlist":[{"albummid":"a$start","albumname":"Album"}],"totalalbum":2}}"""
                    else -> error("unexpected profile route")
                }
            } else {
                val body = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
                val req = body.getJSONObject("req_0")
                val method = req.getString("method")
                val android = body.getJSONObject("comm").getInt("ct") == 11
                attempts.add(method)
                val status = when {
                    method == "GetLoginUserInfo" -> {
                        assertTrue(android)
                        probe
                    }
                    method == "GetFollowSingerList" && android && !refuseSinger -> {
                        assertEquals("updated", req.getJSONObject("param").getString("HostUin"))
                        0
                    }
                    else -> 104401
                }
                val data = if (method == "GetLoginUserInfo") JSONObject().put("euin", "updated")
                    else JSONObject("""{"List":[{"MID":"artist","Name":"Artist"}],"Total":1}""")
                JSONObject().put("code", 0).put("req_0", JSONObject().put("code", status).put("data", data)).toString()
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("fixture")
                .body(raw.toResponseBody()).build()
        }.build()
        val gateway = QqGateway(owner, fake) { QQMusicSession("euin=old", "42", "private") }
        var shelf = QqShelf(lists = listOf(list), artists = listOf(QqCard("old", "Old")))
        gateway.library(shelf, QqReadPlan(QqGroup.entries.toSet(), false)) { shelf = it }
        assertEquals(1, attempts.count { it == "GetLoginUserInfo" })
        assertEquals(if (probe == 0) 3 else 0, attempts.count { it.startsWith("profile:") })
        assertEquals(listOf(list), shelf.lists)
        return shelf
    }

    @Test fun oneGoodLoginProbeRecoversAllThreePanels() = runBlocking {
        val shelf = panels(0)
        assertTrue(shelf.issues.isEmpty())
        assertEquals("artist", shelf.artists.single().id)
        assertEquals("Saved", shelf.saved.single().title)
        assertEquals(listOf("a0", "a1"), shelf.albums.map { it.id })
    }

    @Test fun verifiedAccountWithRefusedSingerPanelRetainsRowsWithoutSignOut() = runBlocking {
        val shelf = panels(0, refuseSinger = true)
        assertEquals("old", shelf.artists.single().id)
        assertEquals(QqProblem.SERVICE, shelf.issues.getValue(QqGroup.ARTISTS).problem)
        assertEquals(setOf(QqGroup.ARTISTS), shelf.missing)
    }

    @Test fun loginProbeDistinguishesExpiredFromUnknownAndSkipsFallback() = runBlocking {
        for (code in listOf(1000,104400,104401,1234)) {
            val shelf = panels(code)
            assertEquals(3, shelf.issues.size)
            assertEquals("old", shelf.artists.single().id)
            assertTrue(shelf.issues.values.all { it.problem == if (code == 1234) QqProblem.SERVICE else QqProblem.ACCOUNT })
        }
    }

    private fun checkPrivate(body: JSONObject) {
        val comm = body.getJSONObject("comm")
        assertEquals("42", comm.optString("qq"))
        assertEquals("test-only", comm.optString("authst"))
        assertEquals(1, comm.getInt("tmeLoginType"))
        assertEquals("qqmusic", comm.getString("tmeAppID"))
    }

    @Test fun personalPanelsAndIdLookupUseTheSameAccountAsLikes() = runBlocking {
        val gateway = gateway {
            if (it.getString("method") == "GetLoginUserInfo") JSONObject().put("euin", "opaque")
            else JSONObject().put("total", 0)
        }
        var shelf = QqShelf()
        for (group in QqGroup.entries) gateway.library(shelf, QqReadPlan.single(group)) { shelf = it }
        assertTrue(shelf.issues.isEmpty())
        assertEquals(4, calls.size)
        calls.forEach(::checkPrivate)
    }

    @Test fun likesOnlyUsePersonalContextAndNeverRepeatTheWrite() = runBlocking {
        val edits = QqEdits(gateway { JSONObject().put("retCode", 0) })
        edits.song(list, track(1), true)
        edits.song(list, track(1), false)
        edits.song(list.copy(dirId = 7, isEditable = true), track(1), true)
        assertEquals(listOf("AddSonglist","DelSonglist","AddSonglist"),
            calls.map { it.getJSONObject("req_0").getString("method") })
        calls.take(2).forEach {
            checkPrivate(it)
            val comm = it.getJSONObject("comm")
            assertEquals(11, comm.getInt("ct"))
            assertEquals(20090008, comm.getInt("cv"))
            assertEquals(comm.getInt("cv"), comm.getInt("v"))
        }
        assertFalse(calls.last().getJSONObject("comm").has("authst"))
    }

    @Test fun phoneLoginPreservesExplicitLoginType() {
        val data = JSONObject().put("musicid", "123").put("musickey", "test").put("loginType", 1)
        val login = JSONObject().put("code", 0).put("data", data)
        val reply = JSONObject().put("code", 0).put("music.login.LoginServer", login)
        val cookie = parseQQMusicPhoneAuthResponse(reply, requireSession = true)
        assertTrue(cookie.contains("login_type=1"))
    }

    @Test fun incomplete1895RowsPermitOnlyAnExplicitAddForAnUnknownTrack() = runBlocking {
        for (duplicate in listOf(false, true)) {
            var likes: QqLikes? = null
            val failure = try {
                QqLikedReader().read({ start ->
                    val end = minOf(start + 100, 1896)
                    val rows = (start until end).mapNotNull {
                        when {
                            it != 405 -> track(it)
                            duplicate -> track(5)
                            else -> null
                        }
                    }
                    LikedPage(rows, end - start, 1896L, end < 1896)
                }) { rows -> likes = QqLikes(owner, "42", rows.mapTo(hashSetOf()) { it.remoteId }, false) }
                error("A partial snapshot must not be cached")
            } catch (e: QqLikedReadFailure) { e.reason }
            assertEquals(QqLikedFault.GAPS, failure)
            assertEquals(1895, likes!!.ids.size)
            val target = track(2000)
            assertNull(likes!!.status(target, "42"))
            val add = QqLikeChange(target.remoteId, true)
            val remove = add.copy(save = false)
            assertTrue(add.allowed(likes, owner, "42"))
            assertFalse(remove.allowed(likes, owner, "42"))
            val service = gateway { JSONObject().put("retCode", 0) }
            val result = submitQqChange({ QqEdits(service).song(list, target, add.save) })
            assertEquals(QqWriteResult.CONFIRMED, result)
            val write = calls.single().getJSONObject("req_0")
            assertEquals("AddSonglist", write.getString("method"))
            assertEquals(201, write.getJSONObject("param").getInt("dirId"))
            calls.clear()
            val fresh = likes!!.confirmed(add)
            assertEquals(true, fresh.status(target, "42"))
            assertFalse(add.allowed(fresh, owner, "42"))
            assertTrue(remove.allowed(fresh, owner, "42"))
            assertFalse(remove.allowed(fresh, "other", "42"))
            assertFalse(remove.allowed(fresh, owner, "other"))
            assertNull(fresh.status(track(405), "42"))
        }
    }

    @Test fun ambiguousAcknowledgementCanConfirmPresenceButNotAbsenceFromAPrefix() = runBlocking {
        val add = QqLikeChange("s3", true)
        val remove = add.copy(save = false)
        assertTrue(add.verifyFresh { it(listOf(track(3))); throw IOException() })
        assertFalse(remove.verifyFresh { it(listOf(track(1))); throw IOException() })
        assertFalse(remove.verifyFresh { })
        assertTrue(remove.verifyFresh { it(emptyList()) })
    }

    @Test fun nestedRefusalCannotTurnIntoSuccessOrReplay() = runBlocking {
        val service = gateway { JSONObject().put("retCode", 0).put("subcode", 87) }
        val result = submitQqChange({ QqEdits(service).song(list, track(3), true) }) {
            error("No read back for a refusal")
        }
        assertEquals(QqWriteResult.REJECTED, result)
        assertEquals(1, calls.size)
    }

    @Test fun authenticationFailureIsNotASecondAttempt() = runBlocking {
        val service = gateway { JSONObject().put("retCode", 104401) }
        val result = submitQqChange({ QqEdits(service).song(list, track(3), true) }) {
            error("Explicit refusal is not an ambiguous acknowledgement")
        }
        assertEquals(QqWriteResult.ACCOUNT, result)
        assertEquals(1, calls.size)
    }

    @Test fun numericAndLocalAliasesAgreeAcrossPagesAndUnlikes() = runBlocking {
        val original = track(6)
        val alias = original.copy(id = "different-local", remoteId = "another-mid")
        val sameLocal = original.copy(remoteId = "yet-another", metadataKey = "")
        val index = QqLikes.index(owner, "42", listOf(original), false)
        assertEquals(true, index.status(alias, "42"))
        assertEquals(true, index.status(sameLocal, "42"))
        assertNull(index.status(alias.copy(sourceId = "different"), "42"))
        assertNull(index.status(alias, "99"))
        assertNull(index.status(track(7).copy(title = original.title), "42"))
        val remove = QqLikeChange(QqSongKey(alias), false)
        assertTrue(remove.allowed(index, owner, "42"))
        assertFalse(remove.copy(save = true).allowed(index, owner, "42"))
        assertTrue(remove.copy(save = true).verifyFresh { it(listOf(original)) })
        val changed = index.confirmed(remove)
        assertEquals(false, changed.status(original, "42"))
        assertEquals(false, changed.status(alias, "42"))
    }

    @Test fun unplayableSlotWithVerifiedNumberStillCountsAsLiked() {
        val liked = QqLikes(owner, "42", emptySet(), false, checkedSongIds = setOf(1001L))
        val item = track(1)
        assertEquals(true, liked.status(item, "42"))
        assertEquals(false, liked.status(track(2), "42"))
        assertNull(liked.status(item.copy(metadataKey = ""), "42"))
        val save = QqLikeChange(QqSongKey(item), true)
        assertFalse(save.allowed(liked, owner, "42"))
        assertEquals(false, liked.confirmed(save.copy(save = false)).status(item, "42"))
    }

    @Test fun checkedMissingMidsSurviveMemoryDiskAndExpireOrEvict() = runBlocking {
        var time = 5000L
        val root = folder.newFolder()
        fun newCache() = QqPlaylistCache(root) { time }
        var requests = 0
        val liked = list.copy(trackCount = 1898)
        suspend fun verify(cache: QqPlaylistCache, who: String = owner) {
            val reader = QqLikedReader()
            var shown = emptyList<Track>()
            val checked = cache.loadLikes(who, liked, false, reader, { shown = it }) { publish ->
                reader.readVerified({ start, size ->
                    requests++
                    val end = minOf(1898, start + size)
                    val rows = (start until end).filterNot { it in 234..236 }.map { track(it).copy(sourceId = who) }
                    LikedPage(rows, end - start, 1898L, end < 1898, (start until end).map { it + 1000L })
                }) { publish(it) }
            }
            assertEquals(1895, shown.size)
            assertEquals(1898, checked?.size)
            assertTrue(shown.all { it.sourceId == who })
            val index = QqLikes.index(who, "42", shown, false, checked)
            assertEquals(true, index.status(track(235).copy(sourceId = who), "42"))
            assertEquals(false, index.status(track(2000).copy(sourceId = who), "42"))
        }
        val first = newCache()
        verify(first)
        assertEquals(29, requests)
        verify(first)
        verify(newCache())
        assertEquals(29, requests)
        verify(newCache(), "qqmusic:other")
        assertEquals(58, requests)
        time += 900_000
        val fresh = newCache()
        verify(fresh)
        assertEquals(87, requests)
        fresh.evict(owner, "42")
        verify(newCache())
        assertEquals(116, requests)
    }

    @Test fun onlyStableDuplicateSlotsCanCompleteAfterAnIndependentRead() = runBlocking {
        for (scenario in listOf("stable", "shift", "missing", "unavailable")) {
            val reader = QqLikedReader()
            val requests = mutableListOf<Pair<Int, Int>>()
            var visible = emptyList<Track>()
            val result = runCatching {
                reader.readVerified({ start, size ->
                    requests += start to size
                    val end = minOf(start + size, 1898)
                    val ids = (start until end).map { i ->
                        when {
                            i == 800 && scenario == "shift" && size == 200 -> 55555L
                            i == 800 && scenario == "missing" -> null
                            i in 801..803 && scenario != "unavailable" -> 1001L
                            else -> 1000L + i
                        }
                    }
                    val rows = (start until end).mapNotNull { i ->
                        if (i == 245 && scenario == "unavailable") null else track(if (i in 801..803 && scenario != "unavailable") 1 else i)
                    }
                    LikedPage(rows, end-start, 1898L, end < 1898, ids)
                }) { visible = it }
            }
            assertEquals(scenario == "stable", result.isSuccess)
            if (scenario == "stable") {
                assertEquals(1895, visible.size)
                assertEquals(19 + 10, requests.size)
            }
            if (scenario == "unavailable") {
                val likes = QqLikes(owner, "42", emptySet(), false, checkedSongIds = reader.checkedSongIds)
                assertEquals(true, likes.status(track(245), "42"))
                assertEquals(false, likes.status(track(5000), "42"))
            }
            if (scenario == "shift" || scenario == "missing") assertNull(reader.checkedSongIds)
        }
    }
}
