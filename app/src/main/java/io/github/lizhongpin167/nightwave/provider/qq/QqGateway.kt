// QQ account metadata, based on Melodia QqAuthService / QqPlaylistService. See THIRD_PARTY_NOTICES.md.
package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.music.model.*
import com.lladlam.melox.core.provider.qqmusic.*
import io.github.lizhongpin167.nightwave.data.Track
import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

// The first field still decodes 103's plain numeric key. No change to Room, queue or cache schema.
internal data class QqRefs(val artists: List<QqCard> = emptyList(), val album: QqCard? = null, val type: Int = 0)

internal fun MusicTrack.qqKey(meta: ProviderTrackMetadata.QQMusic?): String {
    val key = meta?.numericSongId?.toString().orEmpty()
    val credits = JSONArray()
    for (artist in artists) artist.id?.value?.takeIf(String::isNotBlank)?.let {
        credits.put(JSONArray().put(it).put(artist.name))
    }
    val albumId = album?.id?.value.orEmpty()
    val type = meta?.songType ?: 0
    if (credits.length() == 0 && albumId.isBlank() && type == 0) return key
    return key + "|" + JSONArray().put(type).put(albumId).put(credits).toString()
}

internal fun Track.qqRefs(): QqRefs {
    if (!sourceId.startsWith(QQ_PREFIX) || '|' !in metadataKey) return QqRefs()
    return try {
        val data = JSONArray(metadataKey.substringAfter('|'))
        val entries = data.getJSONArray(2)
        val singers = buildList {
            for (i in 0 until entries.length()) {
                val ref = entries.getJSONArray(i)
                val mid = ref.getString(0)
                add(QqCard(mid, ref.getString(1), "https://y.gtimg.cn/music/photo_new/T001R300x300M000" + mid + ".jpg"))
            }
        }
        QqRefs(singers, data.optString(1).takeIf { it.isNotBlank() }?.let { QqCard(it, album, cover, artist) }, data.optInt(0))
    } catch (_: org.json.JSONException) { QqRefs() }
}

internal fun mergeVip(profile: MusicBenefits?, reply: JSONObject?): MusicBenefits? {
    val identity = reply?.optJSONObject("identity") ?: return profile
    fun active(field: String): Boolean? {
        val raw = identity.opt(field)
        return raw as? Boolean ?: raw?.toString()?.toIntOrNull()?.takeIf { it >= 0 }?.let { it > 0 }
    }
    val vip = active("vip")
    val superVip = active("svip")
    val today = musicToday()
    val current = profile?.takeIf { (it.tier == MusicMembership.SUPER_VIP || it.tier == MusicMembership.VIP) &&
        it.expires?.isBefore(today) != true }
    if (vip != true && superVip != true) return current ?: if (vip == false)
        MusicBenefits(MusicMembership.STANDARD, signals = "identity.vip") else profile
    val tier = if (superVip == true) MusicMembership.SUPER_VIP else MusicMembership.VIP
    val member = when {
        current == null -> MusicBenefits(tier, signals = if (superVip == true) "identity.svip" else "identity.vip")
        superVip == true && current.tier != tier -> MusicBenefits(tier, signals = "identity.svip")
        current.tier != tier -> return current // A lower tier's date must not overwrite an SVIP date.
        else -> current
    }
    // overdate describes the membership. Cookie, token and login lifetimes are unrelated.
    val expiry = musicExpiry(identity.optString("overdate"))
        ?: musicExpiry(reply.optJSONObject("userinfo")?.optString("expire").orEmpty())
        ?: return member
    if (expiry.day < today) return member
    return member.copy(expires = expiry.day, expiryClock = expiry.clock)
}

internal enum class QqGroup { SAVED, ALBUMS, ARTISTS }

// One gateway per login. The owner-checked session provider rejects requests from a previous login.
internal class QqGateway(val owner: String, private val session: () -> QQMusicSession) {
    internal val api = QQMusicApiClient(session)
    private val songs = QQMusicPlaylistClient(session)
    val catalog by lazy { QqCatalog(this) }
    val browseCache = QqBrowseCache()
    private val publicIdLock = Mutex()
    private var publicId: String? = null

    fun track(item: JSONObject): Track? = songs.parseTrack(item)?.nightTrack(owner)
    fun playlist(item: JSONObject): MusicPlaylistSummary? = api.parsePlaylist(item)

    suspend fun call(module: String, method: String, param: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        api.postMusicu(module, method, param)
    }
    suspend fun mutate(module: String, method: String, param: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        ensureActive()
        api.postMusicu(module, method, param, write = true)
    }

    suspend fun encryptedId(): String = collectionId(null)

