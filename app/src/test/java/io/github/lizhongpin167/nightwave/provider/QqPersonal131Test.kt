package io.github.lizhongpin167.nightwave.provider.qq

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

/** Regressions for the panels that displayed a single generic library failure in 130.
 * All fixtures are synthetic. No QQ accounts, cookies or live requests. */
class QqPersonal131Test {
    private fun page(group: QqGroup, json: String) = runBlocking {
        readPersonal(group, "test-only", { _, _, _ -> JSONObject(json) }, { error("unexpected playlist") })
    }

    @Test fun emptyArtistsWithExplicitEndDoNotRequireAnArray() {
        assertTrue(page(QqGroup.ARTISTS, """{"HasMore":false}""").artists.isEmpty())
    }

    @Test fun emptyAlbumsWithExplicitEndDoNotRequireAnArray() {
        assertTrue(page(QqGroup.ALBUMS, """{"hasmore":0}""").albums.isEmpty())
        assertTrue(page(QqGroup.ALBUMS, """{"total":0}""").albums.isEmpty())
    }

    @Test fun anUnknownNonemptyArrayIsNotAnEmptyLibrary() {
        val old = QqShelf(artists = listOf(QqCard("old", "Existing")))
        for (payload in listOf("""{"HasMore":false,"unknown":[{"MID":"new"}]}""",
            """{"Total":0,"unknown":[{"MID":"new"}]}""")) {
            val failure = assertThrows(QqPanelFailure::class.java) {
                page(QqGroup.ARTISTS, payload)
            }
            assertEquals(QqProblem.FORMAT, failure.issue.problem)
            val shelf = old.withPanel(QqGroup.ARTISTS, failure.partial, failure.issue)
            assertEquals(old.artists, shelf.artists)
            assertTrue(QqGroup.ARTISTS in shelf.missing)
        }
    }

    @Test fun emptyStillRequiresEvidence() {
        for (payload in listOf("{}", """{"v_list":"invalid","total":0}""", """{"retCode":1,"total":0}""",
            """{"hasmore":0,"total":2}""", """{"v_list":[{}]}""")) {
            assertThrows(payload, IOException::class.java) { page(QqGroup.ALBUMS, payload) }
        }
    }

    @Test fun bothKnownAlbumSurfacesMapToCards() {
        assertEquals("abc", page(QqGroup.ALBUMS,
            """{"albumlist":[{"albummid":"abc","albumname":"Album"}],"totalalbum":1}""").albums.single().id)
        assertEquals("abc", page(QqGroup.ALBUMS,
            """{"v_list":[{"albumMid":"abc","albumName":"Album"}],"total":1}""").albums.single().id)
    }

    @Test fun partialArtistPageIsNotACompleteSnapshot() {
        assertThrows(IOException::class.java) { page(QqGroup.ARTISTS,
            """{"List":[{"MID":"artist","Name":"Artist"},{}],"Total":2}""") }
    }

    @Test fun missingTitleDoesNotDiscardAValidIdentity() {
        assertEquals("artist", page(QqGroup.ARTISTS, """{"List":[{"MID":"artist"}],"Total":1}""").artists.single().id)
        assertEquals(28L, page(QqGroup.ALBUMS, """{"v_list":[{"id":28}],"total":1}""").albums.single().numericId)
    }

    @Test fun aDuplicateAtTheBoundaryDoesNotHideLaterPages() = runBlocking {
        val offsets = mutableListOf<Int>()
        val result = readPersonal(QqGroup.ARTISTS, "test-only", { _, _, args ->
            val i = args.getInt("From")
            offsets.add(i)
            val items = when(i) {
                0 -> """[{"MID":"a","Name":"Artist A"},{"MID":"b","Name":"Artist B"}]"""
                2 -> """[{"MID":"b","Name":"Artist B"}]"""
                3 -> """[{"MID":"c","Name":"Artist C"}]"""
                else -> error("unexpected offset")
            }
            JSONObject("""{"Total":4,"List":$items}""")
        }, { null })
        assertEquals(listOf(0, 2, 3), offsets)
        assertEquals(listOf("a", "b", "c"), result.artists.map { it.id })
    }

    private fun stoppedAfter(vararg replies: String): QqPanelFailure {
        var calls = 0
        val failure = assertThrows(QqPanelFailure::class.java) {
            runBlocking {
                readPersonal(QqGroup.ARTISTS, "test-only", { _, _, _ ->
                    assertTrue("unexpected extra page", calls < replies.size)
                    JSONObject(replies[calls++])
                }, { null })
            }
        }
        assertEquals(replies.size, calls)
        assertEquals(QqProblem.INCOMPLETE, failure.issue.problem)
        return failure
    }

    @Test fun contradictoryCountsStopAfterKeepingTheUsableRows() {
        for (payload in listOf(
            """{"Total":0,"List":[{"MID":"a"}]}""",
            """{"Total":1,"HasMore":true,"List":[{"MID":"a"}]}""",
            """{"Total":3,"HasMore":false,"List":[{"MID":"a"}]}""",
            """{"Total":1,"total":3,"List":[{"MID":"a"}]}""",
            """{"HasMore":false,"hasmore":1,"List":[{"MID":"a"}]}"""
        )) {
            val failure = stoppedAfter(payload)
            assertEquals("a", failure.partial.artists.single().id)
            assertEquals(1, failure.issue.accepted)
        }
        val changed = stoppedAfter("""{"Total":3,"List":[{"MID":"a"}]}""",
            """{"Total":2,"List":[{"MID":"b"}]}""")
        assertEquals(1, changed.issue.offset)
        assertEquals(listOf("a", "b"), changed.partial.artists.map { it.id })
    }

    @Test fun reorderedPageCannotLoopEvenWhenMoreIsTrue() {
        val failure = stoppedAfter("""{"HasMore":true,"List":[{"MID":"a"},{"MID":"b"}]}""",
            """{"HasMore":true,"List":[{"MID":"b"},{"MID":"a"}]}""")
        assertEquals(2, failure.issue.offset)
        assertEquals(listOf("a", "b"), failure.partial.artists.map { it.id })
    }
}
