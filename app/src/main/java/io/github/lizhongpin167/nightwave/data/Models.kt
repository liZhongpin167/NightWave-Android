package io.github.lizhongpin167.nightwave.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow
import java.security.MessageDigest

enum class SourceKind {
    LOCAL, NIGHTWAVE, WEBDAV, SMB, SFTP, FTP, FTPS, FTPS_IMPLICIT, FNMUSIC, NAVIDROME, SUBSONIC;

    val sonic get() = this == NAVIDROME || this == SUBSONIC

    val label: String get() = when (this) {
        FTPS_IMPLICIT -> "FTPS（隐式）"
        FNMUSIC -> "飞牛音乐"
        NAVIDROME -> "Navidrome"
        SUBSONIC -> "Subsonic"
        NIGHTWAVE -> "NightWave Server"
        WEBDAV -> "WebDAV"
        LOCAL -> "本机音乐"
        else -> name
    }
}

@Entity(tableName = "sources")
data class Source(
    @PrimaryKey val id: String,
    val name: String,
    val kind: String,
    val endpoint: String = "",
    val username: String = "",
    val root: String = "",
    val port: Int = 0,
    val hostKey: String = "",
    val serviceSource: String = "local",
    val status: String = "尚未扫描",
    @ColumnInfo(defaultValue = "0") val directoryMs: Long = 0,
    @ColumnInfo(defaultValue = "0") val metadataMs: Long = 0,
    @ColumnInfo(defaultValue = "0") val indexFailed: Int = 0
)

@Entity(tableName = "tracks", indices = [Index("sourceId")])
data class Track(
    @PrimaryKey val id: String,
    val sourceId: String,
    val remoteId: String = "",
    val path: String,
    val title: String,
    val artist: String = "未知歌手",
    val album: String = "未知专辑",
    val duration: Long = 0,
    val cover: String = "",
    val lyrics: String = "",
    val size: Long = 0,
    val modified: Long = 0,
    val favorite: Boolean = false,
    val recent: Long = 0,
    val position: Long = 0,
    val downloadPath: String = "",
    val scan: Long = 0,
    @ColumnInfo(defaultValue = "''") val format: String = "",
    @ColumnInfo(defaultValue = "''") val fileName: String = "",
    @ColumnInfo(defaultValue = "0") val bitrate: Long = 0,
    @ColumnInfo(defaultValue = "0") val sampleRate: Long = 0,
    @ColumnInfo(defaultValue = "''") val albumArtist: String = "",
    @ColumnInfo(defaultValue = "''") val metadataKey: String = "",
    @ColumnInfo(defaultValue = "''") val coverOrigin: String = "",
    @ColumnInfo(defaultValue = "''") val lyricPath: String = "",
    @ColumnInfo(defaultValue = "''") val lyricRevision: String = "",
    @ColumnInfo(defaultValue = "''") val indexFailure: String = "",
    @ColumnInfo(defaultValue = "''") val indexFailureReason: String = ""
)

@Entity(tableName = "downloads")
data class Download(
    @PrimaryKey val trackId: String,
    val state: String = "queued",
    val bytes: Long = 0,
    val total: Long = 0,
    val error: String = ""
)

@Entity(tableName = "playlists")
data class Playlist(
    @PrimaryKey val id: String,
    val sourceId: String,
    val name: String,
    val trackIds: String = "[]",
    val remoteId: String = ""
)

internal val Playlist.fromFnMusic get() = id.startsWith("fnmusic:")
internal val Playlist.syncedList get() = fromFnMusic || id.startsWith("sonic:")
internal val Source.sonic get() = kind == "NAVIDROME" || kind == "SUBSONIC"
internal val Source.fnKeep get() = kind == SourceKind.FNMUSIC.name && serviceSource.endsWith(":keep")
internal val Source.fnNas get() = kind == SourceKind.FNMUSIC.name && serviceSource.startsWith("fn-nas:")

@Entity(tableName = "pending")
data class Pending(@PrimaryKey(autoGenerate = true) val id: Long = 0, val sourceId: String, val payload: String)

data class ListeningCoverRow(val id: String, val sourceId: String, val cover: String)
data class LyricVersion(val id: String, val title: String, val artist: String, val album: String, val duration: Long)
data class RadioCandidate(val id: String, val sourceId: String, val offline: Boolean)
data class LibraryVersion(val id: String, val title: String, val artist: String, val duration: Long, val offline: Boolean)

