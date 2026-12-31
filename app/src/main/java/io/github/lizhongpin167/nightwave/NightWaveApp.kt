package io.github.lizhongpin167.nightwave

import android.app.Application
import androidx.room.Room
import androidx.media3.database.StandaloneDatabaseProvider
import io.github.lizhongpin167.nightwave.playback.PlaybackCacheEvictor
import io.github.lizhongpin167.nightwave.playback.clearPlaybackResources
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.media3.datasource.cache.SimpleCache
import io.github.lizhongpin167.nightwave.data.*
import io.github.lizhongpin167.nightwave.source.*
import kotlinx.coroutines.*
import java.io.File

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class NightWaveApp : Application() {
    internal val deferredTags by lazy { DeferredLyricTags(this) }
    internal val localLyrics by lazy {
        io.github.lizhongpin167.nightwave.lyrics.LocalLyricImports(File(noBackupFilesDir, "local-lyrics-v1"))
    }
    internal val likeSync by lazy { io.github.lizhongpin167.nightwave.sync.LikeSync(this) }
    // One in-process owner, independent of the navigation tree and active music provider.
    private val migrationHolder = lazy {
        io.github.lizhongpin167.nightwave.ui.MigrationState(
            scope + Dispatchers.Main.immediate,
            io.github.lizhongpin167.nightwave.sync.MigrationCatalog(this),
            foreground = { io.github.lizhongpin167.nightwave.sync.MigrationService.begin(this) },
            journal = io.github.lizhongpin167.nightwave.sync.MigrationJournal(File(noBackupFilesDir, "migration16"))
        )
    }
    internal val migrationState get() = migrationHolder.value
    internal fun migrationSignedOut(platform: io.github.lizhongpin167.nightwave.sync.Platform,
                                    retainMigration: Boolean = false) {
        scope.launch(Dispatchers.Main.immediate) {
            migrationState.signedOut(platform, retainMigration)
        }
    }
    internal val lyricResolver by lazy {
        io.github.lizhongpin167.nightwave.lyrics.LyricResolver(
            io.github.lizhongpin167.nightwave.lyrics.LibraryLyricSources(this))
    }
    internal val playbackHandoff = io.github.lizhongpin167.nightwave.playback.PlaybackHandoff()
    internal val kugou by lazy { io.github.lizhongpin167.nightwave.provider.kugou.KgPlayback(this) }
    internal val qqMusic by lazy { io.github.lizhongpin167.nightwave.provider.qq.QqAccount(secrets) }
    val cloud by lazy { io.github.lizhongpin167.nightwave.cloud.CloudLibrary(this) }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val downloadLocks = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.sync.Mutex>()
    val database by lazy { Room.databaseBuilder(this, LibraryDatabase::class.java, "nightwave.db")
        .addMigrations(object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN format TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tracks ADD COLUMN fileName TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tracks ADD COLUMN bitrate INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tracks ADD COLUMN sampleRate INTEGER NOT NULL DEFAULT 0")
            }
        }, object : androidx.room.migration.Migration(2,3) {
            override fun migrate(db:androidx.sqlite.db.SupportSQLiteDatabase) {db.execSQL("ALTER TABLE tracks ADD COLUMN albumArtist TEXT NOT NULL DEFAULT ''")}
        }, object : androidx.room.migration.Migration(3,4) {
            override fun migrate(db:androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN metadataKey TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tracks ADD COLUMN coverOrigin TEXT NOT NULL DEFAULT ''")
            }
        }, object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN lyricPath TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE tracks ADD COLUMN lyricRevision TEXT NOT NULL DEFAULT ''")
            }
        }, object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sources ADD COLUMN directoryMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sources ADD COLUMN metadataMs INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sources ADD COLUMN indexFailed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE tracks ADD COLUMN indexFailure TEXT NOT NULL DEFAULT ''")
            }
        }, object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tracks ADD COLUMN indexFailureReason TEXT NOT NULL DEFAULT ''")
            }
        }).build() }
    val secrets by lazy { Secrets(this) }
    val preferences by lazy { Preferences(this) }
    val remote by lazy { RemoteAccess(this, secrets, HttpAccess(secrets)) }
    val repository by lazy { LibraryRepository(this, database.library(), remote, secrets) }
    private val audioEvictor = PlaybackCacheEvictor(4096L * 1024 * 1024)
    val audioCache by lazy {
        SimpleCache(File(cacheDir, "stream-audio"), audioEvictor,
            StandaloneDatabaseProvider(this))
    }
    internal fun playbackCacheBytes(): Long = audioCache.cacheSpace
    internal fun clearPlaybackCache(): Long = audioCache.clearPlaybackResources()
    internal fun cachedTrackBytes(track: Track): Long =
        audioCache.getCachedBytes(MetadataCache.key(track), 0, Long.MAX_VALUE)

    override fun onCreate() {
        super.onCreate()
        // Android's legacy BC provider lacks SSHJ's X25519 implementation.
        // Register the bundled provider inside this app process before SSHJ is initialized.
        if(java.security.Security.getProvider("BC")?.javaClass != org.bouncycastle.jce.provider.BouncyCastleProvider::class.java) {
            java.security.Security.removeProvider("BC")
            java.security.Security.addProvider(org.bouncycastle.jce.provider.BouncyCastleProvider())
        }
        net.schmizz.sshj.common.SecurityUtils.setSecurityProvider("BC")
        scope.launch {
            preferences.appearance.map { it.audioCacheMb }.distinctUntilChanged().collect { size ->
                runCatching { audioEvictor.resize(audioCache, size.toLong() * 1024 * 1024) }
                    .onFailure { android.util.Log.w("NightWaveCache", "Playback cache unavailable", it) }
            }
        }
        scope.launch { repository.initialize();repository.resumeMetadata() }
        ProfileSyncWorker.schedule(this)
    }
}
