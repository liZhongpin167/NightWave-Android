package io.github.lizhongpin167.nightwave.provider.qq

import com.lladlam.melox.core.music.model.MusicPlaylistSummary
import com.lladlam.melox.core.provider.qqmusic.QQServiceError
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject

internal enum class QqProblem { ACCOUNT_ID, NETWORK, BUSY, ACCOUNT, SERVICE, FORMAT, INCOMPLETE }

internal data class QqReadIssue(
    val problem: QqProblem, val offset: Int = 0, val received: Int = 0, val accepted: Int = 0,
    val http: Int? = null, val business: Int? = null
)

internal fun Exception.qqIssue(otherwise: QqProblem = QqProblem.FORMAT): QqReadIssue = when (this) {
    is CancellationException -> throw this
    is QqPanelFailure -> issue
    is QQServiceError -> QqReadIssue(when {
        http == 429 -> QqProblem.BUSY
        http == 401 || business in setOf(1000, 104400, 104401) -> QqProblem.ACCOUNT
        else -> QqProblem.SERVICE
    }, http = http, business = business)
    is SocketTimeoutException, is UnknownHostException, is SocketException -> QqReadIssue(QqProblem.NETWORK)
    else -> QqReadIssue(otherwise)
}

// A partial result may be shown, but is never used to infer "not saved".
internal class QqPanelFailure(val issue: QqReadIssue, val partial: QqResult = QqResult()) :
    IOException("QQ Music library: ${issue.problem}")

internal data class QqReadPlan(
    val groups: Set<QqGroup>, val directory: Boolean, val profile: Boolean = false
) {
    companion object {
        val all = QqReadPlan(QqGroup.entries.toSet(), directory = true, profile = true)
        fun single(group: QqGroup?) = QqReadPlan(setOfNotNull(group), directory = group == null)
    }
}

private data class PersonalPage(val rows: JSONArray, val total: Int?, val more: Boolean?, val conflicting: Boolean)
private const val MAX_PERSONAL_ROWS = 20_000

private fun JSONObject.page(group: QqGroup): PersonalPage {
    fun invalid(): Nothing = throw IOException("Invalid QQ library page")
    fun value(key: String) = opt(key)?.toString() ?: invalid()
    for (key in listOf("code", "retCode", "retcode")) {
        if (has(key)) {
            val code = value(key).toIntOrNull() ?: invalid()
            if (code != 0) throw QQServiceError(business = code)
        }
    }
    val countKeys = if (group == QqGroup.ALBUMS) listOf("total", "totalalbum", "Total") else listOf("total", "Total")
    val totals = countKeys.filter(::has).map {
        value(it).toIntOrNull()?.takeIf { n -> n >= 0 } ?: invalid()
    }.distinct()
    val flags = listOf("HasMore", "hasmore", "hasMore", "has_more").filter(::has).map {
        when (value(it).lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> invalid()
        }
    }.distinct()
    val total = totals.firstOrNull()
    val more = flags.firstOrNull()
    val key = when (group) {
        QqGroup.ARTISTS -> listOf("List", "list")
        QqGroup.ALBUMS -> listOf("v_list", "albumlist")
        QqGroup.SAVED -> listOf("v_list", "cdlist")
    }.firstOrNull(::has)
    // Some empty responses omit the repeated field, but an unknown payload is not an empty library.
    val rows = when {
        key != null -> optJSONArray(key) ?: invalid()
        keys().asSequence().any { (optJSONArray(it)?.length() ?: 0) > 0 } -> invalid()
        total == 0 || more == false -> JSONArray()
        else -> invalid()
    }
    return PersonalPage(rows, total, more, totals.size > 1 || flags.size > 1)
}

internal suspend fun readPersonal(group: QqGroup, id: String,
    request: suspend (String, String, JSONObject) -> JSONObject,
    parse: (JSONObject) -> MusicPlaylistSummary?): QqResult {
    val playlists = linkedMapOf<String, MusicPlaylistSummary>()
    val cards = linkedMapOf<String, QqCard>()
    val singers = group == QqGroup.ARTISTS
    val (module, method, key) = when (group) {
        QqGroup.SAVED -> Triple("music.musicasset.PlaylistFavRead", "CgiGetPlaylistFavInfo", "uin")
        QqGroup.ALBUMS -> Triple("music.musicasset.AlbumFavRead", "CgiGetAlbumFavInfo", "euin")
        QqGroup.ARTISTS -> Triple("music.concern.RelationList", "GetFollowSingerList", "HostUin")
    }
    fun snapshot() = QqResult(playlists = playlists.values.toList(),
        artists = if (singers) cards.values.toList() else emptyList(),
        albums = if (group == QqGroup.ALBUMS) cards.values.toList() else emptyList())

    val seenPages = hashSetOf<List<String>>()
    var offset = 0
    var invalid: QqReadIssue? = null
    var reported: Int? = null
    while (true) {
        currentCoroutineContext().ensureActive()
        val page = try {
            request(module, method, JSONObject().put(key, id)
                .put(if (singers) "From" else "offset", offset).put(if (singers) "Size" else "size", 50))
                .page(group)
        } catch (e: Exception) {
            throw QqPanelFailure(e.qqIssue().copy(offset = offset), snapshot())
        }
        currentCoroutineContext().ensureActive()
        if (reported == null) reported = page.total
        val count = page.rows.length()
        if (count > MAX_PERSONAL_ROWS - offset) {
            throw QqPanelFailure(QqReadIssue(QqProblem.INCOMPLETE, offset, count), snapshot())
        }
        val ids = ArrayList<String>(count)
        for (i in 0 until count) {
            val row = page.rows.optJSONObject(i) ?: continue
            if (group == QqGroup.SAVED) {
                val list = parse(row) ?: continue
                playlists[list.id.value] = list
                ids.add(list.id.value)
            } else {
                val card = (if (singers) qqArtistCard(row, allowUnnamed = true)
                    else qqAlbumCard(row, allowUnnamed = true)) ?: continue
                if (card.title.isNotEmpty() || card.id !in cards) cards[card.id] = card
                ids.add(card.id)
            }
        }
        fun issue(problem: QqProblem) = QqReadIssue(problem, offset, count, ids.size)
        if (count != ids.size && invalid == null) invalid = issue(QqProblem.FORMAT)
        if (count > 0 && (ids.isEmpty() || !seenPages.add(ids.sorted()))) {
            throw QqPanelFailure(invalid ?: issue(QqProblem.INCOMPLETE), snapshot())
        }
        // Offsets count raw rows. A boundary overlap can be a valid page, a loop cannot.
        val next = offset + count
        // Parse before rejecting contradictory metadata so first-time users still see valid cards.
        val remaining = reported?.minus(next)
        val changed = page.total != null && page.total != reported
        val badEnd = remaining != null && page.more != null && page.more != (remaining > 0)
        if (page.conflicting || changed || (remaining != null && remaining < 0) || badEnd) {
            throw QqPanelFailure(issue(QqProblem.INCOMPLETE), snapshot())
        }
        if (page.more != true && (remaining ?: 0) == 0) break
        if (count == 0 || next >= MAX_PERSONAL_ROWS) {
            throw QqPanelFailure(issue(QqProblem.INCOMPLETE), snapshot())
        }
        offset = next
    }
    invalid?.let { throw QqPanelFailure(it, snapshot()) }
    return snapshot()
}
