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
internal class QqGateway(
    val owner: String,
    http: okhttp3.OkHttpClient = com.lladlam.melox.core.network.MeloXHttpClient.shared,
    private val session: () -> QQMusicSession
) {
    internal val api = QQMusicApiClient(session, http)
    private val songs = QQMusicPlaylistClient(session, http)
    val catalog by lazy { QqCatalog(this) }
    val browseCache = QqBrowseCache()
    private val publicIdLock = Mutex()
    private var publicId: String? = null

    fun track(item: JSONObject): Track? = songs.parseTrack(item)?.nightTrack(owner)
    fun playlist(item: JSONObject): MusicPlaylistSummary? = api.parsePlaylist(item)

    // A one-row preview is not a playlist snapshot or evidence of like membership.
    suspend fun likedCover(list: MusicPlaylistSummary): String {
        require(list.dirId == 201)
        return songs.detail(list.copy(trackCount = null), pageSize = 1)
            .tracks.firstOrNull()?.nightTrack(owner)?.cover.orEmpty()
    }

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
        val local = user.cookie.split(';').asReversed().firstNotNullOfOrNull { token ->
            if (token.substringBefore('=').trim().equals("euin", ignoreCase = true))
                token.substringAfter('=', "").asCollectionId() else null
        }
        val value = local ?: profileId?.asCollectionId() ?: run {
            val info = call("music.UserInfo.userInfoServer", "GetLoginUserInfo", JSONObject())
            collectionIdOf(info.optJSONObject("info"), info)
        } ?: throw IOException("QQ public identifier unavailable")
        value.also { publicId = it }
    }
}

private suspend fun <T> optional(block: suspend () -> T): T? =
    try { block() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

// A failed read never erases a good snapshot. On a first load the valid rows are still useful.
internal fun QqShelf.withPanel(group: QqGroup, page: QqResult, issue: QqReadIssue?): QqShelf {
    val next = if (issue == null) issues - group else issues + (group to issue)
    fun <T> rows(old: List<T>, fresh: List<T>) =
        if (issue == null || old.isEmpty()) fresh else old
    return when (group) {
        QqGroup.SAVED -> copy(issues = next, saved = rows(saved, page.playlists))
        QqGroup.ALBUMS -> copy(issues = next, albums = rows(albums, page.albums))
        QqGroup.ARTISTS -> copy(issues = next, artists = rows(artists, page.artists))
    }
}

/** Publish on the caller's Main context. A category retry does not refresh unrelated panels or VIP. */
internal suspend fun QqGateway.library(previous: QqShelf, plan: QqReadPlan = QqReadPlan.all,
                                      show: (QqShelf) -> Unit) = coroutineScope {
    var shelf = previous
    fun publish(updated: QqShelf) {
        ensureActive()
        shelf = updated
        show(updated)
    }
    val account = if (plan.profile) async { optional { api.accountProfile() } } else null
    if (account != null) launch {
        val membership = async { optional { call("VipLogin.VipLoginInter", "vip_login_base", JSONObject()) } }
        val profile = account.await()
        if (profile != null) publish(shelf.copy(name = profile.nickname.ifBlank { shelf.name },
            avatar = profile.avatarUrl?.let(::qqAvatar) ?: shelf.avatar))
        val vip = membership.await()
        if (profile != null || vip != null) publish(shelf.copy(benefits = mergeVip(profile?.benefits, vip)))
    }
    if (plan.groups.isNotEmpty()) launch {
        val id = try {
            collectionId(account?.await()?.collectionId)
        } catch (e: Exception) {
            val reason = e.qqIssue(QqProblem.ACCOUNT_ID)
            for (group in plan.groups) publish(shelf.withPanel(group, QqResult(), reason))
            return@launch
        }
        for (group in plan.groups) launch {
            try {
                val page = withContext(Dispatchers.IO) { readPersonal(group, id, ::call, ::playlist) }
                publish(shelf.withPanel(group, page, null))
            } catch (e: Exception) {
                val partial = (e as? QqPanelFailure)?.partial ?: QqResult()
                publish(shelf.withPanel(group, partial, e.qqIssue()))
            }
        }
    }
    if (plan.directory) {
        try {
            val lists = api.directory()
            publish(shelf.copy(lists = lists, directoryIssue = null))
        } catch (e: Exception) {
            publish(shelf.copy(directoryIssue = e.qqIssue()))
        }
    }
    Unit
}
