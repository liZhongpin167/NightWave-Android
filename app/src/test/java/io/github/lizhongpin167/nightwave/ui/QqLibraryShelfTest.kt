package io.github.lizhongpin167.nightwave.ui

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.music.model.MusicResourceId
import com.lladlam.melox.core.music.model.MusicSource
import io.github.lizhongpin167.nightwave.provider.qq.QqCard
import io.github.lizhongpin167.nightwave.provider.qq.QqGroup
import io.github.lizhongpin167.nightwave.provider.qq.QqScreen
import io.github.lizhongpin167.nightwave.provider.qq.QqShelf
import org.junit.Assert.*
import org.junit.Test

class QqLibraryShelfTest {
    private fun list(id: String, directory: Int = 0) =
        MusicPlaylistSummary(MusicResourceId(MusicSource.QQMusic, id), "Playlist", dirId = directory)

    @Test fun syntheticLikesDoNotInflateCreatedCount() {
        val liked = list("likes", 201)
        val owned = list("own")
        val shelf = QqShelf(lists = listOf(owned, liked), saved = listOf(list("saved"), list("other")),
            albums = listOf(QqCard("album", "Album")))
        val directory = QqDirectory(shelf.lists)
        val state = QqScreen(shelf = shelf)
        assertEquals(liked, directory.liked)
        assertEquals(listOf(owned), directory.mine)
        assertEquals(1, QqLibrarySection.MINE.count(state, directory))
        assertEquals(2, QqLibrarySection.SAVED.count(state, directory))
        assertEquals(1, QqLibrarySection.ALBUMS.count(state, directory))
        assertEquals(0, QqLibrarySection.ARTISTS.count(state, directory))
    }

    @Test fun partialRefreshDoesNotReportUnavailableCollectionsAsZero() {
        val directory = QqDirectory(emptyList())
        val loading = QqScreen(syncing = true)
        QqLibrarySection.entries.forEach { assertNull(it.count(loading, directory)) }
        val partial = QqScreen(shelf = QqShelf(missing = setOf(QqGroup.SAVED, QqGroup.ARTISTS),
            saved = listOf(list("cache"))))
        assertEquals(1, QqLibrarySection.SAVED.count(partial, directory))
        assertTrue(QqLibrarySection.SAVED.missing(partial))
        assertNull(QqLibrarySection.ARTISTS.count(partial, directory))
        assertEquals(0, QqLibrarySection.ALBUMS.count(partial, directory))
        assertFalse(QqLibrarySection.MINE.missing(partial))
        assertNull(QqLibrarySection.MINE.count(partial.copy(syncError = true), directory))
    }
}
