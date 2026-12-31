package io.github.lizhongpin167.nightwave.sync

/** Target likes for one preview. Only a full title and credit match can be automatic. */
internal class MigrationIndex(existing: List<Pick>, private val targetKey: (String) -> String) {
    private val ids: Set<String>
    private val versions = hashSetOf<Recording>()
    private val buckets = hashMapOf<Pair<String, Set<String>>, MutableList<Pick>>()

    init {
        // Quarantine contradictory IDs before splitting by title, even across different buckets.
        val byId = hashMapOf<String, Pick?>()
        for (pick in existing) {
            versions += pick.song
            val id = targetKey(pick.key)
            if (id !in byId) byId[id] = pick
            else if (byId[id]?.song != pick.song) byId[id] = null
        }
        ids = byId.keys
        for ((id, pick) in byId) {
            if (id.isBlank() || pick == null) continue
            val sig = Signature(pick.song)
            if (sig.valid) buckets.getOrPut(sig.title to sig.artists) { mutableListOf() }.add(pick)
        }
    }

    // After a provider search, retain KG14's exact membership check even for a disputed ID.
    fun contains(pick: Pick): Boolean = targetKey(pick.key) in ids || pick.song in versions

    fun lookup(song: Recording): Pick? {
        if (song.ms <= 0 || buckets.isEmpty()) return null
        val sig = Signature(song)
        if (!sig.valid) return null
        val candidates = buckets[sig.title to sig.artists] ?: return null
        val selection = selectRecording(song, candidates)
        // A single identical row still proves membership when both album fields are missing.
        return selection.automatic ?: selection.choices.singleOrNull()?.takeIf { it.song == song }
    }
}
