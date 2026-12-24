package dev.ark.proof

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.StatFs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

sealed interface DownloadState {
    data object NotDownloaded : DownloadState
    data object Queued : DownloadState
    data class Downloading(val progress: Float) : DownloadState
    data object Downloaded : DownloadState
    data class Failed(val reason: String) : DownloadState
}

object DownloadStore {
    private const val PREFS_NAME = "ark_prefs"
    private const val KEY_WIFI_ONLY = "wifi_only_downloads"
    private const val MIN_FREE_BYTES = 30L * 1024L * 1024L

    private val _states = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    val states: StateFlow<Map<String, DownloadState>> = _states.asStateFlow()

    private val _downloadedTracks = MutableStateFlow<List<TrackItem>>(emptyList())
    val downloadedTracks: StateFlow<List<TrackItem>> = _downloadedTracks.asStateFlow()

    private val _wifiOnly = MutableStateFlow(false)
    val wifiOnly: StateFlow<Boolean> = _wifiOnly.asStateFlow()

    private val _statusMessage = MutableStateFlow<String?>(null)
    val statusMessage: StateFlow<String?> = _statusMessage.asStateFlow()

    fun rootDir(context: Context): File = File(context.filesDir, "downloads").apply { mkdirs() }

    fun trackDir(context: Context, videoId: String): File {
        val safe = videoId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return File(rootDir(context), safe)
    }

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _wifiOnly.value = prefs.getBoolean(KEY_WIFI_ONLY, false)
        reload(context)
    }

    fun reload(context: Context) {
        val dir = rootDir(context)
        val tracks = mutableListOf<Pair<Long, TrackItem>>()
        val map = _states.value.toMutableMap()

        // Keep active in-progress/queued entries, refresh downloaded entries from disk
        val onDiskIds = mutableSetOf<String>()
        dir.listFiles()?.forEach { sub ->
            if (!sub.isDirectory) return@forEach
            val meta = File(sub, "meta.json")
            if (!meta.exists()) return@forEach
            runCatching {
                val obj = JSONObject(meta.readText())
                val id = obj.getString("id")
                val audioName = obj.optString("audio_file", "audio.m4a")
                val audioFile = File(sub, audioName)
                if (!audioFile.exists() || audioFile.length() == 0L) return@forEach
                val coverName = obj.optString("cover_file", "")
                val coverFile = if (coverName.isNotBlank()) File(sub, coverName) else null
                val coverUri = if (coverFile != null && coverFile.exists() && coverFile.length() > 0L) {
                    Uri.fromFile(coverFile).toString()
                } else {
                    null
                }
                val item = TrackItem(
                    id = id,
                    title = obj.getString("title"),
                    artist = obj.optString("artist", ""),
                    durationSecs = if (obj.has("duration_secs") && !obj.isNull("duration_secs")) obj.getInt("duration_secs") else null,
                    thumbnailUrl = coverUri,
                    hiResThumbnailUrl = coverUri,
                )
                val ts = obj.optLong("downloaded_at", sub.lastModified())
                tracks.add(ts to item)
                onDiskIds.add(id)
                map[id] = DownloadState.Downloaded
            }
        }

        // Clear stale Downloaded entries whose files were removed
        val toRemove = map.entries.filter { it.value is DownloadState.Downloaded && it.key !in onDiskIds }.map { it.key }
        toRemove.forEach { map.remove(it) }

        _states.value = map
        _downloadedTracks.value = tracks.sortedByDescending { it.first }.map { it.second }
    }

    fun setState(videoId: String, state: DownloadState) {
        val next = _states.value.toMutableMap()
        if (state is DownloadState.NotDownloaded) {
            next.remove(videoId)
        } else {
            next[videoId] = state
        }
        _states.value = next
    }

    fun setStatus(message: String?) {
        _statusMessage.value = message
    }

    fun localAudioFile(context: Context, videoId: String): File? {
        val sub = trackDir(context, videoId)
        val meta = File(sub, "meta.json")
        if (meta.exists()) {
            val audioName = runCatching { JSONObject(meta.readText()).optString("audio_file", "") }.getOrNull()
            if (!audioName.isNullOrBlank()) {
                val f = File(sub, audioName)
                if (f.exists() && f.length() > 0L) return f
            }
        }
        for (name in listOf("audio.m4a", "audio.webm")) {
            val f = File(sub, name)
            if (f.exists() && f.length() > 0L) return f
        }
        return null
    }

    fun localCoverFile(context: Context, videoId: String): File? {
        val sub = trackDir(context, videoId)
        val f = File(sub, "cover.jpg")
        return if (f.exists() && f.length() > 0L) f else null
    }

    fun remove(context: Context, videoId: String) {
        runCatching { trackDir(context, videoId).deleteRecursively() }
        setState(videoId, DownloadState.NotDownloaded)
        reload(context)
    }

    fun setWifiOnly(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_WIFI_ONLY, enabled)
            .apply()
        _wifiOnly.value = enabled
    }

    fun isWifiOnly(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_WIFI_ONLY, false)

    fun isWifiConnected(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    fun hasEnoughStorage(context: Context, expectedBytes: Long): Boolean {
        return runCatching {
            val stat = StatFs(context.filesDir.absolutePath)
            val needed = maxOf(expectedBytes + 20L * 1024L * 1024L, MIN_FREE_BYTES)
            stat.availableBytes >= needed
        }.getOrDefault(false)
    }
}