@Dao
interface LibraryDao {
    @Query("SELECT * FROM sources ORDER BY name") fun sources(): Flow<List<Source>>
    @Query("SELECT * FROM sources") suspend fun allSources(): List<Source>
    @Query("SELECT * FROM sources WHERE id=:id") suspend fun source(id: String): Source?
    @Upsert suspend fun saveSource(source: Source)
    @Query("UPDATE sources SET status=:status WHERE id=:id") suspend fun setSourceStatus(id: String, status: String)
    @Query("UPDATE sources SET status=:status, metadataMs=:elapsed, indexFailed=:failed WHERE id=:id AND status NOT LIKE '正在索引%'")
    suspend fun setIndexProgress(id: String, status: String, elapsed: Long, failed: Int)
    @Query("UPDATE tracks SET indexFailure=:failure, indexFailureReason=:reason WHERE id=:id AND scan=:scan")
    suspend fun setIndexFailure(id: String, scan: Long, failure: String, reason: String = "")
    @Query("UPDATE sources SET hostKey=:pin WHERE id=:id AND endpoint=:endpoint AND port=:port AND kind=:kind")
    suspend fun saveSourcePin(id: String, endpoint: String, port: Int, kind: String, pin: String): Int
    @Query("DELETE FROM sources WHERE id=:id") suspend fun deleteSource(id: String)
    @Query("DELETE FROM playlists WHERE sourceId=:id") suspend fun deleteSourcePlaylists(id: String)
    @Query("DELETE FROM pending WHERE sourceId=:id") suspend fun deleteSourcePending(id: String)
    @Transaction suspend fun deleteSourceDetails(id: String) {
        deleteSourcePlaylists(id)
        deleteSourcePending(id)
        deleteSource(id)
    }
    @Query("SELECT trackId FROM downloads WHERE trackId IN (SELECT id FROM tracks WHERE sourceId=:source)")
    suspend fun sourceDownloadIds(source: String): List<String>
    @Query("DELETE FROM downloads WHERE trackId IN (SELECT id FROM tracks WHERE sourceId=:source AND id IN (:ids))")
    suspend fun clearSourceDownloads(source: String, ids: List<String>)
    @Query("DELETE FROM tracks WHERE sourceId=:source AND id IN (:ids)")
    suspend fun clearSourceRows(source: String, ids: List<String>)
    @Transaction suspend fun finishSourceRemoval(source: String, removed: List<String>) {
        require(source != "local")
        removed.chunked(400).forEach { ids ->
            clearSourceDownloads(source, ids)
            clearSourceRows(source, ids)
        }
        deleteSourceDetails(source)
    }
    @Query("DELETE FROM tracks WHERE id=:id") suspend fun deleteTrack(id: String)
    // A large result spans several CursorWindows. Keep one SQLite snapshot during refills.
    @Transaction
    @Query("SELECT * FROM tracks ORDER BY title COLLATE NOCASE") fun tracks(): Flow<List<Track>>
    @Query("SELECT downloadPath FROM tracks WHERE downloadPath LIKE 'content://%'")
    suspend fun publishedFiles(): List<String>
    // Titles only narrow the candidates; exact source + media ID identifies a listening entry.
    @Query("SELECT id, sourceId, cover FROM tracks WHERE title IN (:titles) AND cover != ''")
    suspend fun listeningCovers(titles: List<String>): List<ListeningCoverRow>
    @Query("SELECT * FROM tracks WHERE id=:id") suspend fun track(id: String): Track?
    // Only indexed local files, never another provider's private rows. Don't read a whole
    // library of large lyric blobs to match a single song.
    @Query("""SELECT id,title,artist,album,duration FROM tracks WHERE
        sourceId IN (SELECT id FROM sources WHERE kind='LOCAL') AND title = :title COLLATE NOCASE
        AND duration BETWEEN :duration - 8000 AND :duration + 8000 AND lyrics != '' LIMIT 33""")
    suspend fun lyricVersions(title: String, duration: Long): List<LyricVersion>
    @Query("""SELECT lyrics FROM tracks WHERE id=:id AND title=:title AND artist=:artist
        AND album=:album AND duration=:duration AND sourceId IN (SELECT id FROM sources WHERE kind='LOCAL')""")
    suspend fun localLyric(id: String, title: String, artist: String, album: String, duration: Long): String?
    // Keep the Unicode case-insensitive match in Kotlin. Don't load the whole library's lyrics/art for a retry.
    @Query("""SELECT t.id, t.title, t.artist, t.duration,
        (t.downloadPath != '' OR s.kind = 'LOCAL') AS offline
        FROM tracks t LEFT JOIN sources s ON t.sourceId = s.id
        WHERE (t.downloadPath != '' OR s.id IS NOT NULL)
        AND t.sourceId NOT LIKE 'js:%' AND t.sourceId NOT LIKE 'qqmusic:%'
        AND length(t.title) = length(:title) AND length(t.artist) = length(:artist)
        ORDER BY t.title COLLATE NOCASE""")
    suspend fun libraryVersions(title: String, artist: String): List<LibraryVersion>
    @Transaction
    // Only load routing fields for radio selection; lyrics and artwork stay out of the query.
    @Query("""SELECT id, sourceId, (downloadPath != '' OR sourceId IN
        (SELECT id FROM sources WHERE kind='LOCAL')) AS offline
        FROM tracks WHERE sourceId IN (SELECT id FROM sources)
        OR (sourceId IN (:plugins) AND (favorite = 1 OR recent > 0))""")
    suspend fun radioCandidates(plugins: List<String>): List<RadioCandidate>
    @Query("SELECT * FROM tracks WHERE id IN (:ids)") suspend fun tracksByIds(ids: List<String>): List<Track>
    @Transaction
    @Query("SELECT * FROM tracks WHERE sourceId=:id") suspend fun sourceTracks(id: String): List<Track>
    @Query("UPDATE tracks SET lyrics=:lyrics WHERE id=:id") suspend fun cloudLyrics(id:String,lyrics:String)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertCloud(rows:List<Track>)
    @Upsert suspend fun saveTrack(track: Track)
    @Upsert suspend fun saveTracks(tracks: List<Track>)
    @Transaction
    suspend fun mergeLocalTrack(incoming: Track) {
        saveTrack(MetadataCache.merge(incoming, track(incoming.id)))
    }
    @Transaction
    suspend fun saveVerifiedTag(expected: Track, tag: String, size: Long, modified: Long): Boolean {
        val updated = MetadataCache.afterTagWrite(expected, track(expected.id), tag, size, modified)
            ?: return false
        saveTrack(updated)
        return true
    }
    @Transaction
    suspend fun mergeRemoteTracks(tracks: List<Track>) {
        val existing = tracksByIds(tracks.map(Track::id)).associateBy(Track::id)
        saveTracks(tracks.map { track ->
            val previous = existing[track.id]
            MetadataCache.merge(track, previous)
        })
    }
    @Transaction
    suspend fun saveMetadata(expected: Track, updated: Track): Track? {
        val current = track(expected.id) ?: return null
        if (current.scan != expected.scan || MetadataCache.revision(current) != MetadataCache.revision(expected) ||
            current.coverOrigin != expected.coverOrigin) return current
        val result = updated.copy(
            scan = current.scan, favorite = current.favorite, recent = current.recent,
            lyrics = if (current.lyrics != expected.lyrics) current.lyrics else updated.lyrics,
            downloadPath = current.downloadPath
        )
        saveTrack(result)
        return result
    }
    @Query("UPDATE tracks SET recent=:time WHERE id=:id") suspend fun recordRecent(id: String, time: Long)
    @Query("DELETE FROM tracks WHERE sourceId=:source AND scan!=:stamp AND downloadPath='' AND favorite=0") suspend fun prune(source: String, stamp: Long)
    @Query("DELETE FROM tracks WHERE sourceId=:source") suspend fun deleteTracks(source: String)
    @Query("SELECT * FROM downloads") fun downloads(): Flow<List<Download>>
    @Query("SELECT * FROM downloads WHERE trackId=:id") suspend fun download(id: String): Download?
    @Upsert suspend fun saveDownload(download: Download)
    @Query("DELETE FROM downloads WHERE trackId=:id") suspend fun deleteDownload(id: String)
    @Query("SELECT * FROM playlists ORDER BY name") fun playlists(): Flow<List<Playlist>>
    @Query("SELECT * FROM playlists WHERE id=:id") suspend fun playlist(id: String): Playlist?
    @Query("SELECT * FROM playlists WHERE sourceId=:id") suspend fun sourcePlaylists(id: String): List<Playlist>
    @Transaction
    suspend fun replaceSyncedLists(source: String, incoming: List<Playlist>) {
        require(incoming.all { it.syncedList && it.sourceId == source })
        val ids = incoming.mapTo(hashSetOf()) { it.id }
        sourcePlaylists(source).filter { it.syncedList && it.id !in ids }.forEach { deletePlaylist(it.id) }
        incoming.forEach { savePlaylist(it) }
    }
    @Upsert suspend fun savePlaylist(playlist: Playlist)
    @Query("DELETE FROM playlists WHERE id=:id") suspend fun deletePlaylist(id: String)
    @Insert suspend fun enqueue(pending: Pending)
    @Query("SELECT * FROM pending WHERE sourceId=:source ORDER BY id") suspend fun pending(source: String): List<Pending>
    @Query("DELETE FROM pending WHERE id=:id") suspend fun acknowledge(id: Long)
}

@Database(entities = [Source::class, Track::class, Download::class, Playlist::class, Pending::class], version = 7, exportSchema = false)
abstract class LibraryDatabase : RoomDatabase() { abstract fun library(): LibraryDao }

fun trackId(source: String, path: String): String = MessageDigest.getInstance("SHA-256")
    .digest("$source\u0000$path".toByteArray()).let { digest ->
        val hex = "0123456789abcdef"
        buildString(digest.size * 2) {
            for (byte in digest) {
                val value = byte.toInt() and 255
                append(hex[value ushr 4])
                append(hex[value and 15])
            }
        }
    }

val audioExtensions = setOf("mp3", "flac", "wav", "m4a", "aac", "ogg", "opus", "aiff", "alac")
fun isAudio(path: String) = path.substringAfterLast('.', "").lowercase() in audioExtensions

data class Entry(val path: String, val name: String, val directory: Boolean, val size: Long = 0, val modified: Long = 0)

/** Offset reads are shared by indexing, ExoPlayer and downloads. */
interface RandomReader : AutoCloseable {
    val length: Long
    fun readAt(position: Long, buffer: ByteArray, offset: Int, count: Int): Int
}
