package io.github.lizhongpin167.nightwave.provider.qq

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.core.content.edit
import com.lladlam.melox.core.music.model.AudioQualityTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Expose only the three ordinary renditions that the QQ adapter can identify. */
internal val qqTiers = listOf(AudioQualityTier.Standard, AudioQualityTier.High, AudioQualityTier.Lossless)

internal enum class QqNetwork(val key: String, private val default: AudioQualityTier) {
    Wifi("wifi", AudioQualityTier.High),
    Mobile("mobile", AudioQualityTier.Standard);

    fun parse(value: String?): AudioQualityTier = qqTiers.firstOrNull { it.name == value } ?: default

    fun read(context: Context) = parse(context.preferences().getString(key, null))

    fun save(context: Context, tier: AudioQualityTier) {
        require(tier in qqTiers)
        context.preferences().edit { putString(key, tier.name) }
    }

    private fun Context.preferences() = getSharedPreferences("qq_stream_quality", Context.MODE_PRIVATE)

    companion object {
        fun current(context: Context): QqNetwork {
            val manager = context.getSystemService(ConnectivityManager::class.java) ?: return Mobile
            val caps = try {
                manager.getNetworkCapabilities(manager.activeNetwork)
            } catch (_: SecurityException) { null }
            return if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) Wifi else Mobile
        }
    }
}

/** A matched rendition is a provider hint, not the decoder's measured bitrate. */
internal data class QqQualityMatch(
    val requested: AudioQualityTier,
    val matched: AudioQualityTier?
) {
    // A seek is a byte range in the SAME representation, not a new quality decision.
    val resumeTier get() = matched ?: requested
    fun compatibleWith(next: AudioQualityTier?) = matched == null || next == null || next == matched
}

/** Media3 may open adjacent tracks concurrently. Never publish a late open over a newer one. */
internal class QqQualityHistory {
    class Ticket(val trackId: String)
    private val current = LinkedHashMap<String, Ticket>()
    private val entries = MutableStateFlow<Map<String, QqQualityMatch>>(emptyMap())
    val matches = entries.asStateFlow()

    @Synchronized fun start(trackId: String): Ticket {
        current.remove(trackId)
        val ticket = Ticket(trackId)
        current[trackId] = ticket
        if (current.size > 8) current.remove(current.keys.first())
        entries.value = entries.value.filterKeys { it != trackId && it in current }
        return ticket
    }

    @Synchronized fun opened(ticket: Ticket, result: QqQualityMatch) {
        if (current[ticket.trackId] === ticket) {
            entries.value = entries.value + (ticket.trackId to result)
        }
    }

    @Synchronized fun clear() {
        current.clear()
        entries.value = emptyMap()
    }
}
