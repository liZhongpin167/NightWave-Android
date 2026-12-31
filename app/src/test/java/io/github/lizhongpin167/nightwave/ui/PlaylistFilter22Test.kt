package io.github.lizhongpin167.nightwave.ui

import org.junit.Assert.*
import org.junit.Test

class PlaylistFilter22Test {
    @Test fun firstTwoEditsInOneFrameDoNotScrollTheOriginalPlaylist() {
        val filter = PlaylistFilter().apply { toggle() }
        assertFalse(filter.edit(filter.editor, "", "n"))
        assertFalse(filter.edit(filter.editor, "", "ni"))
        assertEquals("ni", filter.query)
        assertTrue(filter.edit(filter.editor, "ni", "night"))
        assertFalse(filter.edit(filter.editor, "night", "night "))
        assertFalse(filter.edit(filter.editor, "night ", ""))
        assertTrue(filter.expanded)
        assertEquals("", filter.query)
    }

    @Test fun aClosingEditorCannotClearOrReplaceTheReopenedTerm() {
        val filter = PlaylistFilter().apply { toggle() }
        val old = filter.editor
        filter.change("first")
        filter.close()
        filter.toggle()
        filter.change("second")
        assertFalse(filter.edit(old, "first", ""))
        assertFalse(filter.edit(old, "first", "late"))
        assertEquals("second", filter.query)
    }

    @Test fun aPasteCannotSplitAnEmojiAtTheSearchLimit() {
        val filter = PlaylistFilter().apply { toggle() }
        val prefix = "a".repeat(119)
        filter.change(prefix + "🎵hello")
        assertEquals(prefix, filter.query)
        filter.change(prefix.drop(1) + "🎵hello")
        assertEquals(prefix.drop(1) + "🎵", filter.query)
    }

    @Test fun aPageReturningDuringExitKeepsTheButtonAttached() {
        val filter = PlaylistFilter()
        assertFalse(filter.attached)
        filter.attach()
        filter.attach()
        filter.detach()
        assertTrue(filter.attached)
        filter.detach()
        assertFalse(filter.attached)
    }
}
