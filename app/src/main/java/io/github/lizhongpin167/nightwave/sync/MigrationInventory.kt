package io.github.lizhongpin167.nightwave.sync

import com.musicone.source.sdk.SourcePage
import com.musicone.source.sdk.SourceTrackDetails
import io.github.lizhongpin167.nightwave.provider.qq.QqSongKey
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

/**
 * Membership for ONE confirmed import, accessed under the destination lane. The preview
 * contains only playable candidates. Never use its omissions as permission to write.
 * Check the live directory on every addition; rebuild after a change, 16 writes or 30 s.
 * Keep a separate set of receipts, so a lagging server page can't trigger a repeat.
 */
internal class MigrationInventory(
    private val revision: () -> Long = { 0L },
    private val now: () -> Long = { System.nanoTime() / 1_000_000 }
) {
    private var directory: String? = null
    private var expected = -1
    private var observed = -1L
    private var fetched = 0L
    private var writes = 0
    private var members: Set<String>? = null
    private val added = hashSetOf<String>()
    var changedQqList: String? = null

    suspend fun add(
        list: String, count: Int?, keys: Set<String>, allowed: () -> Boolean,
        read: suspend () -> Set<String>?, live: suspend () -> Boolean,
        dispatch: LikeDispatch? = null,
        write: suspend () -> Unit
    ): LikeResult {
        currentCoroutineContext().ensureActive()
        if (!allowed() || list.isBlank() || keys.isEmpty()) return LikeResult.CHANGED
        if (directory != null && directory != list) return LikeResult.CHANGED
        directory = list
        if (keys.any { it in added }) return LikeResult.PRESENT
        val epoch = revision()
        val size = count?.takeIf { it >= 0 }
        if (size == null || expected != size || observed != epoch || writes >= 16 ||
            now() - fetched !in 0L until 30_000L) members = null
        if (members == null && size != null) {
            val snapshot = read()
            currentCoroutineContext().ensureActive()
            if (!allowed()) return LikeResult.CHANGED
            if (revision() == epoch) {
                members = snapshot
                observed = epoch
                expected = size
                fetched = now()
                writes = 0
            }
        }
        val intent = dispatch ?: LikeDispatch()
        val outcome = try {
            addOnce(allowed, contains = {
                val verified = members?.takeIf { !intent.started && observed == revision() }
                if (verified == null) live() else keys.any { it in verified }
            }, write = {
                currentCoroutineContext().ensureActive()
                if (!allowed()) throw MigrationChanged()
                // The checked providers signal their own, later transport boundary.
                if (dispatch == null) intent.begin()
                write()
            }, verify = false, requireReceipt = true, onFailure = intent::failed)
        } catch (failure: Exception) {
            members = null
            throw failure
        }
        if (outcome == LikeResult.ADDED) {
            added.addAll(keys)
            expected++
            writes++
        } else if (intent.started) members = null
        return outcome
    }
}

internal fun QqSongKey.membershipIds() = buildSet {
    if (mid.isNotBlank()) add("m:" + mid)
    numeric?.let { add("n:" + it) }
    if (local.isNotBlank()) add("l:" + local)
}

internal data class KgWriteIdentity(val standard: String, val aliases: Set<String>)

// The provider checks all quality hashes for membership but writes the STANDARD hash.
// Pin the actual hash at review time, not just the search result's display ID.
internal fun SourceTrackDetails.kgWriteIdentity(): KgWriteIdentity? {
    val id = track.identity.remoteId
    if (!exactKgId(id) || !stableId.removePrefix("kugou-").equals(id, true)) return null
    val values = mutableMapOf<String, String>()
    try {
        val raw = track.opaqueData["qualityIds"]
            ?: if (payload.encoded.startsWith("{")) JSONObject(payload.encoded).optString("qualityIds") else ""
        if (raw.isNotBlank()) {
            val json = JSONObject(raw)
            for (key in json.keys()) values[key] = json.getString(key)
        }
        for (quality in qualities) if (quality.payload.format == "kugou.quality" && quality.payload.encoded.isNotBlank()) {
            values[quality.id] = quality.payload.encoded
        }
    } catch (_: org.json.JSONException) { return null }
    val standard = values["STANDARD"] ?: id.takeIf { values.isEmpty() } ?: return null
    if (!exactKgId(standard) || !standard.equals(id, true)) return null
    val aliases = (values.values + id).filter(::exactKgId).mapTo(hashSetOf()) { it.lowercase() }
    return KgWriteIdentity(standard.lowercase(), aliases)
}

// Include non-playable slots. An incomplete page is never an absence: use the SDK's
// own per-song membership read when a full inventory cannot be established.
internal suspend fun kgInventory(owner: String, count: Int?, allowed: () -> Boolean,
                                fetch: suspend (String?) -> SourcePage<SourceTrackDetails>): Set<String>? {
    if (count == null || count < 0) return null
    val ids = hashSetOf<String>()
    val cursors = hashSetOf<String>()
    var cursor: String? = null
    var slots = 0
    do {
        currentCoroutineContext().ensureActive()
        if (!allowed()) throw MigrationChanged()
        val page = fetch(cursor)
        for (item in page.items) {
            val id = item.track.identity
            if (id.accountId != owner || id.sourceId != "com.musicone.source.kugou") throw MigrationChanged()
            if (!exactKgId(id.remoteId) || !item.stableId.removePrefix("kugou-").equals(id.remoteId, true))
                return null
            ids += id.remoteId.lowercase()
        }
        slots += page.items.size
        cursor = page.nextCursor
        if (slots > count || (cursor != null && (cursor.isBlank() || !cursors.add(cursor) || page.items.isEmpty())))
            return null
    } while (cursor != null)
    return ids.takeIf { slots == count }
}
