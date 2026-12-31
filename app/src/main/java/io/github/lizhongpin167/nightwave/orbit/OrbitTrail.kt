package io.github.lizhongpin167.nightwave.orbit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.lizhongpin167.nightwave.ui.PlaylistFilter

private const val MAX_VISITS = 18

// A visit, not a resource. Two visits to the same album have independent scroll and animation state.
internal class Destination(
    val item: Row, val origin: String?, val fromSong: Boolean, val saveKey: Long,
    val fromPlayer: Boolean = false
) {
    val playlistFilter = if (item.uri.kind() == "playlist") PlaylistFilter() else null
    var released = false
        private set
    var history: HistoryPage? = null
        set(value) { if (!released) field = value }
    var playlistPreview: Pair<Row, Shelf>? = null
        set(value) { if (!released) field = value }
    var artists: List<Row>? = null
        private set
    var works: Works? = null
        private set

    fun rememberArtists(choices: List<Row>) {
        if (!released && choices.isNotEmpty()) artists = choices
    }

    // A successful empty first page is also cached. A failed or cancelled request doesn't advance next.
    val initialWorksOffset: Int? get() = if (works == null && !released) 0 else null

    fun appendWorks(offset: Int, page: Works): Works? {
        val previous = works
        val expected = if (previous == null) 0 else previous.next
        if (released || offset != expected) return null
        return (previous ?: Works(emptyList(), emptyList(), null)).append(page).also { works = it }
    }

    fun release() {
        history = null
        playlistPreview = null
        artists = null
        works = null
        released = true
    }
}

internal class OrbitTrail(private val restorePlayer: () -> Unit = {}) {
    private val stack = mutableStateListOf<Destination>()
    // Logical navigation pops immediately. Only the browser being covered by
    // PlayerStage continues to render the departing visit until it is disposed.
    private var exiting by mutableStateOf<Destination?>(null)
    val entries get() = exiting?.let { stack.toList() + it } ?: stack.toList()
    val current get() = stack.lastOrNull()
    // An exiting visit still renders under the player but no longer owns a gesture.
    fun previewsPlayer(shown: Destination?, opened: Boolean, hasTrack: Boolean): Boolean =
        !opened && hasTrack && shown?.fromPlayer == true && shown === current
    var revision by mutableLongStateOf(0L)
        private set

    fun push(item: Row, origin: String? = null, fromSong: Boolean = false, fromPlayer: Boolean = false) {
        finishPlayerReturn()
        // The player is a separate parent, even if the same album is underneath it.
        val top = current
        if (!fromPlayer && top != null && top.fromSong == fromSong && top.item.uri == item.uri &&
            (item.uri != null || top.item.title == item.title)) return
        // The artist picker resolves a player link, not a separate browsing level.
        // Only replace a known choice; normal library pickers keep their own history.
        val playerChoice = !fromPlayer && !fromSong && top?.fromPlayer == true && top.fromSong &&
            item.uri?.startsWith("spotify:artist:") == true &&
            top.artists?.let { rows -> rows.size > 1 && rows.any { it.uri == item.uri } } == true
        if (playerChoice) stack.removeAt(stack.lastIndex).release()
        revision++
        if (stack.size >= MAX_VISITS) stack.removeAt(0).release()
        stack.add(Destination(item, origin, fromSong, revision, fromPlayer || playerChoice))
    }

    // An old callback must not pop the new top or fall through to the host tab.
    fun consumeBack(rendered: Long, holdExit: Boolean = false): Boolean {
        if (rendered != revision || exiting != null) return true
        revision++
        if (stack.isEmpty()) return false
        val departing = stack.removeAt(stack.lastIndex)
        departing.release()
        if (departing.fromPlayer) {
            if (holdExit) exiting = departing
            restorePlayer()
        }
        return true
    }

    fun finishPlayerReturn() {
        exiting = null
    }

    fun clear() {
        finishPlayerReturn()
        revision++
        stack.forEach { it.release() }
        stack.clear()
    }
}
