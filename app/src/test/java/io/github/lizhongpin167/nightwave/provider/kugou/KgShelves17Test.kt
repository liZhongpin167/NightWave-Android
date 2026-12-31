package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.*
import com.musicone.source.sdk.SourceLibrarySection.*
import com.musicone.source.sdk.SourceSessionStatus.*
import com.musicone.source.kugou.KgSourceFailure
import com.musicone.source.kugou.KgSourceFault
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KgShelves17Test {
    @get:Rule val tmp = TemporaryFolder()
    private val owner = "ownerAlpha"
    private val song = SourceCollection(TrackIdentity("com.musicone.source.kugou", owner, "cloudlist:399"),
        "kugou-cloudlist:399", "Night", subtitle = "Wave", count = 71,
        artwork = SourceArtwork("https://imge.kugou.com/500/cover.jpg"),
        accountFavorites = true, payload = SourcePayload("opaque", 1, "sensitive-payload"))
    private val snapshot = mapOf(FAVORITE_TRACKS to listOf(song))
    private fun session(status: SourceSessionStatus, who: String? = owner) =
        SourceAccountState(status, who?.let { SourceAccount(it, "station") }, 5)

    @Test fun onlyExplicitExpiredStateIsExpiry() {
        assertEquals(KgSessionCheck.CURRENT, checkKgSession(owner, session(AUTHENTICATED)))
        assertEquals(KgSessionCheck.EXPIRED, checkKgSession(owner, session(EXPIRED)))
        assertEquals(KgSessionCheck.DETACHED, checkKgSession(owner, session(GUEST, null)))
        assertEquals(KgSessionCheck.DETACHED, checkKgSession(owner, session(AUTHENTICATED, "other")))
        assertEquals(KgSessionCheck.DETACHED, checkKgSession(owner, session(EXPIRED, "other")))
        assertEquals(KgSessionCheck.UNKNOWN, checkKgSession(owner, null))
        assertEquals(KgSessionCheck.UNKNOWN, checkKgSession(owner, session(AUTHENTICATED, null)))
        assertEquals(KgLibraryIssue.SESSION, libraryIssue(SourceOperationException("AUTH_REQUIRED", "ignored")))
    }

    @Test fun classifiedErrorsAreBoundedAndDoNotTrustUnrelatedText() {
        assertEquals(KgLibraryIssue.DNS, libraryIssue(IOException(UnknownHostException())))
        assertEquals(KgLibraryIssue.TIMEOUT, libraryIssue(SocketTimeoutException()))
        assertEquals(KgLibraryIssue.TLS, libraryIssue(SSLException("test")))
        assertEquals(KgLibraryIssue.NETWORK, libraryIssue(IOException()))
        assertEquals(KgLibraryIssue.RESPONSE, libraryIssue(IllegalArgumentException("429 login")))
        assertEquals(KgLibraryIssue.DENIED, libraryIssue(KgSourceFailure(KgSourceFault.DENIED)))
        assertEquals(KgLibraryIssue.LIMIT, libraryIssue(KgSourceFailure(KgSourceFault.LIMIT)))
        assertEquals(KgLibraryIssue.VERIFY, libraryIssue(KgSourceFailure(KgSourceFault.VERIFY)))
    }

    private fun projected(load: (SourceLibrarySection) -> List<SourceCollection>): KgDirectorySnapshot =
        SourceLibrarySection.entries.associateWith { part -> runCatching { load(part) } }

    @Test fun oneSharedRefreshAndExactlyFourCategoryReads() = runBlocking {
        var calls = 0
        val published = mutableListOf<SourceLibrarySection>()
        val result = readKgShelves(owner, { true }, { calls++; projected { emptyList() } }) {
            part, _ -> published.add(part)
        }
        assertEquals(1, calls)
        assertEquals(SourceLibrarySection.entries.toSet(), published.toSet())
        assertTrue(result.isEmpty())
    }

    @Test fun directoryFailureDoesNotRetryOncePerCategory() = runBlocking {
        for (fault in listOf(IOException(), KgSourceFailure(KgSourceFault.LIMIT),
            KgSourceFailure(KgSourceFault.VERIFY), IllegalArgumentException())) {
            var count = 0
            val result = readKgShelves(owner, { true }, { count++; throw fault }) { _, _ -> fail() }
            assertEquals(1, count)
            assertEquals(4, result.size)
            assertTrue(result.values.all { it == libraryIssue(fault) })
        }
    }

    @Test fun partialRefreshKeepsOnlyFailedSectionsAndEmptyReallyClears() = runBlocking {
        val cache = KgShelfCache(tmp.root)
        cache.restore(owner) { true }
        var rows: KgShelves = snapshot + (SAVED_COLLECTIONS to listOf(song.copy(accountFavorites = false)))
        val failures = readKgShelves(owner, { true }, { projected { part ->
            if (part == FAVORITE_TRACKS) throw SocketTimeoutException()
            emptyList()
        } }) { part, next -> rows = rows + (part to next) }
        assertEquals(mapOf(FAVORITE_TRACKS to KgLibraryIssue.TIMEOUT), failures)
        assertTrue(cache.save(owner, rows) { true })
        val restored = KgShelfCache(tmp.root).restore(owner) { true }
        assertEquals("Night", restored.getValue(FAVORITE_TRACKS).single().title)
        assertTrue(restored.getValue(SAVED_COLLECTIONS).isEmpty())
    }

    @Test fun cancellationAndAccountChangePublishNothing() = runBlocking {
        var active = true
        readKgShelves(owner, { active }, { active = false; projected { listOf(song) } }) { _, _ -> fail() }
        val result = readKgShelves("another", { true }, { projected { listOf(song) } }) { _, _ -> fail() }
        assertTrue(result.values.all { it == KgLibraryIssue.SESSION })
        try {
            readKgShelves(owner, { true }, { throw CancellationException() }) { _, _ -> fail() }
            fail()
        } catch (_: CancellationException) { }
    }

    @Test fun restartRestoresOnlyDisplayFieldsAndNoSignedUri() {
        val cache = KgShelfCache(tmp.root)
        assertTrue(cache.restore(owner) { true }.isEmpty())
        val album = song.copy(stableId = "kugou-album:45", artwork = SourceArtwork("https://imge.kugou.com/a.jpg?token=x"))
        assertTrue(cache.save(owner, snapshot + (SAVED_ALBUMS to listOf(album))) { true })
        val raw = File(tmp.root, "library.json").readText()
        for (secret in listOf("sensitive-payload", "token", owner)) assertFalse(raw.contains(secret))
        val saved = KgShelfCache(tmp.root).restore(owner) { true }
        val row = saved.getValue(FAVORITE_TRACKS).single()
        assertEquals(song.identity, row.identity)
        assertEquals(song.artwork.url, row.artwork.url)
        assertEquals(song.count, row.count)
        assertTrue(row.accountFavorites)
        assertFalse(row.owned)
        assertTrue(saved.getValue(SAVED_ALBUMS).single().artwork.url.isNullOrBlank())
    }

    @Test fun corruptFileIsAMissAndStaleWritesCannotReplaceTheLastSnapshot() {
        val cache = KgShelfCache(tmp.root)
        File(tmp.root, "library.json").writeText("{")
        assertTrue(cache.restore(owner) { true }.isEmpty())
        assertTrue(cache.save(owner, snapshot) { true })
        var reads = 0
        assertFalse(cache.save(owner, mapOf(FAVORITE_TRACKS to emptyList())) { ++reads == 1 })
        assertFalse(cache.save(owner, mapOf(FAVORITE_TRACKS to listOf(song.copy(
            identity = song.identity.copy(accountId = "other"))))) { true })
        assertEquals("Night", cache.restore(owner) { true }.getValue(FAVORITE_TRACKS).single().title)
    }

    @Test fun thumbnailSurvivesColdStartButIsRemovedOnLogout() {
        val cache = KgShelfCache(tmp.root)
        cache.restore(owner) { true }
        cache.save(owner, snapshot) { true }
        assertTrue(cache.keepCover(owner, song.stableId, "cover", { true }) { it.write(byteArrayOf(4, 5)) })
        val restarted = KgShelfCache(tmp.root)
        restarted.restore(owner) { true }
        assertArrayEquals(byteArrayOf(4,5), restarted.cover(owner, song.stableId)?.readBytes())
        assertNull(restarted.cover("other", song.stableId))
        restarted.forget(owner)
        assertNull(restarted.cover(owner, song.stableId))
        assertTrue(restarted.restore(owner) { true }.isEmpty())
        assertTrue(tmp.root.listFiles().orEmpty().isEmpty())
    }

    @Test fun switchingAccountsRejectsOldResults() {
        val cache = KgShelfCache(tmp.root)
        cache.restore(owner) { true }
        assertTrue(cache.save(owner, snapshot) { true })
        assertTrue(cache.restore("next") { true }.isEmpty())
        assertFalse(cache.save(owner, snapshot) { true })
        assertFalse(cache.keepCover(owner, song.stableId, "stale", { true }) { fail() })
        assertTrue(cache.restore(owner) { true }.isEmpty())
    }

    @Test fun upgradeProjectsExistingOwnerDirectoryWithoutMutatingTheSdkFile() {
        val old = tmp.newFolder("previous")
        val input = File(old, "account-42.json")
        val fixture = """{"schema":1,"account":"42","rows":[
            {"raw":{"listid":11,"type":0,"is_def":2,"name":"Liked","count":70,"pic":"//imge.kugou.com/{size}/a.jpg"},"version":3},
            {"raw":{"listid":22,"type":0,"is_def":0,"name":"Mine"},"version":7},
            {"raw":{"listid":33,"type":1,"is_def":0,"name":"Saved"},"version":8},
            {"raw":{"listid":44,"type":1,"is_def":0,"source":2,"musiclib_id":95,"name":"Album"},"version":9}]}"""
        input.writeText(fixture)
        val dir = tmp.newFolder("current")
        val cache = KgShelfCache(dir, old)
        val rows = cache.restore("42") { true }
        assertEquals(4, rows.size)
        assertEquals("https://imge.kugou.com/500/a.jpg", rows.getValue(FAVORITE_TRACKS).single().artwork.url)
        assertEquals("Mine", rows.getValue(CREATED_COLLECTIONS).single().title)
        assertEquals("Saved", rows.getValue(SAVED_COLLECTIONS).single().title)
        assertEquals("kugou-album:95", rows.getValue(SAVED_ALBUMS).single().stableId)
        assertEquals(fixture, input.readText())
        assertTrue(dir.listFiles().orEmpty().isEmpty())
        assertTrue(cache.save("42", mapOf(FAVORITE_TRACKS to emptyList())) { true })
        assertEquals(emptyList<SourceCollection>(), cache.restore("42") { true }[FAVORITE_TRACKS])
    }

    @Test fun oldDataMustMatchSchemaFileAndOwner() {
        val old = tmp.newFolder("old")
        val cache = KgShelfCache(tmp.newFolder("dir"), old)
        val input = File(old, "account-42.json")
        input.writeText("""{"schema":1,"account":"55","rows":[]}""")
        assertTrue(cache.restore("42") { true }.isEmpty())
        input.writeText("""{"schema":8,"account":"42","rows":[]}""")
        assertTrue(cache.restore("42") { true }.isEmpty())
        assertTrue(cache.restore("../42") { true }.isEmpty())
    }

    @Test fun repeatedRowsCollapseWithinEachSectionAndBadThumbnailDoesNotReplaceGoodOne() {
        val cache = KgShelfCache(tmp.root)
        cache.restore(owner) { true }
        assertTrue(cache.save(owner, mapOf(FAVORITE_TRACKS to listOf(song, song))) { true })
        assertEquals(1, cache.restore(owner) { true }.getValue(FAVORITE_TRACKS).size)
        assertTrue(cache.keepCover(owner, song.stableId, "first", { true }) { it.write(12) })
        assertFalse(cache.keepCover(owner, song.stableId, "bad", { true }) { throw IOException() })
        assertEquals(12, cache.cover(owner, song.stableId)?.readBytes()?.first()?.toInt())
    }
}
