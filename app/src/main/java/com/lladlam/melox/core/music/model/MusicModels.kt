// MiMo Music 1.3.1 / MeloX-Android, GPL-3.0. NightWave 2026-12-25: see THIRD_PARTY_NOTICES.md.
// NightWave: omit unused catalogue DTOs and metadata variants; retain persisted identifiers.
package com.lladlam.melox.core.music.model

/** Music service that owns a resource. IDs are only unique together with [MusicSource]. */
enum class MusicSource(
    val storageValue: String,
    val displayName: String,
) {
    QQMusic("qq_music", "QQ音乐"),
    Kugou("kugou", "酷狗音乐"),
    KugouLite("kugou_lite", "酷狗概念版"),
    Kuwo("kuwo", "酷我音乐"),
    AppleMusic("apple_music", "Apple Music"),
    Bilibili("bilibili", "Bilibili"),
    Spotify("spotify", "Spotify"),
    YouTubeMusic("youtube_music", "YouTube Music"),
    Jellyfin("jellyfin", "Jellyfin"),
    Qishui("qishui", "汽水音乐"),
    Local("local", "本地音乐");
}

data class MusicResourceId(
    val sourceId: SourceId,
    val value: String,
) {
    constructor(source: MusicSource, value: String) : this(SourceId.fromBuiltIn(source), value)

    /** Legacy built-in-only API. Unknown identities never fall back to a built-in. */
    val source: MusicSource get() = sourceId.builtIn
        ?: error("Source ${sourceId.value} is not a built-in music source")
    init {
        require(value.isNotBlank()) { "music resource id must not be blank" }
    }
}

data class MusicArtistRef(
    val id: MusicResourceId? = null,
    val name: String,
)

data class MusicAlbumRef(
    val id: MusicResourceId? = null,
    val name: String,
    val artworkUrl: String? = null,
)

enum class TrackAvailability {
    Unknown,
    Playable,
    PreviewOnly,
    LoginRequired,
    SubscriptionRequired,
    RegionRestricted,
    CopyrightRestricted,
    Unavailable,
}

/**
 * Provider-only identifiers that must survive mapping into the common model.
 * They intentionally never leak into Compose or Media3 APIs.
 */
sealed interface ProviderTrackMetadata {
    data object Empty : ProviderTrackMetadata

    data class QQMusic(
        val songMid: String,
        val mediaMid: String? = null,
        val numericSongId: Long? = null,
        val songType: Int = 0,
    ) : ProviderTrackMetadata
}

data class MusicTrack(
    val id: MusicResourceId,
    val title: String,
    val artists: List<MusicArtistRef>,
    val album: MusicAlbumRef? = null,
    val artworkUrl: String? = album?.artworkUrl,
    val durationMs: Long? = null,
    val availability: TrackAvailability = TrackAvailability.Unknown,
    val providerMetadata: ProviderTrackMetadata = ProviderTrackMetadata.Empty,
    /** Best quality advertised by the provider's search response, when it exposes one. */
    val bestQuality: AudioQualityTier? = null,
    /** Best advertised bitrate in bits per second, when known. */
    val bestBitrate: Int? = null,
    /** Opaque persistence extensions, never passed to plugin code or used for network authorization. */
    val persistenceExtras: String? = null,
    /** Optional source-local identifier for the track within its album. */
    val albumTrackId: String? = null,
    val isrc: String? = null,
) {
    val artistText: String
        get() = artists.joinToString(" / ") { it.name }.ifBlank { "未知歌手" }
}

/** Provider-neutral playlist card used by Home and Library experiences. */
data class MusicPlaylistSummary(
    val id: MusicResourceId,
    val title: String,
    val artworkUrl: String? = null,
    val creatorName: String? = null,
    val description: String? = null,
    val trackCount: Int? = null,
    val playCount: Long? = null,
    val isEditable: Boolean? = null,
    val dirId: Int = 0,
)

data class MusicPlaylistDetail(
    val summary: MusicPlaylistSummary,
    val tracks: List<MusicTrack>,
    val total: Long? = null,
    /** Upstream resource pagination may differ from track count (e.g. Bilibili multi-part videos). */
    val hasMore: Boolean? = null,
    /** Optional source-local member IDs in the same order as tracks. */
    val memberIds: List<String>? = null,
)

enum class AudioQualityTier {
    Standard,
    High,
    Lossless,
    HiResolution,
    Immersive,
    Master,
}

sealed interface PlaybackResolution {
    data class Playable(
        val url: String,
        val requestHeaders: Map<String, String> = emptyMap(),
        val requestedQuality: AudioQualityTier,
        val actualQuality: AudioQualityTier? = null,
        val bitrate: Int? = null,
        val format: String? = null,
        val expiresAtEpochMs: Long? = null,
        /** Opaque host credential reference; never a token. */
        val credentialReference: String? = null,
    ) : PlaybackResolution

    data class Preview(
        val url: String,
        val durationMs: Long? = null,
        /** 与 [Playable.requestHeaders] 同理：试听直链也可能需要覆盖全局 Referer/UA。 */
        val requestHeaders: Map<String, String> = emptyMap(),
    ) : PlaybackResolution

    data object LoginRequired : PlaybackResolution
    data object SubscriptionRequired : PlaybackResolution
    data object RegionRestricted : PlaybackResolution
    data object CopyrightRestricted : PlaybackResolution

    data class Unavailable(
        val reason: String? = null,
    ) : PlaybackResolution
}
