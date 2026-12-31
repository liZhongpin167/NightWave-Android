package io.github.lizhongpin167.nightwave.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MigrationIndex15Test {
    private val song = Recording("木桥", "林北、江南", "小岛", 193_000)
    private val saved = Pick("ABC", song)
    private fun index(vararg rows: Pick) = MigrationIndex(rows.toList()) { it.lowercase() }

    @Test fun normalizedCreditsAndTimeFindTheOriginalTargetPick() {
        val guest = song.copy(title = " 木桥 （Feat. 江南） ", artists = "林北", ms = 195_000)
        val target = index(saved, saved, saved.copy(key = "abc"))
        assertEquals(saved, target.lookup(guest))
        assertEquals(saved, target.lookup(song.copy(artists = "江南 / 林北")))
        assertNull(target.lookup(guest.copy(ms = 195_001)))
        assertNull(target.lookup(song.copy(artists = "林北")))
        assertNull(target.lookup(song.copy(title = "木桥 (Live)")))
        assertNull(target.lookup(song.copy(album = "小岛演唱会")))
    }

    @Test fun exactRowsWithoutAnAlbumRemainPresentButOnlyWhenUnambiguous() {
        val bare = saved.copy(song = song.copy(album = ""))
        assertEquals(bare, index(bare).lookup(bare.song))
        assertNull(index(bare).lookup(bare.song.copy(ms = song.ms + 1)))
        assertNull(index(bare, bare.copy(key = "DEF")).lookup(bare.song))
    }

    @Test fun competingIdsKeepUnknownDurationsAndAllowAnExactAlbumToBreakATie() {
        val other = Pick("DEF", song.copy(ms = 0))
        assertNull(index(saved, other).lookup(song))
        assertNull(index(other, saved).lookup(song))
        val compilation = other.copy(song = song.copy(album = "合集"))
        assertEquals(saved, index(compilation, saved).lookup(song.copy(ms = 193_500)))
    }

    @Test fun conflictingProviderIdsAreExcludedBeforeGroupingByTitle() {
        val conflict = Pick("abc", song.copy(title = "雪山"))
        for (target in listOf(index(saved, conflict, saved), index(conflict, saved))) {
            assertNull(target.lookup(song))
            assertNull(target.lookup(conflict.song))
            assertTrue(target.contains(Pick("AbC", song.copy(title = "其他"))))
        }
    }

    @Test fun invalidKeysAndUnusableMetadataCannotBecomeExactHits() {
        for (bad in listOf(saved.copy(key = "null"), saved.copy(key = " ABC "),
            saved.copy(song = song.copy(artists = "未知歌手")), saved.copy(song = song.copy(ms = 0)))) {
            assertNull(index(bad).lookup(bad.song))
        }
        assertNull(index().lookup(song))
    }

    @Test fun afterSearchMembershipUsesOnlyTheProviderKeyOrExactSong() {
        val target = index(saved)
        val rounded = song.copy(ms = 193_500)
        assertTrue(target.contains(Pick("abc", rounded)))
        assertTrue(target.contains(Pick("other", song)))
        assertFalse(target.contains(Pick("other", rounded)))
        assertFalse(MigrationIndex(listOf(saved)) { it }.contains(Pick("abc", rounded)))
    }
}
