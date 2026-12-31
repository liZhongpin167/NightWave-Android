package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.*
import java.security.MessageDigest

internal val kgTiers = listOf("STANDARD", "EXHIGH", "LOSSLESS", "HI_RES")
internal fun kgBadge(id: String?) = when (id) {
    "STANDARD" -> "SD"
    "EXHIGH" -> "HQ"
    "LOSSLESS" -> "SQ"
    "HI_RES" -> "Hi-Res"
    else -> null
}

internal enum class KgHit { NONE, PARTIAL, FULL }
internal fun kgHit(length: Long, bytes: Long) = when {
    bytes <= 0 -> KgHit.NONE
    length > 0 && bytes >= length -> KgHit.FULL
    else -> KgHit.PARTIAL
}

internal data class KgReport(val tier: String, val format: String, val rate: Int, val trial: Boolean,
    val hit: KgHit = KgHit.NONE)

internal class KgTicket(val address: PlaybackAddress, val report: KgReport, val key: String?) {
    fun reusable(now: Long) = key != null && (address.expiresAtEpochMs ?: 0L) > now + 5000
}

internal fun kgSongKey(song: SourceTrackDetails): String {
    val t = song.track
    return listOf(t.identity.sourceId, t.identity.accountId, t.identity.remoteId,
        t.opaqueData["catalogId"], t.opaqueData["mediaId"]).joinToString("") { "${it?.length}:$it" }
}

internal fun kgTicket(song: SourceTrackDetails, result: SourcePlaybackResource,
                     address: PlaybackAddress): KgTicket {
    val report = KgReport(result.qualityId, result.actualFormat ?: result.format, result.bitRate, result.trial)
    // Never store a ticket, header, account id or signed path in SimpleCache metadata.
    val key = if (result.trial || result.verificationPending || result.qualityId !in kgTiers ||
        result.accountId.isNullOrBlank() || result.accountId != song.track.identity.accountId ||
        address.expiresAtEpochMs == null) null else {
        val raw = listOf(kgSongKey(song), report.tier, report.format, report.rate).joinToString("|")
        "kg9:" + MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
            .joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }
    }
    return KgTicket(address, report, key)
}
