package io.github.lizhongpin167.nightwave.unified

import com.google.gson.JsonObject
import com.lladlam.melox.core.provider.qqmusic.QQServiceError
import com.musicone.source.sdk.SourceOperationException
import com.musicone.source.sdk.SourceTrackDetails
import com.musicone.source.sdk.TrackAccessInfo
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.orbit.HttpError
import io.github.lizhongpin167.nightwave.orbit.decodeResponse
import io.github.lizhongpin167.nightwave.provider.kugou.KgItem
import io.github.lizhongpin167.nightwave.provider.kugou.details
import io.github.lizhongpin167.nightwave.provider.qq.QqResult
import io.github.lizhongpin167.nightwave.sync.NeedPermission
import io.github.lizhongpin167.nightwave.sync.Platform
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class UnifiedSearchTest {
    private val account = "active"
    private val track = Track("id", account, "mid", "media", "Title", metadataKey = "123")
    private fun kg(owner: String) = requireNotNull(
        KgItem("id", "Title", "Artist", hash = "f".repeat(32)).details(owner)
    )
    private fun search(
        current: (Platform) -> String? = { account },
        qq: suspend (String, String, Int) -> QqResult = { _, _, _ -> error("Unexpected QQ read") },
        kg: suspend (String, String?) -> Pair<List<SourceTrackDetails>, String?> =
            { _, _ -> error("Unexpected KuGou read") },
        spotify: suspend (String, String) -> JsonObject = { _, _ -> error("Unexpected Spotify read") }
    ) = UnifiedSearch(current, qq, kg, spotify)

    private suspend fun failure(reason: UnifiedSearchFailure, read: suspend () -> Unit) {
        val error = runCatching { read() }.exceptionOrNull()
        assertTrue(error is UnifiedSearchError)
        assertEquals(reason, (error as UnifiedSearchError).reason)
        assertNull(error.cause)
        assertFalse(error.message.orEmpty().contains("private"))
    }

    @Test fun noQueryOrLocalSourceDoesNotTouchSessions() = runBlocking {
        val source = search(current = { error("Unexpected account lookup") })
        assertTrue(source.songs(Platform.LOCAL, account, "demo").isEmpty())
        assertTrue(source.songs(Platform.SPOTIFY, account, "  ").isEmpty())
    }

    @Test fun oldOrDisabledLoginCannotRead() = runBlocking {
        failure(UnifiedSearchFailure.CHANGED) { search().songs(Platform.QQ, "other", "demo") }
        failure(UnifiedSearchFailure.LOGIN) {
            search(current = { null }).songs(Platform.SPOTIFY, account, "demo")
        }
    }

    @Test fun qqKeepsPlaybackMetadataAndUsesOneBasedPages() = runBlocking {
        val pages = mutableListOf<Int>()
        val source = search(qq = { owner, term, page ->
            assertEquals(account, owner)
            assertEquals("demo", term)
            pages.add(page)
            QqResult(tracks = listOf(track, track, track.copy(remoteId = "")), more = page == 1)
        })
        val first = source.page(Platform.QQ, account, "  demo ")
        assertSame(track, first.songs.single().qq)
        assertEquals("2", first.next)
        assertNull(source.page(Platform.QQ, account, "demo", first.next).next)
        assertEquals(listOf(1, 2), pages)
    }

    @Test fun completeOverlapDoesNotHideTheNextSearchPage() = runBlocking {
        val requests = mutableListOf<Int>()
        val source = search(qq = { _, _, page ->
            requests.add(page)
            val row = if (page < 3) track else track.copy(remoteId = "later")
            QqResult(tracks = listOf(row), more = page < 3)
        })
        var slice = UnifiedPageSlice()
        repeat(3) {
            slice = slice.appendSearch(source.page(Platform.QQ, account, "demo", slice.next))
        }
        assertEquals(listOf(1, 2, 3), requests)
        assertEquals(listOf(track.remoteId, "later"), slice.rows.map { it.key })
        assertNull(slice.next)
    }

    @Test fun emptyOrUnavailableKugouPagesKeepProgressButCursorCyclesStop() = runBlocking {
        val item = kg(account)
        val hidden = item.copy(access = TrackAccessInfo(playable = false))
        val source = search(kg = { _, cursor ->
            when (cursor) {
                null -> emptyList<SourceTrackDetails>() to "a"
                "a" -> listOf(hidden) to "b"
                "b" -> listOf(item) to "a"
                else -> error("Unexpected cursor")
            }
        })
        var slice = UnifiedPageSlice()
        for (cursor in listOf(null, "a", "b")) {
            assertEquals(cursor, slice.next)
            slice = slice.appendSearch(source.page(Platform.KUGOU, account, "demo", cursor))
        }
        assertSame(item, slice.rows.single().kg)
        assertNull(slice.next)
    }

    @Test fun rejectMixedAndLateAccountResults() = runBlocking {
        val mixed = search(kg = { _, _ -> listOf(kg(account), kg("another")) to null })
        failure(UnifiedSearchFailure.CHANGED) { mixed.songs(Platform.KUGOU, account, "demo") }
        var active = account
        val late = search(current = { active }, qq = { _, _, _ ->
            active = "next"
            QqResult(tracks = listOf(track))
        })
        failure(UnifiedSearchFailure.CHANGED) { late.songs(Platform.QQ, account, "demo") }
    }

    @Test fun kugouForwardsOpaqueCursorOnlyOnceWhenItRepeats() = runBlocking {
        val cursors = mutableListOf<String?>()
        val item = kg(account)
        val source = search(kg = { _, cursor ->
            cursors.add(cursor)
            listOf(item.copy(access = TrackAccessInfo(playable = false)), item, item) to "page-2"
        })
        val first = source.page(Platform.KUGOU, account, "demo")
        assertSame(item, first.songs.single().kg)
        assertNull(source.page(Platform.KUGOU, account, "demo", first.next).next)
        assertEquals(listOf(null, "page-2"), cursors)
    }

    @Test fun spotifyUsesFixedOffsetsAndIgnoresReturnedUrlAndUnavailableRows() = runBlocking {
        val requests = mutableListOf<String>()
        val uri = "spotify:track:0123456789abcdefghijkl"
        val item = """{"uri":"$uri","name":"Demo"}"""
        val source = search(spotify = { _, path ->
            requests.add(path)
            decodeResponse("""{"tracks":{"items":[$item,$item,
              {"uri":"spotify:track:1123456789abcdefghijkl","name":"Hidden","is_playable":false}],
              "next":"https://example.invalid/private"}}""")
        })
        val first = source.page(Platform.SPOTIFY, account, "a&b")
        assertEquals(uri, first.songs.single().spotify?.uri)
        assertEquals("10", first.next)
        source.page(Platform.SPOTIFY, account, "a&b", first.next)
        assertNull(source.page(Platform.SPOTIFY, account, "a&b", "990").next)
        assertEquals(listOf(0, 10, 990).map { "/search?q=a%26b&type=track&limit=10&offset=$it" }, requests)
    }

    @Test fun malformedPageIsNotAnEmptyResult() = runBlocking {
        val source = search(spotify = { _, _ -> decodeResponse("""{"tracks":{"offset":10,"items":[]}}""") })
        failure(UnifiedSearchFailure.FAILED) { source.songs(Platform.SPOTIFY, account, "demo") }
        failure(UnifiedSearchFailure.FAILED) { source.page(Platform.SPOTIFY, account, "demo", "9") }
    }

    @Test fun serviceErrorsAreDistinctAndSafeToDisplay() = runBlocking {
        assertEquals(UnifiedSearchFailure.DENIED, searchFailure(NeedPermission()))
        val source = search(
            qq = { _, _, _ -> throw QQServiceError(http = 429) },
            kg = { _, _ -> throw SourceOperationException("AUTH_REQUIRED", "private") },
            spotify = { _, _ -> throw HttpError(403, null) }
        )
        failure(UnifiedSearchFailure.BUSY) { source.songs(Platform.QQ, account, "demo") }
        failure(UnifiedSearchFailure.LOGIN) { source.songs(Platform.KUGOU, account, "demo") }
        failure(UnifiedSearchFailure.DENIED) { source.songs(Platform.SPOTIFY, account, "demo") }
        failure(UnifiedSearchFailure.NETWORK) {
            search(qq = { _, _, _ -> throw IOException("private") }).songs(Platform.QQ, account, "demo")
        }
    }

    @Test fun cancellationIsNotAnEmptyPageOrProviderFailure() = runBlocking {
        val source = search(spotify = { _, _ -> throw CancellationException("cancelled") })
        val error = runCatching { source.songs(Platform.SPOTIFY, account, "demo") }.exceptionOrNull()
        assertTrue(error is CancellationException)

        var reads = 0
        val late = search(current = { reads++; account }, qq = { _, _, _ ->
            currentCoroutineContext().cancel()
            QqResult(tracks = listOf(track))
        })
        val request = async { late.songs(Platform.QQ, account, "demo") }
        assertTrue(runCatching { request.await() }.exceptionOrNull() is CancellationException)
        assertEquals(1, reads)
    }
}
