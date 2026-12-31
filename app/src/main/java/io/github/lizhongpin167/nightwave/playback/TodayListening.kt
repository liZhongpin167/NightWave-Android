package io.github.lizhongpin167.nightwave.playback

import android.content.Context
import android.os.SystemClock
import android.util.Log
import io.github.lizhongpin167.nightwave.NightWaveApp
import io.github.lizhongpin167.nightwave.data.Track
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** Process-wide clock shared by the players and the local listening page. */
internal class TodayListening private constructor(private val app: Context) {
    companion object {
        @Volatile private var instance: TodayListening? = null
        fun get(context: Context): TodayListening = instance ?: synchronized(this) {
            instance ?: TodayListening(context.applicationContext).also { instance = it }
        }
    }

    private data class Signal(
        val elapsedMs: Long, val wallMs: Long, val zone: ZoneId,
        val owner: Any?, val track: ListeningTrack?
    )

    private val signals = Channel<Signal>(Channel.UNLIMITED)
    private val snapshot = MutableStateFlow(ListeningDay(LocalDate.now()))
    val today: StateFlow<ListeningDay> = snapshot.asStateFlow()

    init {
        CoroutineScope(Dispatchers.IO).launch {
            val file by lazy { ListeningDayFile(File(app.noBackupFilesDir, "today-listening.json")) }
            val date = LocalDate.now()
            val ledger = ListeningLedger(runCatching { file.read(date) }.getOrElse {
                Log.w("TodayListening", "Could not read local listening totals")
                ListeningDay(date)
            })
            snapshot.value = ledger.day
            var saved = ledger.day
            var checkpoint = SystemClock.elapsedRealtime()
            while (isActive) {
                // Queue the tick like a player signal so both share the same ordering and clock.
                val waitMs = if (ledger.playing) 1_000L else idleDelay()
                val tick = launch { delay(waitMs); send(null, null) }
                val event = signals.receive()
                tick.cancel()
                val boundary = ledger.accept(event.elapsedMs, event.wallMs, event.zone, event.owner, event.track)
                snapshot.value = ledger.day
                if (saved != ledger.day && (boundary || event.elapsedMs - checkpoint >= 15_000L)) {
                    checkpoint = event.elapsedMs
                    runCatching { file.write(ledger.day) }
                        .onSuccess { saved = ledger.day }
                        .onFailure { Log.w("TodayListening", "Could not save local listening totals") }
                }
            }
        }
    }

    private fun idleDelay(): Long {
        val now = ZonedDateTime.now()
        val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone).toInstant()
        return (midnight.toEpochMilli() - now.toInstant().toEpochMilli()).coerceIn(1L, 60_000L)
    }

    // Timestamp at the callback, not after an IO backlog. The lock never covers disk access.
    @Synchronized private fun send(owner: Any?, track: ListeningTrack?) {
        signals.trySend(Signal(SystemClock.elapsedRealtime(), System.currentTimeMillis(), ZoneId.systemDefault(), owner, track))
    }

    /** Pass actual playing state, not playWhenReady. Use a stable, independent token per engine. */
    fun update(owner: Any, sourceId: String, id: String, title: String, artist: String, playing: Boolean,
               spotifyArt: SpotifyListeningArt? = null) {
        if (!playing || sourceId.isBlank() || id.isBlank()) stop(owner)
        else if (sourceId.startsWith("kugou:")) {
            val player = (app as? NightWaveApp)?.kugou ?: return stop(owner)
            val details = player.details(id) ?: return stop(owner)
            send(owner, kgListeningTrack(sourceId, id, title, artist, details, player.owner()))
        } else send(owner, ListeningTrack(sourceId, id, title, artist, spotifyArt))
    }

    fun update(owner: Any, track: Track?, playing: Boolean) {
        if (track == null) stop(owner)
        else update(owner, track.sourceId, track.id, track.title, track.artist, playing)
    }

    fun stop(owner: Any) = send(owner, null)
}

/** A single replace-on-write file; no previous days, queue, playback cursor or open interval. */
internal class ListeningDayFile(private val file: File) {
    private val pending = File(file.parentFile, file.name + ".tmp")

    fun read(date: LocalDate): ListeningDay {
        Files.deleteIfExists(pending.toPath())
        if (!file.isFile) return ListeningDay(date)
        try {
            val root = JSONObject(file.readText())
            if (root.getString("date") == date.toString()) {
                val rows = root.getJSONArray("songs")
                val digest = Regex("[0-9a-f]{64}")
                val seen = hashSetOf<String>()
                val songs = List(rows.length()) { i ->
                    val row = rows.getJSONObject(i)
                    val key = row.getString("key")
                    val duration = row.getLong("listenedMs")
                    val last = row.getLong("lastPlayedAtMs")
                    if (!digest.matches(key) || !seen.add(key) || duration !in 1L..last)
                        throw JSONException("Invalid listening entry")
                    val source = listeningSource(row.getString("sourceId"))
                    ListeningSong(key, source,
                        row.getString("title").listeningLabel("未命名歌曲"),
                        row.getString("artist").listeningLabel("未知歌手"), duration, last,
                        kugouArt = if (source == "kugou") readKgListeningArt(row) else null)
                }
                return ListeningDay(date, songs)
            }
        } catch (_: JSONException) {
            // Never invent listening time from a malformed snapshot.
        }
        Files.deleteIfExists(file.toPath())
        return ListeningDay(date)
    }

    fun write(day: ListeningDay) {
        if (day.songs.isEmpty()) {
            Files.deleteIfExists(file.toPath())
            return
        }
        val rows = JSONArray()
        for (song in day.songs) {
            val row = JSONObject().put("key", song.key).put("sourceId", listeningSource(song.sourceId))
                .put("title", song.title).put("artist", song.artist)
                .put("listenedMs", song.listenedMs).put("lastPlayedAtMs", song.lastPlayedAtMs)
            if (song.sourceId == "kugou") song.kugouArt?.writeHint(row)
            rows.put(row)
        }
        try {
            pending.writeText(JSONObject().put("date", day.date.toString()).put("songs", rows).toString())
            Files.move(pending.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(pending.toPath())
        }
    }
}
