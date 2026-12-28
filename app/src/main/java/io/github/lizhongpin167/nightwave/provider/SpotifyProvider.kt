package io.github.lizhongpin167.nightwave.provider

import android.content.Intent
import io.github.lizhongpin167.nightwave.orbit.*
import io.github.lizhongpin167.nightwave.ui.PlayerPort
import io.github.lizhongpin167.nightwave.ui.Block

internal class SpotifyProvider(val controller: OrbitController) : MusicProvider, ProviderLibrary, ProviderCatalog, ProviderAccount {
    override val authorize: () -> Unit = { controller.login() }
    override val account get() = this
    override val canSignOut get() = controller.hasGrant && controller.canStopProvider
    override fun signOut() { if (canSignOut) controller.logout() }
    override val library get() = this
    override val playlists get() = controller.lists?.rows.orEmpty().filter { it.uri != null }
    override val albums get() = controller.feeds[Block.ALBUMS].orEmpty()
    override val shortcuts get() = with(controller) {
        listOf(LibraryItem(Section.SAVED, saved?.total), LibraryItem(Section.LISTS, lists?.total),
            LibraryItem(Section.ALBUMS, albums.size.takeIf { !moreAlbums && it > 0 }),
            LibraryItem(Section.FOLLOWING), LibraryItem(Section.RECENT), LibraryItem(Section.FREQUENT))
    }
    override val search = ProviderSearch { term, group, offset ->
        parseHits(controller.explore.get(searchPath(term, group, offset)), group, offset)
    }
    override val catalog get() = this
    override suspend fun resolve(item: Row) = controller.explore.resolve(item)
    override suspend fun playlist(item: Row) = controller.playlistContents(item).shelf
    override val source = MusicSource.SPOTIFY
    override val player: PlayerPort get() = controller
    override val status get() = with(controller) {
        when {
            !enabled -> "已停用"
            connected -> listOfNotNull("已连接", saved?.let { "收藏 " + it.total + " 首" },
                lists?.let { "歌单 " + it.total + " 个" }).joinToString(" · ")
            pending -> "等待授权"
            busy -> "连接中"
            else -> "未连接"
        }
    }
    override val blockedReason get() = with(controller) {
        when {
            local && track?.playing == true -> "请先暂停本机播放，再切换音源"
            pending -> "请先完成或取消授权"
            accountBusy -> "正在处理操作，请稍后切换"
            else -> null
        }
    }
    override fun start() = controller.connect()
    override fun release() = controller.release()
    override fun callback(intent: Intent) = controller.callback(intent)
    override val readyForLinks get() = controller.connected
    override fun open(item: SharedItem): Boolean {
        if (item.source != source || !controller.connected) return false
        controller.expanded = false
        controller.push(sharedRow(item.uri))
        return true
    }
}
