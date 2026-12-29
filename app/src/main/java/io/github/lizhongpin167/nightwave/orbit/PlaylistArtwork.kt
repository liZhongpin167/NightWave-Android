package io.github.lizhongpin167.nightwave.orbit

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import io.github.lizhongpin167.nightwave.ui.LocalTabArtwork
import io.github.lizhongpin167.nightwave.ui.artworkShape
import io.github.lizhongpin167.nightwave.ui.tabArtwork

/** The same playlist may be visible in a shortcut, a rail and a prefetched tab at once. */
internal enum class PlaylistEntry { SHORTCUT, HOME, LIBRARY, GRID, BEST, RESULT }

private const val PLAYLIST_KEY = "orbit:playlist:"

internal fun Row.playlistKey(entry: PlaylistEntry): String? =
    if (uri.kind() == "playlist" && !image.isNullOrBlank()) PLAYLIST_KEY + entry.name + ":" + uri else null

internal data class OrbitPlaylistArt(val key: String?, val image: String)

/** A sparse resolution must not turn a real thumbnail into a placeholder on the next frame. */
internal fun Row.playlistArt(origin: String?, preview: Row? = null): OrbitPlaylistArt? {
    if (uri.kind() != "playlist") return null
    val cover = image?.takeIf { it.isNotBlank() }
        ?: preview?.takeIf { it.uri == uri }?.image?.takeIf { it.isNotBlank() }
        ?: return null
    return OrbitPlaylistArt(origin, cover)
}

/** BrowseHost animates linked destinations. Top-level, editable playlists stay inside its
 * root page, so only the inner ArtworkPage can see their incoming/outgoing pair. */
@Composable internal fun Modifier.orbitArtwork(key: String?, hero: Boolean = false): Modifier {
    val page = LocalTabArtwork.current
    if (page?.trip?.playlistReturn == null || (!hero && key?.startsWith(PLAYLIST_KEY) != true))
        return coverTravel(key)
    val frame = clip(artworkShape())
    val artwork = if (key == null) frame else frame.tabArtwork(key)
    if (!hero) return artwork
    return artwork.graphicsLayer {
        val hidden = if (page.trip.hasPair) 0f else page.hidden.value
        scaleX = 1f - .07f * hidden
        scaleY = scaleX
    }
}
