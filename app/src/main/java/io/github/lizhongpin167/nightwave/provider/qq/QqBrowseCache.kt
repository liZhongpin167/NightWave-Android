package io.github.lizhongpin167.nightwave.provider.qq

/** Owned by one QqGateway. No Activity, credentials or global cache; discarded on sign-out. */
internal class QqBrowseCache {
    data class Page(val number: Int = 0, val rows: QqResult = QqResult()) {
        fun next(kind: QqKind, incoming: QqResult): Page {
            if (number == 0) return Page(1, incoming)
            // Keep intentional repeats in albums, but stop if a server repeats a complete page.
            val tracks = when {
                incoming.tracks.isEmpty() -> rows.tracks
                kind != QqKind.ALBUM -> (rows.tracks + incoming.tracks).distinctBy { it.id }
                rows.tracks.takeLast(incoming.tracks.size).map { it.id } == incoming.tracks.map { it.id } -> rows.tracks
                else -> rows.tracks + incoming.tracks
            }
            val albums = (rows.albums + incoming.albums).distinctBy { it.id }
            val lists = (rows.playlists + incoming.playlists).distinctBy { it.id }
            val grew = tracks.size > rows.tracks.size || albums.size > rows.albums.size ||
                lists.size > rows.playlists.size
            return Page(number + 1, rows.copy(tracks = tracks, albums = albums, playlists = lists,
                more = grew && incoming.more))
        }
    }

    private data class Entry(val saved: Long, val page: Page)
    private val recent = LinkedHashMap<Pair<QqKind, String>, Entry>(12, .75f, true)

    @Synchronized operator fun get(kind: QqKind, id: String): Page? =
        recent[kind to id]?.takeIf { System.nanoTime() - it.saved in 0 until 300_000_000_000L }?.page

    @Synchronized operator fun set(kind: QqKind, id: String, page: Page) {
        val key = kind to id
        if (page.number > 10) {
            recent.remove(key)
            return
        }
        recent[key] = Entry(System.nanoTime(), page)
        if (recent.size > 10) recent.remove(recent.keys.first())
    }
}
