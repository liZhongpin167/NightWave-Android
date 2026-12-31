package io.github.lizhongpin167.nightwave.sync

import com.musicone.source.sdk.SourceSessionStatus
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.orbit.CachedShelf
import io.github.lizhongpin167.nightwave.orbit.Vault
import io.github.lizhongpin167.nightwave.provider.kugou.kgCover
import io.github.lizhongpin167.nightwave.unified.QQPlaylist
import io.github.lizhongpin167.nightwave.unified.UnifiedCatalog
import io.github.lizhongpin167.nightwave.unified.UnifiedTrack
import kotlinx.coroutines.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal val migrationPlatforms = listOf(Platform.QQ, Platform.KUGOU, Platform.SPOTIFY)
internal data class MigrationAccount(
    val platform: Platform, val owner: String, val name: String, val avatar: String = ""
)

// The migration owner is a local login generation, not Spotify's remote user ID.
internal fun spotifyMigrationProfile(owner: String, snapshot: CachedShelf): MigrationAccount? {
    if (owner.isBlank() || snapshot.generation != owner) return null
    val row = snapshot.shelf.rows.singleOrNull() ?: return null
    if (row.ownerId.isNullOrBlank()) return null
    val avatar = row.image?.toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
            (it.host.endsWith(".scdn.co") || it.host.endsWith(".spotifycdn.com"))
    }
    return MigrationAccount(Platform.SPOTIFY, owner, row.subtitle.trim().take(64), avatar?.toString().orEmpty())
}

internal interface MigrationBackend {
    fun accounts(): Map<Platform, MigrationAccount>
    fun stillCurrent(account: MigrationAccount): Boolean
    suspend fun playlists(source: MigrationAccount, partial: () -> Unit): List<QQPlaylist>
    fun session(source: MigrationAccount, playlist: QQPlaylist?, target: MigrationAccount,
                unavailable: (Int) -> Unit): MigrationSession
}

internal class MigrationCatalog(private val app: NightWaveApp) : MigrationBackend {
    private val sync = app.likeSync
    private val catalog = UnifiedCatalog(app)
    private val spotify by lazy { Vault(app) }

    private fun owner(platform: Platform) = try {
        sync.api.owner(platform)?.takeIf { it.isNotBlank() }
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { null }

    override fun stillCurrent(account: MigrationAccount): Boolean =
        account.platform in migrationPlatforms && owner(account.platform) == account.owner

    private fun cachedAccount(platform: Platform, id: String): MigrationAccount? = try {
        when (platform) {
            Platform.QQ -> app.qqMusic.cachedIdentity(id).let {
                MigrationAccount(platform, id, it.name.trim().take(64), it.avatar.orEmpty())
            }
            Platform.KUGOU -> app.kugou.account.current()
                .takeIf { it.status == SourceSessionStatus.AUTHENTICATED }?.account
                ?.takeIf { it.id == id }?.let {
                    MigrationAccount(platform, id, it.displayName.orEmpty().trim().take(64), kgCover(it.avatarUrl))
                }
            Platform.SPOTIFY -> spotify.cache.read("profile", id, System.currentTimeMillis())
                ?.let { spotifyMigrationProfile(id, it) }
            Platform.LOCAL -> null
        }
    } catch (e: CancellationException) { throw e }
    catch (_: Exception) { null }

    override fun accounts() = migrationPlatforms.mapNotNull { platform ->
        val id = owner(platform) ?: return@mapNotNull null
        val account = cachedAccount(platform, id) ?: MigrationAccount(platform, id, "")
        account.takeIf(::stillCurrent)
    }.associateBy { it.platform }

    override suspend fun playlists(source: MigrationAccount, partial: () -> Unit): List<QQPlaylist> {
        require(source.platform == Platform.QQ)
        if (!stillCurrent(source)) throw MigrationChanged()
        val lists = catalog.qqPlaylists(source.owner) { partial() }
        if (!stillCurrent(source)) throw MigrationChanged()
        return lists.filterNot { it.liked }
    }

    private fun List<UnifiedTrack>.checked(account: MigrationAccount) = map {
        if (it.platform != account.platform || it.owner != account.owner) throw MigrationChanged()
        Pick(it.key, it.song)
    }

    override fun session(
        source: MigrationAccount,
        playlist: QQPlaylist?,
        target: MigrationAccount,
        unavailable: (Int) -> Unit
    ): MigrationSession {
        require(source.platform in migrationPlatforms && target.platform in migrationPlatforms)
        require(source.platform != target.platform && (playlist == null || source.platform == Platform.QQ))
        val batch = sync.api.inventory(target.platform)
        val lookup = MigrationLookup()
        val commitPace = MigrationPacer(650L)
        return MigrationSession(
            current = { stillCurrent(source) && stillCurrent(target) },
            readSource = {
                val songs = if (playlist != null) catalog.qqTracks(source.owner, playlist, unavailable)
                    else catalog.likes(source.platform, source.owner, unavailable)
                songs.checked(source)
            },
            readTarget = { catalog.likes(target.platform, target.owner).checked(target) },
            previewFind = { song, guard ->
                val matches = sync.api.find(target.platform, target.owner, song, guard, batch, lookup)
                if (target.platform == Platform.KUGOU) matches.filter { exactKgId(it.pick.key) } else matches
            },
            find = { song, guard ->
                val matches = sync.api.find(target.platform, target.owner, song, guard, batch, commitPace = commitPace)
                if (target.platform == Platform.KUGOU) matches.filter { exactKgId(it.pick.key) } else matches
            },
            lane = sync.lanes.getValue(target.platform),
            targetKey = { if (target.platform == Platform.KUGOU) it.lowercase() else it },
            retire = { sync.retire(target.platform, target.owner, it) },
            beginBatch = {
                if (target.platform == Platform.KUGOU) app.kugou.displayLikes.begin(target.owner)
            },
            finish = {
                try { sync.api.finishMigration(target.owner, batch) }
                finally { if (target.platform == Platform.KUGOU) app.kugou.displayLikes.end(target.owner) }
            }
        )
    }
}
