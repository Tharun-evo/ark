package dev.ark.proof

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class SongPlayStat(
    val id: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String?,
    val hiResThumbnailUrl: String?,
    val playCount: Int,
    val playedMs: Long,
)

data class ListeningStats(
    val totalMs: Long = 0L,
    val topSongs: List<SongPlayStat> = emptyList(),
)

object ListeningStatsStore {
    private const val FILE_NAME = "listening_stats.json"
    private val lock = Any()

    private var totalMs: Long = 0L
    private val songs = LinkedHashMap<String, SongPlayStat>()
    private var lastSavedAtMs: Long = 0L
    private var dirty: Boolean = false
    @Volatile
    private var guestMode: Boolean = false

    fun setGuestMode(guest: Boolean) {
        guestMode = guest
    }

    private val _stats = MutableStateFlow(ListeningStats())
    val stats: StateFlow<ListeningStats> = _stats.asStateFlow()

    fun init(context: Context) {
        synchronized(lock) {
            val file = File(context.filesDir, FILE_NAME)
            if (file.exists()) {
                runCatching {
                    val obj = JSONObject(file.readText())
                    totalMs = obj.optLong("total_ms", 0L).coerceAtLeast(0L)
                    songs.clear()
                    val arr = obj.optJSONArray("songs") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        val s = arr.getJSONObject(i)
                        val id = s.optString("id", "")
                        if (id.isBlank()) continue
                        songs[id] = SongPlayStat(
                            id = id,
                            title = s.optString("title", ""),
                            artist = s.optString("artist", ""),
                            thumbnailUrl = s.optString("thumbnail_url", "").ifBlank { null },
                            hiResThumbnailUrl = s.optString("hi_res_thumbnail_url", "").ifBlank { null },
                            playCount = s.optInt("play_count", 0).coerceAtLeast(0),
                            playedMs = s.optLong("played_ms", 0L).coerceAtLeast(0L),
                        )
                    }
                }
            }
            emitLocked()
        }
    }

    fun recordPlaybackTick(
        context: Context,
        track: TrackItem,
        deltaMs: Long,
        countPlay: Boolean,
    ) {
        if (guestMode || deltaMs <= 0L) return
        synchronized(lock) {
            totalMs += deltaMs
            val prev = songs[track.id]
            val next = if (prev == null) {
                SongPlayStat(
                    id = track.id,
                    title = track.title,
                    artist = track.artist,
                    thumbnailUrl = track.thumbnailUrl,
                    hiResThumbnailUrl = track.hiResThumbnailUrl,
                    playCount = if (countPlay) 1 else 0,
                    playedMs = deltaMs,
                )
            } else {
                prev.copy(
                    title = track.title.ifBlank { prev.title },
                    artist = track.artist.ifBlank { prev.artist },
                    thumbnailUrl = track.thumbnailUrl ?: prev.thumbnailUrl,
                    hiResThumbnailUrl = track.hiResThumbnailUrl ?: prev.hiResThumbnailUrl,
                    playCount = prev.playCount + if (countPlay) 1 else 0,
                    playedMs = prev.playedMs + deltaMs,
                )
            }
            songs[track.id] = next
            dirty = true
            emitLocked()

            val now = System.currentTimeMillis()
            if (now - lastSavedAtMs >= 10_000L) {
                saveLocked(context)
            }
        }
    }

    fun flush(context: Context) {
        if (guestMode) return
        synchronized(lock) {
            if (dirty) {
                saveLocked(context)
            }
        }
    }

    private fun emitLocked() {
        val top = songs.values
            .sortedWith(compareByDescending<SongPlayStat> { it.playedMs }.thenByDescending { it.playCount })
            .take(5)
        _stats.value = ListeningStats(totalMs = totalMs, topSongs = top)
    }

    private fun saveLocked(context: Context) {
        runCatching {
            val arr = JSONArray()
            for (s in songs.values) {
                arr.put(
                    JSONObject().apply {
                        put("id", s.id)
                        put("title", s.title)
                        put("artist", s.artist)
                        if (s.thumbnailUrl != null) put("thumbnail_url", s.thumbnailUrl)
                        if (s.hiResThumbnailUrl != null) put("hi_res_thumbnail_url", s.hiResThumbnailUrl)
                        put("play_count", s.playCount)
                        put("played_ms", s.playedMs)
                    },
                )
            }
            val root = JSONObject().apply {
                put("total_ms", totalMs)
                put("songs", arr)
            }
            val file = File(context.filesDir, FILE_NAME)
            val tmp = File(context.filesDir, "$FILE_NAME.tmp")
            tmp.writeText(root.toString())
            if (file.exists()) file.delete()
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            dirty = false
            lastSavedAtMs = System.currentTimeMillis()
        }
    }
}
