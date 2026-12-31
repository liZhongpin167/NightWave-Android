package io.github.lizhongpin167.nightwave.data

import android.content.Intent
import org.junit.Assert.*
import org.junit.Test

class LyricTagAccessTest {
    private val music = "primary:Music"
    private val roots = setOf(music, "$music/精选", "12AB-3456:Collection")

    @Test fun libraryGrantDenialIsTerminalAndDoesNotEscalate() {
        val requests = mutableListOf<Int>()
        assertFalse(persistTreeAccess(false) {
            requests += it
            throw SecurityException("read denied")
        })
        assertEquals(listOf(Intent.FLAG_GRANT_READ_URI_PERMISSION), requests)
    }

    @Test fun tagGrantNeverTreatsAReadFallbackAsWriteConsent() {
        val required = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val requests = mutableListOf<Int>()
        assertFalse(persistTreeAccess(true) { requests += it; throw SecurityException("write denied") })
        assertEquals(listOf(required), requests)
        assertFalse(persistTreeAccess(true) { throw IllegalArgumentException("not persistable") })
        assertTrue(persistTreeAccess(true) { assertEquals(required, it) })
    }

    @Test fun exactVolumeAndSubtreeBoundariesAreRequired() {
        assertEquals("$music/精选", tagRootFor("$music/精选/Track.flac", roots))
        assertEquals(music, tagRootFor("$music/Artist/Album/Track.flac", roots))
        for (bad in listOf(music, "primary:Music2/a.flac", "other:Music/a.flac", "primary:Downloads/a.flac",
            "$music/../a.mp3", "$music/./a.mp3", "$music//a.mp3", "$music/album\\a.mp3", "$music/Recordings/a.mp3")) {
            assertNull(bad, tagRootFor(bad, roots))
        }
        assertNull(tagRootFor("$music/a.flac", emptySet()))
        assertNull(tagRootFor("$music/a.flac", listOf("primary:")))
    }

    @Test fun aMediaRowIsOnlyACandidateInTheSelectedVolume() {
        assertEquals("primary:Music/歌曲 1.flac", mediaTagDocument("external_primary", "Music/", "歌曲 1.flac", roots))
        assertEquals("12AB-3456:Collection/1.opus", mediaTagDocument("12ab-3456", "Collection/", "1.opus", roots))
        assertNull(mediaTagDocument("12ab-3456", "Music/", "1.opus", roots))
        assertNull(mediaTagDocument("external", "Music/", "1.opus", roots))
        assertNull(mediaTagDocument("external_primary", "Music/", "../secret.mp3", roots))
        assertNull(mediaTagDocument("external_primary", "/Music/", "1.opus", roots))
        assertNull(mediaTagDocument("external_primary", "Music", "1.opus", roots))
        assertNull(mediaTagDocument("external_primary", "Music/", "", roots))
        assertNull(mediaTagDocument("external_primary", "Music/../", "1.opus", roots))
    }
}
