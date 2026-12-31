package io.github.lizhongpin167.nightwave.sync

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import org.junit.Assert.assertEquals
import org.junit.Test

class MigrationScale15Test {
    private suspend fun preview(
        source: List<Pick>,
        target: List<Pick>,
        expectedSearches: List<Recording> = emptyList()
    ): List<MigrationRow> {
        val searches = mutableListOf<Recording>()
        val session = MigrationSession(
            current = { true },
            readSource = { source },
            readTarget = { target },
            find = { song, _ -> searches += song; emptyList() },
            lane = Mutex(),
            intervalMs = 0
        )
        val plan = session.preview()
        assertEquals(expectedSearches, searches)
        assertEquals(0, plan.ready)
        return plan.rows
    }

    @Test fun thousandsOfExactHitsKeepSourceOrderWithoutAnySearch() = runBlocking {
        val source = List(4096) { i ->
            Pick("qq-$i", Recording("Track $i", "North", "Map", 202_000))
        }
        val target = source.mapIndexed { i, pick -> Pick("kg-$i", pick.song) }
        val rows = preview(source, target.reversed())

        assertEquals(source.size, rows.size)
        source.forEachIndexed { i, pick ->
            assertEquals(MigrationRow(pick, MigrationStatus.PRESENT, target[i]), rows[i])
        }
    }

    @Test fun widthAndCaseDifferencesResolveToTheSavedPickWithoutSearch() = runBlocking {
        val from = Pick("qq-1", Recording("Ｐａｐｅｒ　Ｂｏａｔ　２", "ＮＯＲＴＨ、南", "Ｍａｐ　Ｌｉｖｅ", 202_000))
        val saved = Pick("kg-7", Recording("Paper Boat 2", "南 / North", "Map Live", 202_500))
        val rows = preview(listOf(from), listOf(saved))

        assertEquals(MigrationRow(from, MigrationStatus.PRESENT, saved), rows.single())
    }

    @Test fun onlyRemixesNeedSearchWhenTheOriginalIsAlreadySaved() = runBlocking {
        val original = Pick("qq-1", Recording("Paper Boat", "North", "Map", 202_000))
        val byTitle = Pick("qq-2", original.song.copy(title = "Paper Boat (Remix)"))
        // Same title, credits and duration as the original: only the album distinguishes this cut.
        val byAlbum = Pick("qq-3", original.song.copy(album = "Map Ｒｅｍｉｘ"))
        val saved = Pick("kg-1", original.song)
        val rows = preview(
            listOf(byTitle, original, byAlbum), listOf(saved),
            expectedSearches = listOf(byTitle.song, byAlbum.song)
        )

        assertEquals(listOf(
            MigrationRow(byTitle, MigrationStatus.MISSING),
            MigrationRow(original, MigrationStatus.PRESENT, saved),
            MigrationRow(byAlbum, MigrationStatus.MISSING)
        ), rows)
    }
}
