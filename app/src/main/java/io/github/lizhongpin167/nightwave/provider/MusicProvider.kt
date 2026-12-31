package io.github.lizhongpin167.nightwave.provider

import android.content.Intent
import io.github.lizhongpin167.nightwave.provider.apple.appleEnabled
import androidx.activity.ComponentActivity
import io.github.lizhongpin167.nightwave.R
import io.github.lizhongpin167.nightwave.orbit.*
import io.github.lizhongpin167.nightwave.ui.ListeningMode
import io.github.lizhongpin167.nightwave.ui.PlayerPort

// Durable names, independent of translated labels and enum order.
internal enum class MusicSource(val key: String, val title: String, val cover: Int, val detail: String) {
    LOCAL("local", "我的音乐", R.drawable.local_tide, "听本地音乐，或连接您的服务器"),
    SPOTIFY("spotify", "Spotify", R.drawable.spotify_icon, "连接账号，收听歌单与收藏"),
    QQ("qqmusic", "QQ 音乐", R.drawable.qq_wave, "扫码登录，听收藏和歌单"),
    KUGOU("kugou", "酷狗音乐", R.drawable.kg_tide, "搜索酷狗曲库"),
    APPLE("apple", "Apple Music", R.drawable.voyage_1, "授权后收听个人资料库中的歌曲");

    val mode get() = if (this == LOCAL) ListeningMode.LOCAL else ListeningMode.ONLINE
    val usesLibraryPlayer get() = this == LOCAL || this == QQ || this == KUGOU
    val selectable get() = when (this) {
        APPLE -> appleEnabled
        else -> true
    }
    companion object {
        val available get() = entries.filter { it.selectable }
        fun restore(mode: ListeningMode?, key: String?) = when (mode) {
            null -> null
            ListeningMode.LOCAL -> LOCAL
            ListeningMode.ONLINE -> available.find { it.mode == mode && it.key == key } ?: SPOTIFY
        }
    }
}

internal data class SharedItem(val source: MusicSource, val uri: String)
internal fun parseSharedItem(text: String?) = sharedMusic(text)?.let { SharedItem(MusicSource.SPOTIFY, it) }

internal interface ProviderAccount {
    val status: String
    val authorize: (() -> Unit)? get() = null
    val canSignOut: Boolean get() = false
    fun signOut() {}
}

internal enum class Section(val label: String, val unit: String = "") {
    SAVED("我的收藏", "首"), LISTS("我的歌单", "个"), ALBUMS("收藏专辑", "张"),
    FOLLOWING("关注歌手"), RECENT("最近播放"), FREQUENT("常听歌曲")
}

internal data class LibraryItem(val section: Section, val count: Int? = null) {
    val caption get() = count?.let { "$it ${section.unit}" }.orEmpty()
}

internal interface ProviderLibrary {
    val shortcuts: List<LibraryItem>
    val playlists: List<Row>
    val albums: List<Row>
}

internal fun interface ProviderSearch {
    suspend fun results(term: String, group: SearchGroup, offset: Int): Hits
}

internal interface ProviderCatalog {
    suspend fun resolve(item: Row): Row
    suspend fun playlist(item: Row): Shelf
}

// No Compose UI in the adapter contract. Absent capabilities must not fabricate actions.
internal interface MusicProvider {
    val source: MusicSource
    val account: ProviderAccount
    val library: ProviderLibrary
    val search: ProviderSearch
    val catalog: ProviderCatalog
    val player: PlayerPort
    val summary get() = account.status
    val blockedReason: String? get() = null
    fun start() {}
    fun release() {}
    fun callback(intent: Intent) {}
    val readyForLinks: Boolean get() = false
    fun open(item: SharedItem): Boolean = false
}

internal fun MusicSource.createProvider(host: ComponentActivity, restart: () -> Unit) = when (this) {
    MusicSource.SPOTIFY -> SpotifyProvider(OrbitController(host, restart))
    else -> error("Expected a Spotify source")
}
