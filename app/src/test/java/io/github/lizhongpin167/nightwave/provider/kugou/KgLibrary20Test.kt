package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.*
import com.musicone.source.sdk.SourceLibrarySection.*
import java.io.File
import kotlinx.coroutines.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KgLibrary20Test {
    @get:Rule val tmp = TemporaryFolder()
    private val owner = "account-a"
    private val source = "com.musicone.source.kugou"
    private fun favorites(version: Long = 1, count: Int = 1) =
        SourceCollection(TrackIdentity(source, owner, "cloudlist:42"), "kugou-cloudlist:42", "Liked",
            count = count, accountFavorites = true, payload = SourcePayload("kugou.collection", 1,
                """{"list_ver":$version,"count":$count}"""))
    private val album = SourceCollection(TrackIdentity(source, owner, "album:12"), "kugou-album:12", "Album")
    private val session = SourceAccountState(SourceSessionStatus.AUTHENTICATED, SourceAccount(owner, "A"), 1L)
    private fun song(letter: String) =
        requireNotNull(KgItem("id", "test", "artist", hash = letter.repeat(32)).details(owner))

    @Test fun corruptedSectionIsAbsentButHealthyAndEmptySectionsSurvive() {
        val cache = KgShelfCache(tmp.root)
        cache.restore(owner) { true }
        assertTrue(cache.save(owner, mapOf(FAVORITE_TRACKS to listOf(favorites()),
            SAVED_ALBUMS to listOf(album), CREATED_COLLECTIONS to emptyList())) { true })
        val file = File(tmp.root, "library.json")
        val root = JSONObject(file.readText())
        root.getJSONArray(SAVED_ALBUMS.name).put(JSONObject().put("id", "broken").put("title", "bad"))
        file.writeText(root.toString())
        val restored = cache.restore(owner) { true }
        assertEquals(setOf(FAVORITE_TRACKS, CREATED_COLLECTIONS), restored.keys)
        assertEquals("Liked", restored.getValue(FAVORITE_TRACKS).single().title)
        assertTrue(restored.getValue(CREATED_COLLECTIONS).isEmpty())
        assertTrue(cache.restore("another") { true }.isEmpty())
    }

    @Test fun blockedNotificationsCoalesceAndLogoutDiscardsThem() {
        val changes = KgShelfChanges()
        changes.offer(setOf(SAVED_ALBUMS))
        assertNull(changes.take(blocked = true))
        changes.offer(setOf(SAVED_ALBUMS, FAVORITE_TRACKS))
        assertNull(changes.take(blocked = true))
        assertEquals(setOf(SAVED_ALBUMS, FAVORITE_TRACKS), changes.take(blocked = false))
        assertNull(changes.take(blocked = false))
        changes.offer(setOf(CREATED_COLLECTIONS))
        changes.clear()
        assertNull(changes.take(blocked = false))
    }

    @Test fun favoriteEventLeavesUnrelatedAlbumWarmupAlone() {
        val rows = mapOf(FAVORITE_TRACKS to listOf(favorites()), SAVED_ALBUMS to listOf(album))
        assertEquals(setOf(favorites().stableId), kgChangedShelves(rows, rows, notified = true))
        assertTrue(kgChangedShelves(rows, rows, notified = false).isEmpty())
        assertEquals(setOf(favorites().stableId), kgChangedShelves(rows,
            mapOf(FAVORITE_TRACKS to listOf(favorites(2))), notified = false))
        assertEquals(setOf(album.stableId), kgChangedShelves(rows,
            mapOf(SAVED_ALBUMS to emptyList()), notified = true))
    }

    @Test fun cancelledSharedWarmupReleasesSpinnerAndOffersRetry() = runBlocking {
        val page = KgPageRequest()
        val shared = CompletableDeferred<Unit>()
        var retries = 0
        page.start(this, { retries++ }) { shared.await() }
        yield()
        assertTrue(page.loading)
        shared.cancel()
        yield()
        assertFalse(page.loading)
        assertEquals(1, retries)
        page.start(this, { fail() }) { }
        yield()
        assertFalse(page.loading)
    }

    @Test fun closingAndReopeningSamePageKeepsNewSpinnerDespiteOldFinally() = runBlocking {
        val page = KgPageRequest()
        val old = CompletableDeferred<Unit>()
        val fresh = CompletableDeferred<Unit>()
        page.start(this, { fail() }) { withContext(NonCancellable) { old.await() } }
        yield()
        page.cancel()
        page.start(this, { fail() }) { fresh.await() }
        old.complete(Unit)
        yield()
        yield()
        assertTrue(page.loading)
        fresh.complete(Unit)
        yield()
        assertFalse(page.loading)
    }

    @Test fun concurrentDisplayReadsShareOneCompleteIndexAndMatchQualityAliases() = runBlocking {
        val index = KgDisplayLikes()
        val shared = CompletableDeferred<Unit>()
        val a = song("A")
        val other = "B".repeat(32)
        val alias = a.copy(track = a.track.copy(opaqueData = mapOf(
            "qualityIds" to """{"STANDARD":"${a.track.identity.remoteId}","EXHIGH":"$other"}""")))
        var pages = 0
        suspend fun read(row: SourceTrackDetails) = index.contains(row, { session }, { favorites() }) { _, _ ->
            pages++
            shared.await()
            SourcePage(listOf(song("B")), null)
        }
        val first = async(start = CoroutineStart.UNDISPATCHED) { read(alias) }
        val second = async(start = CoroutineStart.UNDISPATCHED) { read(a) }
        shared.complete(Unit)
        assertTrue(first.await())
        assertFalse(second.await())
        assertEquals(1, pages)
    }

    @Test fun versionRevisionAndExplicitInvalidationEachDiscardMembership() = runBlocking {
        val index = KgDisplayLikes()
        var current = session
        var version = 1L
        var pages = 0
        suspend fun read() = index.contains(song("A"), { current }, { favorites(version) }) { _, _ ->
            pages++
            SourcePage(listOf(song(if (pages == 1) "A" else "B")), null)
        }
        assertTrue(read())
        assertTrue(read())
        version++
        assertFalse(read())
        current = session.copy(revision = 2L)
        assertFalse(read())
        index.invalidate()
        assertFalse(read())
        assertEquals(4, pages)
        version = 0L
        assertFalse(read())
        assertFalse(read())
        assertEquals(6, pages)
    }

    @Test fun partialPageOrAccountSwitchIsNeverReportedAsAbsent() = runBlocking {
        val index = KgDisplayLikes()
        var current = session
        suspend fun read(change: () -> Unit) = index.contains(song("B"), { current }, { favorites() }) { _, _ ->
            change()
            SourcePage(listOf(song("A")), null)
        }
        assertTrue(runCatching { index.contains(song("B"), { current }, { favorites(count = 2) }) { _, _ ->
            SourcePage(listOf(song("A")), null)
        } }.isFailure)
        assertTrue(runCatching { read { current = session.copy(account = SourceAccount("other", "B")) } }.isFailure)
        current = session
        assertTrue(runCatching { read { index.invalidate() } }.isFailure)
        assertFalse(read { })
    }
}
