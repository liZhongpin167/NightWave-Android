package io.github.lizhongpin167.nightwave.playback

import com.musicone.source.sdk.SourceTrackDetails
import io.github.lizhongpin167.nightwave.data.trackId
import io.github.lizhongpin167.nightwave.provider.kugou.albumId
import io.github.lizhongpin167.nightwave.provider.kugou.coverUrl
import org.json.JSONObject

private val scopeDigest = Regex("[0-9a-f]{64}")
private val mediaId = Regex("[0-9a-fA-F]{32}")
private fun String.publicAlbum() = takeIf { it.toLongOrNull()?.let { n -> n > 0 && n.toString() == it } == true }.orEmpty()

// The account check is scoped to the individual song. Session identifiers, queue
// ids, artwork addresses and playback URLs never belong in today-listening.json.
internal data class KgListeningArt(val scope: String, val album: String, val image: String = "") {
    fun belongsTo(key: String, owner: String?): Boolean =
        !owner.isNullOrBlank() && trackId(key, owner) == scope

    // Search, playlists and recently played may supply different metadata for the same song.
    fun withFallback(old: KgListeningArt?): KgListeningArt {
        if (old == null || old.scope != scope || (album.isNotBlank() && old.album.isNotBlank() && album != old.album)) return this
        if (album.isNotBlank() && image.isNotBlank()) return this
        return copy(album = album.ifBlank { old.album }, image = image.ifBlank { old.image })
    }

    fun writeHint(row: JSONObject) {
        val id = album.publicAlbum()
        if (id.isNotEmpty() && scopeDigest.matches(scope)) {
            row.put("kgAlbum", id).put("kgScope", scope)
        }
    }

    override fun toString() = "KgListeningArt"
}

internal fun readKgListeningArt(row: JSONObject): KgListeningArt? {
    val album = (row.opt("kgAlbum") as? String)?.publicAlbum().orEmpty()
    val scope = row.opt("kgScope") as? String ?: return null
    return if (album.isNotEmpty() && scopeDigest.matches(scope)) KgListeningArt(scope, album) else null
}

internal fun kgListeningTrack(
    source: String, id: String, title: String, artist: String, song: SourceTrackDetails, owner: String?
): ListeningTrack? {
    val identity = song.track.identity
    if (owner.isNullOrBlank() || owner != identity.accountId || identity.sourceId != "com.musicone.source.kugou" ||
        !source.startsWith("kugou:") || !id.startsWith("$source:") || !mediaId.matches(identity.remoteId)) return null

    // The queue namespace changes on each selection; deduplicate by the authenticated
    // song identity rather than a transient position, title or selected bitrate.
    val stableId = trackId(owner, identity.remoteId.lowercase())
    val key = trackId("kugou", stableId)
    val hint = KgListeningArt(trackId(key, owner), song.albumId.publicAlbum(), song.coverUrl)
    return ListeningTrack("kugou", stableId, title, artist, kugouArt = hint, legacyKey = trackId(source, id))
}
