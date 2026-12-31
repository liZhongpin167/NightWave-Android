package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.*
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject

private val fileHash = Regex("[0-9a-fA-F]{32}")
private val catalogNumber = Regex("[0-9]{0,24}")

// Stable within an account, including different releases of the same audio.
// This is NOT a runtime mediaId; restore always allocates a fresh queue namespace.
internal fun SourceTrackDetails.queueKey() = cacheId(listOf(track.identity.remoteId,
    track.opaqueData["catalogId"].orEmpty(), track.opaqueData["mediaId"].orEmpty()).joinToString(":"))

private fun storedArtwork(value: String?) = kgCover(value).takeIf {
    it.length <= 1536 && '?' !in it && '#' !in it && it.endsWith(".jpg", ignoreCase = true)
}.orEmpty()

// Do not serialize SDK objects, signed addresses, lyrics, cookies, grants or purchase information.
// Only keep the identifiers understood by KugouSourceMapping and public display metadata.
private fun SourceTrackDetails.storedSong(owner: String): JSONObject {
    require(track.identity.accountId == owner && track.identity.remoteId.matches(fileHash) && access.playable)
    val fields = track.opaqueData
    val ids = runCatching { JSONObject(fields["qualityIds"].orEmpty()) }.getOrDefault(JSONObject())
    val formats = JSONObject()
    for (tier in kgTiers) {
        val hash = ids.optString(tier)
        if (hash.matches(fileHash)) formats.put(tier, hash)
    }
    return JSONObject().put("hash", track.identity.remoteId)
        .put("catalog", fields["catalogId"].orEmpty().also { require(it.matches(catalogNumber)) })
        .put("media", fields["mediaId"].orEmpty().also { require(it.matches(catalogNumber)) })
        .put("formats", formats).put("title", track.title.take(512)).put("artist", artistsText.take(512))
        .put("album", album.take(512)).put("ms", durationMs.coerceIn(0, 86_400_000L))
        .put("cover", storedArtwork(coverUrl)).put("badge", access.badge?.name).put("trial", access.trialAvailable)
}

private fun JSONObject.song(owner: String): SourceTrackDetails {
    val hash = getString("hash").also { require(it.matches(fileHash)) }
    val formats = getJSONObject("formats")
    val tiers = kgTiers.filter { formats.has(it) }
    require(formats.length() == tiers.size && tiers.all { formats.getString(it).matches(fileHash) })
    val fields = mapOf(
        "catalogId" to getString("catalog").also { require(it.matches(catalogNumber)) },
        "mediaId" to getString("media").also { require(it.matches(catalogNumber)) },
        "qualityIds" to formats.toString()
    )
    val track = SourceTrack(TrackIdentity("com.musicone.source.kugou", owner, hash),
        getString("title"), listOf(getString("artist")), storedArtwork(optString("cover")), fields)
    val badge = optString("badge").takeIf { it.isNotEmpty() }?.let(TrackAccessBadge::valueOf)
    return SourceTrackDetails(track, "kugou-$hash", getString("album"), getLong("ms").coerceIn(0, 86_400_000L),
        access = TrackAccessInfo(badge, optBoolean("trial")),
        qualities = tiers.map { SourceAudioQuality(it, kgBadge(it) ?: it) })
}

// The small queue preference holds this file's generation, NOT a fallback list.
// A cancelled, stale, missing or partial snapshot must leave the player empty.
internal class KgQueueStore(private val file: File) {
    private val maxBytes = 8L * 1024 * 1024
    private val maxRows = 10_000

    @Synchronized fun save(token: String, queue: KgQueue, timeline: List<String>, valid: () -> Boolean): Boolean {
        if (!valid() || timeline.size !in 1..maxRows) return false
        val temp = File(file.path + ".pending")
        return try {
            val rows = JSONArray()
            for (id in timeline) {
                if (!valid()) return false
                rows.put(queue.items.getValue(id).storedSong(queue.owner))
            }
            val bytes = JSONObject().put("version", 1).put("token", token).put("owner", cacheId(queue.owner))
                .put("rows", rows).toString().toByteArray()
            if (bytes.size > maxBytes || !valid()) return false
            FileOutputStream(temp).use { out -> out.write(bytes); out.fd.sync() }
            if (!valid()) return false
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: Exception) {
            false // A cache failure must not interrupt playback.
        } finally { temp.delete() }
    }

    @Synchronized fun load(token: String, owner: String, index: Int, key: String?): KgQueue? {
        if (owner.isBlank() || key.isNullOrBlank() || file.length() !in 1..maxBytes) return null
        return try {
            val root = JSONObject(file.readText())
            if (root.getInt("version") != 1 || root.getString("token") != token ||
                root.getString("owner") != cacheId(owner)) return null
            val rows = root.getJSONArray("rows")
            if (rows.length() !in 1..maxRows || index !in 0 until rows.length()) return null
            val songs = List(rows.length()) { rows.getJSONObject(it).song(owner) }
            if (songs[index].queueKey() != key) return null
            kgQueue(owner, songs, index)
        } catch (_: Exception) { null }
    }

    @Synchronized fun forget(valid: () -> Boolean) {
        if (valid()) file.delete()
    }
}
