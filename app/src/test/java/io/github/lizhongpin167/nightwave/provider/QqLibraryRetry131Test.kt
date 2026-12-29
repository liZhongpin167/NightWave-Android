package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.provider.qqmusic.QQMusicSession
import com.lladlam.melox.core.provider.qqmusic.parseQQMusicQrCredential
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Interceptors terminate every request in memory. No remote connection or real login. */
class QqLibraryRetry131Test {
    private val calls = mutableListOf<String>()
    private fun service(reply: (String) -> Pair<Int, String>): QqGateway {
        val mock = OkHttpClient.Builder().retryOnConnectionFailure(false).addInterceptor { chain ->
            val req = chain.request()
            val json = Buffer().also { req.body!!.writeTo(it) }.readUtf8()
            val method = JSONObject(json).getJSONObject("req_0").getString("method")
            calls += method
            val (http, payload) = reply(method)
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(http)
                .message("fixture").body(payload.toResponseBody()).build()
        }.build()
        return QqGateway("qqmusic:fixture", mock) { QQMusicSession("euin=unused; euin=test", "42", "sample") }
    }

    @Test fun qrAndProfileUseTheSameExplicitAliases() {
        for (key in listOf("encryptUin", "encrypt_uin", "euin")) {
            assertEquals("fixture", parseQQMusicQrCredential(JSONObject().put(key, "fixture")).encryptedUin)
        }
        for (raw in listOf("null", "0", " ", "a;b", "bad\nvalue")) {
            assertEquals("", parseQQMusicQrCredential(JSONObject().put("euin", raw)).encryptedUin)
        }
        assertEquals("", parseQQMusicQrCredential(JSONObject().put("musicid", 42)).encryptedUin)
    }

    @Test fun groupRetrySkipsOtherPanelsAndRetainsTheirErrors() = runBlocking {
        val service = service { 200 to """{"code":0,"req_0":{"code":0,"data":{"List":[{"MID":"new","Name":"New"}],"Total":1}}}""" }
        val error = QqReadIssue(QqProblem.NETWORK)
        val cachedAlbum = QqCard("album", "Existing")
        var shelf = QqShelf(artists = listOf(QqCard("old","Old")), albums = listOf(cachedAlbum),
            issues = mapOf(QqGroup.ALBUMS to error, QqGroup.ARTISTS to error), directoryIssue = error)
        service.library(shelf, QqReadPlan.single(QqGroup.ARTISTS)) { shelf = it }
        assertEquals(listOf("GetFollowSingerList"), calls)
        assertEquals(listOf(cachedAlbum), shelf.albums)
        assertEquals("new", shelf.artists.single().id)
        assertEquals(setOf(QqGroup.ALBUMS), shelf.missing)
        assertSame(error, shelf.directoryIssue)
    }

    @Test fun directoryRetryDoesNotLookUpCollectionIdOrRequestOtherPanels() = runBlocking {
        val service = service { 200 to """{"code":0,"req_0":{"code":0,"data":{"v_playlist":[],"total":0}}}""" }
        var shelf = QqShelf(directoryIssue = QqReadIssue(QqProblem.SERVICE))
        service.library(shelf, QqReadPlan.single(null)) { shelf = it }
        assertNull(shelf.directoryIssue)
        assertEquals(listOf("GetPlaylistByUin"), calls)
    }

    @Test fun explicitFailureNeverReplacesCacheOrExposesResponseBody() = runBlocking {
        val old = listOf(QqCard("test", "Previous"))
        val errors = listOf(
            Triple(429, "fixture private data", QqProblem.BUSY),
            Triple(200, """{"code":0,"req_0":{"code":104401,"message":"fixture private data"}}""", QqProblem.ACCOUNT),
            Triple(200, """{"code":1234,"message":"fixture private data"}""", QqProblem.SERVICE),
            Triple(200, """{"code":0,"req_0":{"code":0,"data":{}}}""", QqProblem.FORMAT)
        )
        for ((http, body, expected) in errors) {
            var shelf = QqShelf(albums = old)
            val service = service { http to body }
            service.library(shelf, QqReadPlan.single(QqGroup.ALBUMS)) { shelf = it }
            assertEquals(old, shelf.albums)
            val issue = shelf.issues.getValue(QqGroup.ALBUMS)
            assertEquals(expected, issue.problem)
            assertFalse(issue.toString().contains("fixture"))
        }
    }

    @Test fun laterFailureKeepsValidRowsButNeverTreatsThemAsComplete() = runBlocking {
        val service = service {
            if (calls.size > 1) throw SocketTimeoutException("private URL")
            200 to """{"code":0,"req_0":{"code":0,"data":{"total":2,"v_list":[{"mid":"one","name":"One"}]}}}"""
        }
        var shelf = QqShelf()
        service.library(shelf, QqReadPlan.single(QqGroup.ALBUMS)) { shelf = it }
        assertEquals(listOf("one"), shelf.albums.map { it.id })
        assertEquals(QqProblem.NETWORK, shelf.issues.getValue(QqGroup.ALBUMS).problem)
        assertEquals(1, shelf.issues.getValue(QqGroup.ALBUMS).offset)
        assertEquals(listOf("CgiGetAlbumFavInfo", "CgiGetAlbumFavInfo"), calls)
    }

    @Test fun cancellationIsNotAnEmptyLibraryOrError() {
        assertThrows(CancellationException::class.java) {
            runBlocking { readPersonal(QqGroup.ALBUMS, "id", { _, _, _ -> throw CancellationException() }, { null }) }
        }
    }
}
