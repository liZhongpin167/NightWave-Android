package io.github.lizhongpin167.nightwave.sync

import io.github.lizhongpin167.nightwave.orbit.CachedShelf
import io.github.lizhongpin167.nightwave.orbit.Row
import io.github.lizhongpin167.nightwave.orbit.Shelf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MigrationCatalog15Test {
    private val owner = "login-key"
    private val portrait = "https://i.scdn.co/image/demo"
    private val profile = Row("Spotify", "  林舟  ", null, portrait, ownerId = "remote-id")
    private fun snapshot(vararg rows: Row) = CachedShelf(owner, 1L, Shelf(rows.toList(), 1, rows.size))

    @Test fun spotifyUsesTheLocalGenerationAndDisplayNameNotTheRemoteId() {
        assertEquals(MigrationAccount(Platform.SPOTIFY, owner, "林舟", portrait),
            spotifyMigrationProfile(owner, snapshot(profile)))
        assertNull(spotifyMigrationProfile("remote-id", snapshot(profile)))
        assertNull(spotifyMigrationProfile("another-login", snapshot(profile)))
    }

    @Test fun ambiguousOrUnidentifiedProfilesAreIgnored() {
        assertNull(spotifyMigrationProfile(owner, snapshot()))
        assertNull(spotifyMigrationProfile(owner, snapshot(profile, profile)))
        assertNull(spotifyMigrationProfile(owner, snapshot(profile.copy(ownerId = " "))))
    }

    @Test fun missingDisplayFieldsStayEmptyForTheUi() {
        val empty = profile.copy(subtitle = " ", image = null)
        assertEquals(MigrationAccount(Platform.SPOTIFY, owner, ""),
            spotifyMigrationProfile(owner, snapshot(empty)))
    }

    @Test fun unrelatedAvatarUrlsDoNotDiscardTheName() {
        for (image in listOf("file:///tmp/avatar", "https://i.scdn.co.example.org/avatar",
            "http://i.scdn.co/avatar", "https://user@i.scdn.co/avatar", "https://i.scdn.co:8443/avatar")) {
            assertEquals(MigrationAccount(Platform.SPOTIFY, owner, "林舟"),
                spotifyMigrationProfile(owner, snapshot(profile.copy(image = image))))
        }
    }
}
