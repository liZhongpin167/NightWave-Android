package io.github.lizhongpin167.nightwave.data

import java.io.File

/** Persisted cache validity; a directory refresh must not erase useful local metadata. */
object MetadataCache {
    fun key(track:Track)=trackId(track.sourceId,"${track.path}\u0000${track.size}\u0000${track.modified}")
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
            lyrics=incoming.lyrics.ifBlank {if(same && sameLyrics)old.lyrics else ""},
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
