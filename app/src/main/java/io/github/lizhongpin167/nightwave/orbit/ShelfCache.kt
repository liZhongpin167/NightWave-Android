package io.github.lizhongpin167.nightwave.orbit

import com.google.gson.annotations.SerializedName
import com.google.gson.Gson
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import io.github.lizhongpin167.nightwave.ui.Block

internal const val RECENT_MS = 15 * 60_000L
internal fun Block.freshFor() = if (this == Block.HISTORY) RECENT_MS else FRESH_MS
internal const val FRESH_MS = 6 * 60 * 60_000L
internal const val MAX_AGE_MS = 24 * 60 * 60_000L
private const val MAX_BYTES = 8 * 1024 * 1024

// Alternate field names read v1 caches written by the minified 0.8.7 build.
// Short-lived metadata only. A login generation is random, not the Client ID
// (which multiple people may share). Never serialize the Session or audio.
internal data class LibrarySnapshot(
    @field:SerializedName("generation", alternate = ["a"]) val generation:String,
    @field:SerializedName("time", alternate = ["b"]) val time:Long,
    @field:SerializedName("lists", alternate = ["c"]) val lists:Shelf,
    @field:SerializedName("saved", alternate = ["d"]) val saved:Shelf
)
internal data class CachedShelf(
    val generation:String, val time:Long, val shelf:Shelf,
    val nextOffset:Int=0, val hasMore:Boolean=false,
    val snapshot:String?=null, val lastFull:Long=0, val cursor:String?=null
) {
    fun fresh(now:Long, age:Long=FRESH_MS)=now-time in 0 until age
    fun complete()=shelf.total==shelf.rows.size && shelf.pages>0 && nextOffset>=0 &&
        shelf.rows.all { it.title.isNotBlank() && it.duration>=0 }
}

// A complete recent favourites snapshot can answer visible track checks. Missing
// or unplayable rows make negative answers ambiguous, so ask only about unknowns.
internal class SavedIndex(shelf: Shelf, val time: Long) {
    val ids = shelf.rows.mapNotNullTo(hashSetOf()) { it.uri }
    private val complete = shelf.rows.size == shelf.total && shelf.rows.all { it.uri != null }
    fun answer(uri: String, now: Long): Boolean? = when {
        now-time !in 0 until RECENT_MS || !uri.startsWith("spotify:track:") -> null
        uri in ids -> true
        complete -> false
        else -> null
    }
}

// Each independently fetched section has its own timestamp. A failed refresh of
// favourites must never invalidate a complete playlist or preference snapshot.
internal class ShelfCache(private val dir:File, legacyDir:File=dir,private val active:()->String?) {
    private val legacy=File(legacyDir,"orbit-library-v1.json")
    private val gson=Gson()
    private companion object { val lock=Any() }
    // Per Vault, bounded across saved tracks, the directory and each individual
    // playlist. Never extend timestamps on reads or bypass snapshot_id checks.
    private val memory=LinkedHashMap<String,CachedShelf>(8,.75f,true)
    private fun remember(section:String, entry:CachedShelf) {
        if (section!="saved" && section!="lists" && !section.startsWith("playlist_")) return
        memory[section]=entry
        while (memory.size>10 || memory.values.sumOf { it.shelf.rows.size }>24_000)
            memory.remove(memory.keys.first())
    }
    private fun path(section:String):File {
        require(section.matches(Regex("[A-Za-z_]{1,48}|playlist_[a-zA-Z0-9]{22}")))
        return File(dir,"orbit-shelf-$section.json")
    }

    private fun migrate(key:String,now:Long) {
        if (!legacy.isFile) return
        val old=runCatching {
            require(legacy.length() in 1L..MAX_BYTES.toLong())
            gson.fromJson(legacy.readText(),LibrarySnapshot::class.java)
        }.getOrNull() ?: return
        if (old.generation!=key || now-old.time !in 0 until MAX_AGE_MS) {
            legacy.delete()
            return
        }
        fun move(name:String,rows:Shelf?) = path(name).exists() ||
            rows!=null && put(name,CachedShelf(key,old.time,rows))
        val lists=move("lists",old.lists)
        val saved=move("saved",old.saved)
        if (lists && saved) legacy.delete()
    }

    fun read(section:String,key:String,now:Long):CachedShelf?=synchronized(lock){
        if(active()!=key)return null
        memory[section]?.let {
            if(it.generation==key && it.fresh(now,MAX_AGE_MS)) return it
            memory.remove(section)
        }
        if (section=="lists" || section=="saved") migrate(key,now)
        val file=path(section)
        if (!file.isFile) return null
        val snap=runCatching {
            require(file.length() in 1L..MAX_BYTES.toLong())
            gson.fromJson(file.readText(),CachedShelf::class.java)
        }.getOrNull() ?: return null
        // Only the connected account's own display record survives long offline
        // periods. Retain the normal freshness check for online refreshes.
        val expired = if (section == "profile") snap.time > now else !snap.fresh(now,MAX_AGE_MS)
        if (snap.generation!=key || expired) {
            file.delete()
            return null
        }
        runCatching { snap.takeIf { it.complete() } }.getOrNull()?.also { remember(section,it) }
    }

    fun put(section:String,snapshot:CachedShelf):Boolean=runCatching {
        val file=path(section)
        require(snapshot.complete())
        val bytes=gson.toJson(snapshot).toByteArray()
        require(bytes.size<=MAX_BYTES)
        val temp=File.createTempFile("orbit-", ".part",file.parentFile)
        try {
            temp.writeBytes(bytes)
            synchronized(lock) {
                if (active()!=snapshot.generation) return@synchronized false
                // File.renameTo cannot reliably replace an existing cache on every filesystem.
                try {
                    Files.move(temp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                } catch (_:AtomicMoveNotSupportedException) {
                    Files.move(temp.toPath(), file.toPath(), REPLACE_EXISTING)
                }
                remember(section,snapshot)
                if (section.startsWith("playlist_")) {
                    val others=dir.listFiles()?.filter {
                        it != file && it.name.startsWith("orbit-shelf-playlist_") && it.extension=="json"
                    }.orEmpty().sortedByDescending { it.lastModified() }
                    var size=file.length()
                    others.forEachIndexed { i, old ->
                        size+=old.length()
                        if (i>=15 || size>32L*1024*1024 || snapshot.time-old.lastModified()>MAX_AGE_MS) {
                            memory.remove(old.nameWithoutExtension.removePrefix("orbit-shelf-"))
                            old.delete()
                        }
                    }
                }
                true
            }
        }finally{temp.delete()}
    }.getOrDefault(false)

    fun invalidate(section:String,key:String) = synchronized(lock) {
        if (active()==key) {
            memory.remove(section)
            path(section).delete()
        }
    }

    fun clear()=synchronized(lock) {
        memory.clear()
        legacy.delete()
        dir.listFiles()?.filter { it.name.startsWith("orbit-shelf-") && it.extension=="json" }
            ?.forEach { it.delete() }
    }
}

// One budget across the entire shelf. HTTP rate limits and permission failures are not network drops.
internal class ReadBudget {
    private var failures = 0
    suspend fun <T> read(wait: suspend (Long) -> Unit, request: suspend () -> T): T {
        while (true) {
            try { return request() }
            catch (e: java.io.IOException) {
                if (!temporaryReadFailure(e) || failures >= 3) throw e
                wait(2000L shl failures++)
            }
        }
    }
}
