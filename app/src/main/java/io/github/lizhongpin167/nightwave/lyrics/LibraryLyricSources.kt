package io.github.lizhongpin167.nightwave.lyrics

import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.data.Track
import io.github.lizhongpin167.nightwave.provider.kugou.KgText
import io.github.lizhongpin167.nightwave.provider.kugou.kgSongKey
import io.github.lizhongpin167.nightwave.sync.Pick
import io.github.lizhongpin167.nightwave.sync.Platform
import io.github.lizhongpin167.nightwave.sync.Recording
import io.github.lizhongpin167.nightwave.unified.UnifiedSearch
import io.github.lizhongpin167.nightwave.unified.belongsTo

/** Spotify supplies the currently playing recording, not a lyric endpoint.
 * Only the existing signed-in QQ / KuGou catalog adapters have lyric readers. */
internal class LibraryLyricSources(private val app: NightWaveApp) : LyricSources {
    private val search by lazy { UnifiedSearch(app) }

    override fun owner(platform: Platform): String? = when (platform) {
        Platform.QQ -> app.qqMusic.restore()
        Platform.KUGOU -> app.kugou.owner()
        Platform.SPOTIFY -> app.likeSync.api.owner(platform)
        Platform.LOCAL -> null
    }

    override fun songId(track: Track, origin: Platform): String = when (origin) {
        Platform.QQ -> track.remoteId.ifBlank { track.id }
        Platform.KUGOU -> app.kugou.details(track.id)?.let(::kgSongKey) ?: track.id
        Platform.SPOTIFY -> owner(origin).orEmpty() + ":" + track.id
        Platform.LOCAL -> track.id
    }

    private fun KgText.asLyrics() = lyricContent(plain, lines)

    override suspend fun direct(track: Track, origin: Platform, owner: String): LyricResult {
        check(this.owner(origin) == owner)
        return when (origin) {
            Platform.QQ -> {
                check(track.sourceId == owner)
                lyricContent(app.qqMusic.lyrics(track))
            }
            Platform.KUGOU -> app.kugou.lyrics(track.id).asLyrics()
            else -> LyricResult.None
        }
    }

    override suspend fun local(song: Recording): LyricResult {
        val dao = app.repository.dao
        val versions = dao.lyricVersions(song.title, song.ms)
        if (versions.isEmpty() || versions.size > 32) return LyricResult.None
        val match = lyricMatch(song, versions.map {
            Pick(it.id, Recording(it.title, it.artist, it.album, it.duration))
        }) ?: return LyricResult.None
        val r = match.song
        return lyricContent(dao.localLyric(match.key, r.title, r.artists, r.album, r.ms).orEmpty())
    }

    override suspend fun alternate(platform: Platform, owner: String, song: Recording): LyricResult {
        val rows = search.songs(platform, owner, song.term)
        val match = lyricMatch(song, rows.map { Pick(it.key, it.song) }) ?: return LyricResult.None
        val hit = rows.first { it.key == match.key && it.song == match.song }
        check(hit.platform == platform && hit.belongsTo(mapOf(platform to owner)) && this.owner(platform) == owner)
        return when (platform) {
            Platform.QQ -> lyricContent(app.qqMusic.lyrics(requireNotNull(hit.qq)))
            Platform.KUGOU -> app.kugou.lyricsFor(requireNotNull(hit.kg), owner).asLyrics()
            else -> LyricResult.None
        }
    }
}
