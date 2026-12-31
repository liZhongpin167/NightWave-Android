package io.github.lizhongpin167.nightwave.data

import java.io.File

/** Persisted cache validity; a directory refresh must not erase useful local metadata. */
object MetadataCache {
    fun key(track: Track): String {
        // Some document providers omit LAST_MODIFIED. Size alone cannot distinguish a
        // replacement of equal length. Never trust that local cache across a fresh scan.
        val version = "${track.path}\u0000${track.size}\u0000${track.modified}"
        return trackId(track.sourceId, if (track.modified <= 0 && track.path.startsWith("content://"))
            "$version\u0000scan:${track.scan}" else version)
    }

    internal fun folderTrack(
        sourceId: String, audio: Entry, sidecar: Entry?, text: String, stamp: Long
    ): Track {
        // The sidecar has already been read locally; never route it through a network
        // reader. Hash the decoded contents too: providers can return coarse dates.
        val revision = sidecar?.let { "saf:" + trackId(it.path, "${it.size}:${it.modified}:$text") }.orEmpty()
        return Track(trackId(sourceId, audio.path), sourceId, path = audio.path,
            title = audio.name.substringBeforeLast('.'), fileName = audio.name,
            format = audio.name.substringAfterLast('.', "").uppercase(), scan = stamp,
            size = audio.size, modified = audio.modified, lyrics = text, lyricRevision = revision)
    }

    // Called in a Room transaction only after the writer verified its replacement.
    // Never resurrect a removed row, or copy old favorites/position over a newer state.
    internal fun afterTagWrite(
        expected: Track, current: Track?, tag: String, size: Long, modified: Long
    ): Track? {
        if (current == null || size <= 0 || tag.isBlank() ||
            current.id != expected.id || current.sourceId != expected.sourceId ||
            current.path != expected.path || current.remoteId != expected.remoteId ||
            current.downloadPath != expected.downloadPath || current.lyrics != expected.lyrics ||
            revision(current) != revision(expected)) return null
        // A local copy of a remote song has a different physical size from its origin.
        val next = if (current.downloadPath.isNotBlank()) current.copy(lyrics = tag)
            else current.copy(lyrics = tag, size = size, modified = modified)
        // Don't mark incomplete metadata as fully indexed just because the lyrics changed.
        return next.copy(metadataKey = if (current.metadataKey == revision(current)) revision(next) else "")
    }
    fun revision(track: Track) = key(track).let {
        val base = if (track.lyricRevision.isEmpty()) it else "$it:${track.lyricRevision}"
        // In v1 a missing cover ID was marked complete without inspecting the audio.
        if (track.remoteId.isNotBlank() && track.path == track.remoteId && track.coverOrigin.isBlank())
            "$base:embedded-v2" else base
    }
    fun known(text:String)=text.isNotBlank() && text.lowercase() !in setOf("未知歌手","未知专辑","未命名歌曲","<unknown>","unknown")
    private val filenameQualitySuffix = Regex("\\s*\\[mqms\\d*]$", RegexOption.IGNORE_CASE)

    internal fun displayTitle(title: String): String = title.trimEnd().replace(filenameQualitySuffix, "")
        .trimEnd().ifBlank { title }

    internal fun filenameTags(track: Track): Pair<String, String>? {
        val file = track.fileName.ifBlank { track.path.substringAfterLast('/') }
        val name = if (isAudio(file)) file.substringBeforeLast('.') else track.title
        val match = Regex("^(.+?)\\s+[-_–—]\\s+(.+)$").matchEntire(name.trim()) ?: return null
        val (artist, title) = match.destructured
        if (artist.all { it.isDigit() || it.isWhitespace() }) return null
        return artist.trim() to title.trim()
    }

    fun complete(track:Track)=known(track.artist) && known(track.album) && track.duration>0
    fun needsRead(track:Track,exists:(String)->Boolean={File(it).isFile}):Boolean =
        track.metadataKey!=revision(track) || track.cover.startsWith("http") || track.cover.startsWith("/") && !exists(track.cover)
    fun sourceStatus(tracks: List<Track>): String {
        val pending = tracks.count { needsRead(it) }
        val missing = tracks.count { !needsRead(it) && (!complete(it) || it.cover.isBlank()) }
        return when {
            pending > 0 && missing > 0 -> "曲目信息待读取 · $pending 首待读取 · $missing 首缺少标签或封面"
            pending > 0 -> "曲目信息待读取 · $pending 首待读取"
            missing > 0 -> "部分曲目信息缺失 · $missing 首缺少标签或封面"
            else -> "目录和曲目信息已缓存"
        }
    }

    fun merge(incoming:Track,old:Track?,exists:(String)->Boolean={File(it).isFile}):Track {
        if(old==null) return incoming.copy(coverOrigin=incoming.coverOrigin.ifBlank {incoming.cover.takeIf {it.startsWith("http")}.orEmpty()})
        val same=key(old)==key(incoming)
        val sameLyrics = old.lyricRevision == incoming.lyricRevision
        val origin=incoming.cover.takeIf {it.startsWith("http")} ?: incoming.coverOrigin.ifBlank { if (same && incoming.remoteId.isBlank()) old.coverOrigin else "" }
        val changedFnCover = incoming.remoteId.isNotBlank() && incoming.path == incoming.remoteId && origin != old.coverOrigin
        val cachedArt=same && !changedFnCover && old.cover.startsWith("/") && exists(old.cover) && (incoming.cover.isBlank() || !incoming.cover.startsWith("http") || old.coverOrigin.isBlank() || origin==old.coverOrigin)
        return incoming.copy(
            title=if(same && (!known(incoming.title) || incoming.title==incoming.fileName.substringBeforeLast('.') && known(old.title)))old.title else incoming.title,
            artist=if(same && !known(incoming.artist))old.artist else incoming.artist,
            album=if(same && !known(incoming.album))old.album else incoming.album,
            albumArtist=incoming.albumArtist.ifBlank {if(same)old.albumArtist else ""},
            // A verified tag write can supersede an unchanged SAF sidecar.
            lyrics=if (same && sameLyrics && incoming.lyricRevision.startsWith("saf:") &&
                old.lyrics.isNotBlank()) old.lyrics
                else incoming.lyrics.ifBlank {if(same && sameLyrics)old.lyrics else ""},
            duration=if(same && incoming.duration<=0)old.duration else incoming.duration,
            cover=if(cachedArt)old.cover else incoming.cover.ifBlank {if(same && !changedFnCover)old.cover else ""},coverOrigin=origin,
            bitrate=if(same && incoming.bitrate<=0)old.bitrate else incoming.bitrate,
            sampleRate=if(same && incoming.sampleRate<=0)old.sampleRate else incoming.sampleRate,
            metadataKey=incoming.metadataKey.ifBlank {if(same && sameLyrics && !changedFnCover)old.metadataKey else ""},
            indexFailure=if(same && sameLyrics) old.indexFailure else "",
            indexFailureReason=if(same && sameLyrics) old.indexFailureReason else "",
            favorite=old.favorite,recent=old.recent,position=old.position,downloadPath=old.downloadPath)
    }
}
