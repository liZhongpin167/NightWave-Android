package io.github.lizhongpin167.nightwave.unified

import com.musicone.source.sdk.TrackAccessInfo
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.orbit.Row
import io.github.lizhongpin167.nightwave.provider.kugou.KgItem
import io.github.lizhongpin167.nightwave.provider.kugou.details
import io.github.lizhongpin167.nightwave.sync.Platform
import io.github.lizhongpin167.nightwave.sync.Recording
import org.junit.Assert.*
import org.junit.Test

class UnifiedMergeTest {
    private val base = Recording("Paper Boat", "North、South", "Map", 180_000)
    private fun qq(key: String = "one", song: Recording = base, owner: String = "qqmusic:test") =
        Track("qqmusic:$key", owner, key, key, song.title, song.artists, song.album, song.ms).unified(owner)

    private fun spotify(song: Recording = base, uri: String? = "spotify:track:" + "A".repeat(22)) =
        Row(song.title, song.artists, uri, duration = song.ms.toInt(), album = song.album).unified("spotify")

    private fun kg(playable: Boolean = true, preview: Boolean = false): UnifiedTrack {
        val item = KgItem("k", base.title, base.artists, artist = base.artists,
            album = base.album, duration = 180, hash = "a".repeat(32))
        return requireNotNull(item.details("kg")).copy(
            access = TrackAccessInfo(playable = playable, trialAvailable = preview)
        ).unified("kg")
    }

    @Test fun normalizesCreditsAndKeepsInputOrderAndProviderIdentity() {
        val rows = listOf(kg(), spotify(base.copy(title = "paper boat (feat. South)",
            artists = "Ｎorth", ms = 182_000)), qq())
        val merged = mergeTracks(rows + rows).single()
        assertEquals(rows, merged.sources)
        assertEquals(rows, merged.ranked(null))
        assertEquals(listOf(rows[2], rows[0], rows[1]), merged.ranked(Platform.QQ))
    }

    @Test fun noGuessForWrongVersionOrIncompleteMetadata() {
        for (other in listOf(base.copy(title = "Paper Boat (Live)"), base.copy(artists = "North"),
            base.copy(album = "Live"), base.copy(album = ""), base.copy(album = "未知专辑"),
            base.copy(ms = 0), base.copy(ms = 182_001))) {
            assertEquals(other.toString(), 2, mergeTracks(listOf(qq(), spotify(other))).size)
        }
        val unknown = base.copy(artists = "未知歌手")
        assertEquals(2, mergeTracks(listOf(qq(song = unknown), spotify(unknown))).size)
    }

    @Test fun durationToleranceIsNotTransitive() {
        val rows = listOf(kg(), spotify(base.copy(ms = 178_001)), qq(song = base.copy(ms = 182_000)))
        val groups = mergeTracks(rows)
        assertEquals(listOf(rows.take(2), rows.takeLast(1)), groups.map { it.sources })
    }

    @Test fun ambiguityRequiresMutualChoiceAndExactAlbumCanDisambiguate() {
        val duplicate = qq("two")
        val ambiguous = listOf(qq(), spotify(), duplicate)
        assertEquals(ambiguous.map { listOf(it) }, mergeTracks(ambiguous).map { it.sources })
        val bonus = qq("two", base.copy(album = "Bonus"))
        val groups = mergeTracks(listOf(bonus, qq(), spotify()))
        assertEquals(listOf(listOf(bonus), listOf(qq(), spotify())), groups.map { it.sources })
    }

    @Test fun ambiguousDurationsAndConflictingIdsNeverChooseByPosition() {
        for (time in listOf(0L, 172_000L, 188_000L)) {
            val other = qq("other", base.copy(ms = time))
            assertEquals(3, mergeTracks(listOf(qq(), other, spotify())).size)
        }
        val outside = qq("other", base.copy(ms = 188_001L))
        assertEquals(listOf(qq(), spotify()), mergeTracks(listOf(qq(), outside, spotify())).first().sources)
        val conflicting = qq(song = base.copy(title = "Different recording"))
        assertEquals(2, mergeTracks(listOf(qq(), conflicting, spotify())).size)
    }

    @Test fun oldOrRelabelledAccountsAndMismatchedKeysAreRejected() {
        val owners = mapOf(Platform.QQ to "qqmusic:test", Platform.KUGOU to "kg", Platform.SPOTIFY to "spotify")
        val valid = listOf(kg(), qq(), spotify())
        assertTrue(valid.all { it.belongsTo(owners) })
        assertTrue(valid.none { it.belongsTo(emptyMap()) })
        val old = qq(owner = "qqmusic:old")
        assertFalse(old.belongsTo(owners))
        val invalid = listOf(old.copy(owner = "qqmusic:test"), kg().copy(owner = "other"),
            spotify().copy(key = "another"), spotify(uri = null), qq().copy(owner = ""))
        assertTrue(invalid.none { it.belongsTo(owners) })
        assertTrue(mergeTracks(invalid).isEmpty())
        assertTrue(UnifiedGroup(invalid).ranked(null).isEmpty())
    }

    @Test fun explicitChoiceWinsButBlockedRowsAreNeverQueued() {
        val preview = kg(preview = true)
        val group = mergeTracks(listOf(preview, qq(), spotify())).single()
        assertEquals(listOf(qq(), spotify(), preview), group.ranked(null))
        assertEquals(preview, group.ranked(Platform.KUGOU).first())
        val denied = kg(playable = false)
        val broken = spotify(uri = "spotify:playlist:" + "A".repeat(22))
        assertTrue(UnifiedGroup(listOf(denied, broken)).ranked(Platform.KUGOU).isEmpty())
        assertEquals(listOf(qq()), mergeTracks(listOf(denied, qq())).single().ranked(Platform.KUGOU))
        val restored = kg()
        assertEquals(listOf(restored), mergeTracks(listOf(denied, restored)).single().ranked(null))
    }

    @Test fun largeIdenticalBucketStaysAmbiguousWithoutDroppingAnySource() {
        val rows = buildList {
            repeat(2_000) {
                add(qq(it.toString()))
                add(spotify(uri = "spotify:track:" + it.toString().padStart(22, '0')))
            }
        }
        val groups = mergeTracks(rows)
        assertEquals(rows, groups.map { it.sources.single() })
    }
}
