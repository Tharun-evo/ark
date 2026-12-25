package dev.ark.proof

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class ArkDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(2)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val totalCount = AtomicInteger(0)
    private val doneCount = AtomicInteger(0)

    @Volatile
    private var currentTitle: String = "Preparing downloads..."

    @Volatile
    private var currentProgress: Int = 0

    @Volatile
    private var lastNotifyMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        ArkBridge.init(filesDir.absolutePath)
        AuthStore.loadCookie(this)?.let { ArkBridge.setCookie(it) }
        DownloadStore.init(this)
        ensureChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_ALL -> {
                activeJobs.values.forEach { it.cancel() }
                activeJobs.clear()
                DownloadStore.reload(this)
                DownloadStore.setStatus("Downloads cancelled")
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_CANCEL_ONE -> {
                val id = intent.getStringExtra(EXTRA_VIDEO_ID)
                if (!id.isNullOrBlank()) {
                    activeJobs.remove(id)?.cancel()
                    DownloadStore.setState(id, DownloadState.NotDownloaded)
                    checkIdle()
                }
                return START_NOT_STICKY
            }
            ACTION_ENQUEUE -> {
                val json = intent.getStringExtra(EXTRA_TRACKS_JSON) ?: "[]"
                val tracks = parseTracksJson(json)
                if (tracks.isEmpty()) {
                    checkIdle()
                    return START_NOT_STICKY
                }
                startForegroundCompat(buildNotification())
                for (track in tracks) {
                    if (DownloadStore.localAudioFile(this, track.id) != null) {
                        DownloadStore.setState(track.id, DownloadState.Downloaded)
                        continue
                    }
                    if (activeJobs.containsKey(track.id)) continue
                    totalCount.incrementAndGet()
                    DownloadStore.setState(track.id, DownloadState.Queued)
                    val job = serviceScope.launch {
                        try {
                            semaphore.withPermit {
                                if (!isActive) return@withPermit
                                downloadOne(track)
                            }
                        } finally {
                            activeJobs.remove(track.id)
                            doneCount.incrementAndGet()
                            checkIdle()
                        }
                    }
                    activeJobs[track.id] = job
                }
                checkIdle()
            }
        }
        return START_NOT_STICKY
    }

    private suspend fun downloadOne(track: TrackItem) {
        if (DownloadStore.isWifiOnly(this) && !DownloadStore.isWifiConnected(this)) {
            DownloadStore.setState(track.id, DownloadState.Failed("Waiting for Wi-Fi"))
            DownloadStore.setStatus("Waiting for Wi-Fi to download")
            return
        }

        if (!DownloadStore.hasEnoughStorage(this, 0L)) {
            DownloadStore.setState(track.id, DownloadState.Failed("Low storage"))
            DownloadStore.setStatus("Low storage: free up space to download")
            return
        }

        currentTitle = track.title
        currentProgress = 0
        DownloadStore.setState(track.id, DownloadState.Downloading(0f))
        updateNotification(force = true)

        val dir = DownloadStore.trackDir(this, track.id)
        dir.mkdirs()

        try {
            var streamObj = JSONObject(ArkBridge.resolveStreamWithFallback(track.id, false))
            if (streamObj.has("error")) {
                streamObj = JSONObject(ArkBridge.resolveStreamWithFallback(track.id, true))
            }
            if (streamObj.has("error")) {
                val err = streamObj.getString("error")
                DownloadStore.setState(track.id, DownloadState.Failed(err))
                DownloadStore.setStatus("Download failed: $err")
                return
            }

            var streamUrl = streamObj.getString("url")
            var ua = streamObj.optString("user_agent", "Ark-Android/0.1")
            var client = streamObj.optString("client", "")
            var expectedSize = streamObj.optLong("size", 0L)
            var opus = streamObj.optBoolean("opus", false)
            var audioFileName = if (opus) "audio.webm" else "audio.m4a"

            if (!DownloadStore.hasEnoughStorage(this, expectedSize)) {
                DownloadStore.setState(track.id, DownloadState.Failed("Low storage"))
                DownloadStore.setStatus("Low storage for ${track.title}")
                return
            }

            var tmpAudio = File(dir, "$audioFileName.tmp")
            var finalAudio = File(dir, audioFileName)
            try {
                downloadUrlToFile(streamUrl, ua, client.startsWith("WEB_REMIX"), tmpAudio, expectedSize) { pct ->
                    DownloadStore.setState(track.id, DownloadState.Downloading(pct))
                    currentTitle = track.title
                    currentProgress = (pct * 100f).toInt().coerceIn(0, 100)
                    updateNotification(force = false)
                }
            } catch (e: IllegalStateException) {
                if (e.message != "HTTP 403") throw e
                tmpAudio.delete()
                val retryObj = JSONObject(ArkBridge.resolveStreamWithFallback(track.id, true))
                if (retryObj.has("error")) throw e
                streamUrl = retryObj.getString("url")
                ua = retryObj.optString("user_agent", ua)
                client = retryObj.optString("client", "")
                expectedSize = retryObj.optLong("size", 0L)
                opus = retryObj.optBoolean("opus", false)
                audioFileName = if (opus) "audio.webm" else "audio.m4a"
                tmpAudio = File(dir, "$audioFileName.tmp")
                finalAudio = File(dir, audioFileName)
                downloadUrlToFile(streamUrl, ua, client.startsWith("WEB_REMIX"), tmpAudio, expectedSize) { pct ->
                    DownloadStore.setState(track.id, DownloadState.Downloading(pct))
                    currentTitle = track.title
                    currentProgress = (pct * 100f).toInt().coerceIn(0, 100)
                    updateNotification(force = false)
                }
            }

            if (tmpAudio.length() == 0L) {
                tmpAudio.delete()
                DownloadStore.setState(track.id, DownloadState.Failed("Empty audio"))
                return
            }
            if (finalAudio.exists()) finalAudio.delete()
            if (!tmpAudio.renameTo(finalAudio)) {
                tmpAudio.copyTo(finalAudio, overwrite = true)
                tmpAudio.delete()
            }

            // Artwork download (non-fatal if unavailable)
            val coverUrl = track.hiResThumbnailUrl ?: track.thumbnailUrl
            var coverFileName = ""
            if (!coverUrl.isNullOrBlank()) {
                val tmpCover = File(dir, "cover.jpg.tmp")
                val finalCover = File(dir, "cover.jpg")
                val ok = runCatching {
                    downloadUrlToFile(coverUrl, ua, false, tmpCover, 0L) {}
                    if (tmpCover.length() > 0L) {
                        if (finalCover.exists()) finalCover.delete()
                        if (!tmpCover.renameTo(finalCover)) {
                            tmpCover.copyTo(finalCover, overwrite = true)
                            tmpCover.delete()
                        }
                        true
                    } else {
                        tmpCover.delete()
                        false
                    }
                }.getOrDefault(false)
                if (ok) coverFileName = "cover.jpg"
            }

            val meta = JSONObject().apply {
                put("id", track.id)
                put("title", track.title)
                put("artist", track.artist)
                if (track.durationSecs != null) put("duration_secs", track.durationSecs)
                put("audio_file", audioFileName)
                if (coverFileName.isNotBlank()) put("cover_file", coverFileName)
                put("downloaded_at", System.currentTimeMillis())
            }
            val tmpMeta = File(dir, "meta.json.tmp")
            val finalMeta = File(dir, "meta.json")
            tmpMeta.writeText(meta.toString())
            if (finalMeta.exists()) finalMeta.delete()
            if (!tmpMeta.renameTo(finalMeta)) {
                tmpMeta.copyTo(finalMeta, overwrite = true)
                tmpMeta.delete()
            }

            DownloadStore.setState(track.id, DownloadState.Downloaded)
            DownloadStore.reload(this)
            DownloadStore.setStatus(null)
        } catch (ce: CancellationException) {
            cleanupTemp(dir)
            DownloadStore.setState(track.id, DownloadState.NotDownloaded)
            throw ce
        } catch (t: Throwable) {
            cleanupTemp(dir)
            val msg = t.message ?: "Download failed"
            DownloadStore.setState(track.id, DownloadState.Failed(msg))
            DownloadStore.setStatus("Download failed: $msg")
        }
    }

    private fun cleanupTemp(dir: File) {
        dir.listFiles()?.filter { it.name.endsWith(".tmp") }?.forEach { it.delete() }
        if (dir.listFiles()?.isEmpty() == true) {
            dir.delete()
        }
    }

    private suspend fun downloadUrlToFile(
        urlStr: String,
        userAgent: String,
        sendWebOrigin: Boolean,
        outFile: File,
        expectedSize: Long,
        onProgress: (Float) -> Unit,
    ) {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", userAgent)
            if (sendWebOrigin) {
                setRequestProperty("Origin", "https://music.youtube.com")
                setRequestProperty("Referer", "https://music.youtube.com/")
            }
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                error("HTTP $code")
            }
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: expectedSize
            var downloaded = 0L
            var lastReport = 0L
            val buf = ByteArray(16 * 1024)
            conn.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    while (true) {
                        if (!serviceScope.isActive) throw CancellationException()
                        val read = input.read(buf)
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        if (total > 0L) {
                            val now = System.currentTimeMillis()
                            if (now - lastReport >= 200L || downloaded >= total) {
                                lastReport = now
                                onProgress((downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun checkIdle() {
        if (activeJobs.isEmpty()) {
            totalCount.set(0)
            doneCount.set(0)
            stopForegroundCompat()
            stopSelf()
        } else {
            updateNotification(force = true)
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Offline downloads", NotificationManager.IMPORTANCE_LOW),
                )
            }
        }
    }

    private fun updateNotification(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotifyMs < 400L) return
        lastNotifyMs = now
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val cancelIntent = Intent(this, ArkDownloadService::class.java).apply { action = ACTION_CANCEL_ALL }
        val cancelPending = PendingIntent.getService(
            this,
            1,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val openPending = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(
                this,
                0,
                it.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val total = totalCount.get().coerceAtLeast(1)
        val done = doneCount.get().coerceIn(0, total)
        val text = if (total > 1) "$done of $total completed" else "${currentProgress}%"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ark_logo)
            .setContentTitle("Downloading $currentTitle")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, currentProgress, currentProgress == 0)
            .setContentIntent(openPending)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Cancel", cancelPending)
            .build()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun parseTracksJson(raw: String): List<TrackItem> = runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            TrackItem(
                id = o.getString("id"),
                title = o.getString("title"),
                artist = o.optString("artist", ""),
                durationSecs = if (o.has("duration_secs") && !o.isNull("duration_secs")) o.getInt("duration_secs") else null,
                thumbnailUrl = o.optString("thumbnail_url", "").ifBlank { null },
                hiResThumbnailUrl = o.optString("hi_res_thumbnail_url", "").ifBlank { null },
            )
        }
    }.getOrDefault(emptyList())

    companion object {
        private const val CHANNEL_ID = "ark_downloads"
        private const val NOTIFICATION_ID = 4201
        const val ACTION_ENQUEUE = "dev.ark.proof.action.ENQUEUE_DOWNLOADS"
        const val ACTION_CANCEL_ONE = "dev.ark.proof.action.CANCEL_ONE_DOWNLOAD"
        const val ACTION_CANCEL_ALL = "dev.ark.proof.action.CANCEL_ALL_DOWNLOADS"
        const val EXTRA_TRACKS_JSON = "tracks_json"
        const val EXTRA_VIDEO_ID = "video_id"

        fun enqueue(context: Context, tracks: List<TrackItem>) {
            if (tracks.isEmpty()) return
            val arr = JSONArray()
            for (t in tracks) {
                arr.put(
                    JSONObject().apply {
                        put("id", t.id)
                        put("title", t.title)
                        put("artist", t.artist)
                        if (t.durationSecs != null) put("duration_secs", t.durationSecs)
                        if (t.thumbnailUrl != null) put("thumbnail_url", t.thumbnailUrl)
                        if (t.hiResThumbnailUrl != null) put("hi_res_thumbnail_url", t.hiResThumbnailUrl)
                    },
                )
            }
            val intent = Intent(context, ArkDownloadService::class.java).apply {
                action = ACTION_ENQUEUE
                putExtra(EXTRA_TRACKS_JSON, arr.toString())
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun cancelOne(context: Context, videoId: String) {
            val intent = Intent(context, ArkDownloadService::class.java).apply {
                action = ACTION_CANCEL_ONE
                putExtra(EXTRA_VIDEO_ID, videoId)
            }
            context.startService(intent)
        }

        fun cancelAll(context: Context) {
            val intent = Intent(context, ArkDownloadService::class.java).apply {
                action = ACTION_CANCEL_ALL
            }
            context.startService(intent)
        }
    }
}