    suspend fun collectionId(profileId: String?): String = publicIdLock.withLock {
        val user = session()
        publicId?.let { return@withLock it }
        val local = user.cookie.split(';').firstOrNull { it.trimStart().startsWith("euin=") }
            ?.substringAfter('=')?.trim()?.takeIf { it.isNotBlank() && it != "null" }
        val value = local ?: profileId ?: run {
            val info = call("music.UserInfo.userInfoServer", "GetLoginUserInfo", JSONObject())
            collectionIdOf(info, info.optJSONObject("info"))
        } ?: throw IOException("QQ public identifier unavailable")
        value.also { publicId = it }
    }
}

internal suspend fun readPersonal(group: QqGroup, id: String,
    request: suspend (String, String, JSONObject) -> JSONObject,
    parse: (JSONObject) -> MusicPlaylistSummary?): QqResult {
    val playlists = linkedMapOf<String, MusicPlaylistSummary>()
    val cards = linkedMapOf<String, QqCard>()
    val size = 50
    val singers = group == QqGroup.ARTISTS
    val (module, method, key) = when (group) {
        QqGroup.SAVED -> Triple("music.musicasset.PlaylistFavRead", "CgiGetPlaylistFavInfo", "uin")
        QqGroup.ALBUMS -> Triple("music.musicasset.AlbumFavRead", "CgiGetAlbumFavInfo", "euin")
        QqGroup.ARTISTS -> Triple("music.concern.RelationList", "GetFollowSingerList", "HostUin")
    }
    var offset = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        val data = request(module, method, JSONObject().put(key, id)
            .put(if (singers) "From" else "offset", offset).put(if (singers) "Size" else "size", size))
        val total = data.optInt(if (singers) "Total" else "total", -1)
        val rows = data.optJSONArray(if (singers) "List" else "v_list")
            ?: if (total == 0) JSONArray() else throw IOException("Missing collection")
        val before = playlists.size + cards.size
        for (i in 0 until rows.length()) {
            val entry = rows.optJSONObject(i) ?: continue
            when (group) {
                QqGroup.SAVED -> parse(entry)?.let { playlists[it.id.value] = it }
                QqGroup.ALBUMS -> qqAlbumCard(entry)?.let { cards[it.id] = it }
                QqGroup.ARTISTS -> qqArtistCard(entry)?.let { cards[it.id] = it }
            }
        }
        offset += rows.length()
        val more = data.optBoolean("HasMore") || data.optInt("HasMore") == 1 || data.optInt("hasmore") == 1 || offset < total
        if ((more || rows.length() > 0) && before == playlists.size + cards.size)
            throw IOException("Incomplete collection")
        if (!more) break
        if (offset >= 20_000) throw IOException("Collection too large")
    }
    return QqResult(playlists = playlists.values.toList(), artists = if (singers) cards.values.toList() else emptyList(),
        albums = if (group == QqGroup.ALBUMS) cards.values.toList() else emptyList())
}

private suspend fun <T> optional(block: suspend () -> T): T? =
    try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

/** Publish independent panels on the caller's Main context. Never replace cached rows with a failed response. */
internal suspend fun QqGateway.library(previous: QqShelf, show: (QqShelf) -> Unit) = coroutineScope {
    var shelf = previous.copy(missing = emptySet())
    fun publish(updated: QqShelf) {
        ensureActive()
        shelf = updated
        show(updated)
    }
    val account = async { optional { api.accountProfile() } }
    launch {
        val membership = async { optional { call("VipLogin.VipLoginInter", "vip_login_base", JSONObject()) } }
        val profile = account.await()
        if (profile != null) publish(shelf.copy(name = profile.nickname.ifBlank { shelf.name },
            avatar = profile.avatarUrl?.let(::qqAvatar) ?: shelf.avatar))
        val vip = membership.await()
        if (profile != null || vip != null) publish(shelf.copy(benefits = mergeVip(profile?.benefits, vip)))
    }
    val who = async { optional { collectionId(account.await()?.collectionId) } }
    for (group in QqGroup.entries) launch {
        val uid = who.await()
        val page = if (uid == null) null else optional {
            withContext(Dispatchers.IO) { readPersonal(group, uid, ::call, ::playlist) }
        }
        publish(if (page == null) shelf.copy(missing = shelf.missing + group) else when (group) {
            QqGroup.SAVED -> shelf.copy(saved = page.playlists)
            QqGroup.ALBUMS -> shelf.copy(albums = page.albums)
            QqGroup.ARTISTS -> shelf.copy(artists = page.artists)
        })
    }
    val directory = optional { api.directory() }
    if (directory != null) publish(shelf.copy(lists = directory))
    directory != null
}
