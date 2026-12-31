package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.SourceEntityRef
import io.github.lizhongpin167.nightwave.ui.searchColumns
import org.junit.Assert.*
import org.junit.Test

class KgEntity14Test {
    private val artist = KgTarget.Detail(SourceEntityRef("artist:55", "A", "artist"))
    private val album = KgTarget.Detail(SourceEntityRef("album:88", "B", "album"))
    @Test fun returnRestoresPlayerAndOriginalPage() {
        val trail = KgTrail()
        val first = trail.push(artist, "kg:search", true, "", "a")!!
        first.expandedBio = true
        val second = trail.push(album, first.route, false, "", "b")!!
        assertTrue(kgArtistTravel(first, "kg:search"))
        assertFalse(kgArtistTravel(second, first.route))
        assertNull(trail.push(album, second.route, false, "", null))
        trail.pop(second.route)
        assertSame(second, trail.here(second.route))
        assertSame(first, trail.current)
        assertTrue(first.fromPlayer && first.expandedBio)
        assertEquals("kg:search", first.parent)
        assertNotNull(first.albums)
        assertNull(second.albums)
        trail.pop(first.route)
        assertNull(trail.current)
    }

    @Test fun cappedTrailReturnsToRootAndRejectsStaleTap() {
        val trail = KgTrail()
        repeat(25) {
            trail.push(if (it % 2 == 0) artist else album, trail.current?.route ?: "kg:list:1", it == 0, "", null)
        }
        assertNull(trail.push(artist, "kg:entity:2", false, "", null))
        repeat(15) { trail.pop(trail.current!!.route) }
        assertEquals("kg:list:1", trail.current!!.parent)
        assertTrue(trail.current!!.fromPlayer)
    }

    @Test fun cleanBioSkipsEmptyOrDuplicateName() {
        for (value in listOf(null, "", "  a ", "NULL", "<br>")) assertEquals("", kgDescription(value, "A"))
        assertEquals("A & B", kgDescription("<p>A &amp;<br/>B</p>", "B"))
    }

    @Test fun categoriesKeepIdentity() {
        fun row(kind: KgKind, id: Long) = KgItem("key", "A", "", children = KgQuery(kind, collection = id))
        assertEquals("55", (row(KgKind.ARTIST, 55).destination() as KgTarget.Detail).ref.kgId())
        assertEquals("album", (row(KgKind.ALBUM, 55).destination() as KgTarget.Detail).ref.kind)
        assertTrue(row(KgKind.PLAYLIST, 55).destination() is KgTarget.Playlist)
        assertNull(row(KgKind.CHART, 55).destination())
    }

    @Test fun sharedSearchBreakpoints() {
        assertEquals(1, searchColumns(400, true))
        assertEquals(4, searchColumns(600, true))
        assertEquals(3, searchColumns(600, false))
        assertEquals(6, searchColumns(1320, true))
    }
}
