package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.*
import com.musicone.source.sdk.SourceLibrarySection.*
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class KgDirectory19Test {
    private val owner = "test-owner"
    private val song = SourceCollection(TrackIdentity("com.musicone.source.kugou", owner, "cloudlist:2"),
        "kugou-cloudlist:2", "fixture", count = 4, accountFavorites = true)

    @Test fun profileScheduleIsBoundedAcrossRestarts() {
        val now = 90_000_000L
        assertTrue(kgProfileDue(now, 0, 0))
        assertFalse(kgProfileDue(now, now-299_999L, 0))
        assertTrue(kgProfileDue(now, now-300_000L, 0))
        assertFalse(kgProfileDue(now, now-400_000L, now-21_599_999L))
        assertTrue(kgProfileDue(now, now-21_600_000L, now-21_600_000L))
        assertTrue(kgProfileDue(now, now+1, now+1))
    }

    @Test fun brokenCreatedSectionDoesNotHideHeartsOrAlbums() = runBlocking {
        val old = listOf(song.copy(stableId = "kugou-cloudlist:1", accountFavorites = false))
        var visible: KgShelves = mapOf(CREATED_COLLECTIONS to old)
        var requests = 0
        val issues = readKgShelves(owner, { true }, {
            requests++
            mapOf(CREATED_COLLECTIONS to Result.failure(IOException()),
                FAVORITE_TRACKS to Result.success(listOf(song)), SAVED_ALBUMS to Result.success(emptyList()),
                SAVED_COLLECTIONS to Result.success(emptyList()))
        }) { section, list -> visible = visible + (section to list) }
        assertEquals(1, requests)
        assertEquals(4, visible.size)
        assertEquals(4, visible.getValue(FAVORITE_TRACKS).single().count)
        assertEquals(old, visible[CREATED_COLLECTIONS])
        assertEquals(mapOf(CREATED_COLLECTIONS to KgLibraryIssue.NETWORK), issues)
    }

    @Test fun missingSectionIsNotAnExplicitEmptySection() = runBlocking {
        val changed = mutableSetOf<SourceLibrarySection>()
        val issues = readKgShelves(owner, { true }, {
            mapOf(FAVORITE_TRACKS to Result.success(emptyList()))
        }) { section, _ -> changed.add(section) }
        assertEquals(setOf(FAVORITE_TRACKS), changed)
        assertEquals(3, issues.size)
        assertTrue(issues.values.all { it == KgLibraryIssue.RESPONSE })
    }

    @Test fun cancelledProjectionDoesNotTurnIntoNetworkFailure() = runBlocking {
        try {
            readKgShelves(owner, { true }, {
                SourceLibrarySection.entries.associateWith { Result.failure(CancellationException()) }
            }) { _, _ -> fail() }
            fail()
        } catch (_: CancellationException) { }
    }
}
