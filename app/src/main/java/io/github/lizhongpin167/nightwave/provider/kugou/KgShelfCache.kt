package io.github.lizhongpin167.nightwave.provider.kugou

import com.musicone.source.sdk.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.CancellationException

internal typealias KgShelves = Map<SourceLibrarySection, List<SourceCollection>>

internal fun cacheId(value: String) = Base64.getUrlEncoder().withoutPadding().encodeToString(
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))
private val shelfId = Regex("""kugou-(?:cloudlist|album):[0-9]{1,24}""")
private fun photo(value: String?) = kgCover(value).takeIf {
    it.length <= 1536 && '?' !in it && '#' !in it
}.orEmpty()

// A private, display-only snapshot. No payload, session, account object, songs,
// stream URL or authority to edit collections is reconstructed from disk.
internal class KgShelfCache(private val dir: File, private val previous: File? = null) {
    private val catalog = File(dir, "library.json")
    private val budget = 4 * 1024 * 1024
    private var active: String? = null
    private val saved = mutableMapOf<String, String>()

    private inline fun <T> attempt(fallback: T, action: () -> T): T = try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        fallback // Cache failures must not replace a successful provider response.
    }

    private fun write(target: File, valid: () -> Boolean, encode: (OutputStream) -> Unit): Boolean {
        dir.mkdirs()
        val temp = File(dir, target.name + ".pending")
        try {
            FileOutputStream(temp).use { out -> encode(out); out.fd.sync() }
            if (!valid() || temp.length() !in 1..budget.toLong()) return false
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING)
            return true
        } finally { temp.delete() }
    }

    private fun previousDirectory(owner: String, key: String): JSONObject? {
        if (previous == null || !owner.matches(Regex("[1-9][0-9]{0,18}"))) return null
        val regular = File(previous, "account-$owner.json")
        val input = if (regular.isFile) regular else File(previous, regular.name + ".bak")
        if (input.length() !in 1..budget.toLong()) return null
        return KgPreviousDirectory.project(JSONObject(input.readText()), owner, key)
    }

    @Synchronized fun restore(owner: String, valid: () -> Boolean): KgShelves = attempt(emptyMap()) {
        if (owner.isBlank() || !valid()) return emptyMap()
        val key = cacheId(owner)
        if (active != key) saved.clear()
        active = key
        dir.listFiles()?.forEach {
            if (it.name.endsWith(".pending") || (it.extension == "jpg" && !it.name.startsWith("$key."))) it.delete()
        }
        val current = attempt<JSONObject?>(null) {
            if (catalog.length() in 1..budget.toLong()) JSONObject(catalog.readText()) else null
        }
        if (current != null && current.optString("owner") != key) catalog.delete()
        val root = current?.takeIf { it.optString("owner") == key }
            ?: previousDirectory(owner, key) ?: return emptyMap()
        if (root.getInt("version") != 1) return emptyMap()
        val rows = mutableMapOf<SourceLibrarySection, List<SourceCollection>>()
        for (part in SourceLibrarySection.entries) {
            val list = root.optJSONArray(part.name) ?: continue
            // Reject a damaged section as a whole, not its healthy neighbours.
            // An absent section is different from an explicitly empty array.
            val decoded = attempt<List<SourceCollection>?>(null) {
                require(list.length() <= 10000)
                List(list.length()) { index ->
                    val item = list.getJSONObject(index)
                    val id = item.getString("id")
                    require(shelfId.matches(id))
                    SourceCollection(TrackIdentity("com.musicone.source.kugou", owner, id.removePrefix("kugou-")),
                        id, item.getString("title"), subtitle = item.optString("subtitle"),
                        count = item.optInt("count", -1).takeIf { it >= 0 },
                        artwork = SourceArtwork(url = photo(item.optString("cover"))),
                        accountFavorites = part == SourceLibrarySection.FAVORITE_TRACKS)
                }.distinctBy { it.stableId }
            }
            if (decoded != null) rows[part] = decoded
        }
        if (valid()) rows else emptyMap()
    }

    @Synchronized fun save(owner: String, rows: KgShelves, valid: () -> Boolean): Boolean = attempt(false) {
        val key = cacheId(owner)
        if (owner.isBlank() || active != key || !valid() || rows.isEmpty()) return false
        val root = JSONObject().put("version", 1).put("owner", key)
        for ((part, items) in rows) {
            require(items.belongsTo(owner) && items.size <= 10000)
            val list = JSONArray()
            for (row in items) {
                require(shelfId.matches(row.stableId))
                list.put(JSONObject().put("id", row.stableId).put("title", row.title.take(512))
                    .put("subtitle", row.subtitle.take(512)).put("count", row.count ?: -1)
                    .put("cover", photo(row.artwork.url)))
            }
            root.put(part.name, list)
        }
        val bytes = root.toString().toByteArray()
        if (bytes.size > budget) return false
        write(catalog, valid) { it.write(bytes) }
    }

    // Only pictures actually displayed on a personal shelf are stored. Keep them
    // separate from the full resolution player and never fetch extra images here.
    private fun file(owner: String, id: String) = File(dir, cacheId(owner) + "." + cacheId(id) + ".jpg")

    @Synchronized fun cover(owner: String, id: String): File? = attempt(null) {
        if (active != cacheId(owner) || !shelfId.matches(id)) return null
        file(owner, id).takeIf { it.isFile && it.length() in 1..budget.toLong() }
    }

    @Synchronized fun keepCover(owner: String, id: String, url: String, valid: () -> Boolean,
                                encode: (OutputStream) -> Unit): Boolean = attempt(false) {
        if (active != cacheId(owner) || !shelfId.matches(id) || !valid() || url.isBlank()) return false
        val fingerprint = cacheId(url)
        val target = file(owner, id)
        if (saved[id] == fingerprint && target.isFile) return true
        if (!write(target, valid, encode)) return false
        saved[id] = fingerprint
        val files = dir.listFiles()?.filter { it.extension == "jpg" }.orEmpty().sortedByDescending { it.lastModified() }
        var size = 0L
        files.forEachIndexed { i, f ->
            size += f.length()
            if (i >= 96 || size > 16L * 1024 * 1024) f.delete()
        }
        true
    }

    @Synchronized fun forget(owner: String) {
        val key = cacheId(owner)
        if (active == key) {
            active = null
            saved.clear()
            catalog.delete()
        } else if (active == null) {
            attempt(false) { catalog.length() in 1..budget.toLong() &&
                JSONObject(catalog.readText()).optString("owner") == key && catalog.delete() }
        }
        dir.listFiles()?.filter { it.name.startsWith("$key.") }?.forEach { it.delete() }
    }
}
