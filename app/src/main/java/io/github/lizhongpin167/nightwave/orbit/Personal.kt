package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.JsonObject
import io.github.lizhongpin167.nightwave.ui.Block

internal const val TASTE = "user-top-read"
internal const val HISTORY_READ = "user-read-recently-played"
internal val Grant.personal get() = scopes.split(' ').containsAll(listOf(TASTE, HISTORY_READ))

internal enum class Period(val code: String, val label: String) {
    SHORT("short_term","近四周"), MEDIUM("medium_term","近半年"), LONG("long_term","约一年")
}

internal fun Block.feed(scopes: Set<String>, artists: Period = Period.SHORT): String? = when (this) {
    Block.TOP -> "/me/top/tracks?time_range=short_term&limit=50".takeIf { TASTE in scopes }
    Block.HALF -> "/me/top/tracks?time_range=medium_term&limit=50".takeIf { TASTE in scopes }
    Block.YEAR -> "/me/top/tracks?time_range=long_term&limit=50".takeIf { TASTE in scopes }
    Block.ARTISTS -> "/me/top/artists?time_range=${artists.code}&limit=50".takeIf { TASTE in scopes }
    Block.HISTORY -> "/me/player/recently-played?limit=50".takeIf { HISTORY_READ in scopes }
    Block.ALBUMS -> "/me/albums?limit=50".takeIf { "user-library-read" in scopes }
    else -> null
}

private fun JsonObject.objects(key: String) =
    get(key)?.takeIf { it.isJsonArray }?.asJsonArray?.mapNotNull { if (it.isJsonObject) it.asJsonObject else null }
        ?: throw Incomplete()

internal fun parseFeed(section: Block, page: JsonObject): List<Row> {
    val items = page.objects("items")
    if (section in listOf(Block.HISTORY,Block.TOP,Block.HALF,Block.YEAR)) {
        val tracks = com.google.gson.JsonArray()
        for (item in items) {
            val track = if (section == Block.HISTORY) item.obj("track") ?: continue else item
            tracks.add(track)
        }
        return catalogRows(JsonObject().apply { add("tracks", JsonObject().apply { add("items", tracks) }) })
            .filter { it.uri != null }.distinctBy { it.uri }
    }
    val album = section == Block.ALBUMS
    val valid = Regex(if (album) "spotify:album:[A-Za-z0-9]{22}" else "spotify:artist:[A-Za-z0-9]{22}")
    return items.mapNotNull {
        val obj = if (album) it.obj("album") ?: return@mapNotNull null else it
        val uri = obj.str("uri")?.takeIf(valid::matches) ?: return@mapNotNull null
        val artist = if (album && obj.has("artists")) obj.objects("artists").mapNotNull { a -> a.str("name") }.joinToString(" / ") else ""
        Row(obj.str("name") ?: return@mapNotNull null, artist, uri, obj.art())
    }.distinctBy { it.uri }
}
