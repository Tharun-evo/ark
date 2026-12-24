package dev.ark.proof

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Calendar
import java.util.concurrent.TimeUnit

data class AndroidReleaseUpdate(
    val tag: String,
    val version: String,
    val notes: String,
    val apkUrl: String,
    val apkName: String,
    val apkSizeBytes: Long = 0L,
)

object ArkUpdater {
    private const val RELEASES_URL = "https://api.github.com/repos/Tharun-evo/ark/releases?per_page=20"
    private const val PREFS = "ark_prefs"
    private const val KEY_LAST_CHECK = "last_update_check_ms"
    private const val KEY_DISMISSED_DAY = "update_dismissed_day"
    private const val KEY_DISMISSED_VER = "update_dismissed_ver"
    private const val KEY_NOTIFIED_VER = "update_notified_ver"
    private const val UPDATE_CHANNEL_ID = "ark_updates"
    private const val UPDATE_NOTIFICATION_ID = 4301
    private const val WORK_NAME = "ark_bg_update_check"
    private const val CHECK_INTERVAL_MS = 4L * 60L * 60L * 1000L

    fun scheduleBackgroundCheck(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = PeriodicWorkRequestBuilder<ArkUpdateWorker>(12, TimeUnit.HOURS)
            .setConstraints(constraints)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request,
        )
    }

    fun hasNotifiedVersion(context: Context, version: String): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_NOTIFIED_VER, null) == version

    fun markNotifiedVersion(context: Context, version: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_NOTIFIED_VER, version)
            .apply()
    }

    fun showUpdateNotification(context: Context, update: AndroidReleaseUpdate) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val nm = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && nm.getNotificationChannel(UPDATE_CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(UPDATE_CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
        val openIntent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val pending = openIntent?.let {
            PendingIntent.getActivity(
                context,
                UPDATE_NOTIFICATION_ID,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val rawSummary = formatReleaseNotes(update.notes)
            .lineSequence()
            .map { it.removePrefix("• ").trim() }
            .firstOrNull { it.isNotBlank() }
            ?: "Tap to update Ark to v${update.version}."
        val sizeSuffix = if (update.apkSizeBytes > 0L) " (${formatSizeMb(update.apkSizeBytes)})" else ""
        val summary = "$rawSummary$sizeSuffix"
        val notification = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ark_logo)
            .setContentTitle("New in Ark · v${update.version} ready")
            .setContentText(summary)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pending)
            .build()
        nm.notify(UPDATE_NOTIFICATION_ID, notification)
    }

    private fun todayKey(): String {
        val cal = Calendar.getInstance()
        return "%04d-%02d-%02d".format(
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH) + 1,
            cal.get(Calendar.DAY_OF_MONTH),
        )
    }

    fun shouldAutoCheck(context: Context): Boolean {
        val last = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getLong(KEY_LAST_CHECK, 0L)
        return System.currentTimeMillis() - last >= CHECK_INTERVAL_MS
    }

    fun markChecked(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_LAST_CHECK, System.currentTimeMillis())
            .apply()
    }

    fun dismissUntilNextDay(context: Context, version: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_DISMISSED_DAY, todayKey())
            .putString(KEY_DISMISSED_VER, version)
            .apply()
    }

    fun isDismissedToday(context: Context, version: String): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return prefs.getString(KEY_DISMISSED_DAY, null) == todayKey() &&
            prefs.getString(KEY_DISMISSED_VER, null) == version
    }

    fun formatSizeMb(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 10.0) "%.0f MB".format(mb) else "%.1f MB".format(mb)
    }

    fun extractHighlights(notes: String): List<String> {
        return formatReleaseNotes(notes)
            .lineSequence()
            .map { it.removePrefix("• ").trim() }
            .filter { it.isNotBlank() && !it.startsWith("What's New", ignoreCase = true) && !it.startsWith("Ark Android", ignoreCase = true) }
            .take(3)
            .toList()
    }

    fun formatReleaseNotes(raw: String): String {
        return raw.lines()
            .map { line ->
                var s = line.trim()
                s = s.replace(Regex("^#{1,6}\\s*"), "")
                s = s.replace(Regex("^[-*]\\s+"), "• ")
                s = s.replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
                s = s.replace("**", "").replace("__", "").replace("`", "")
                s = s.replace(Regex("(?<!\\w)\\*([^*]+)\\*(?!\\w)"), "$1")
                s
            }
            .joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }

    suspend fun checkForUpdate(currentVersion: String = BuildConfig.VERSION_NAME): Result<AndroidReleaseUpdate?> =
        withContext(Dispatchers.IO) {
            runCatching {
                val conn = (URL(RELEASES_URL).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("User-Agent", "Ark-Android/$currentVersion")
                }
                val body = try {
                    val code = conn.responseCode
                    if (code !in 200..299) error("GitHub HTTP $code")
                    conn.inputStream.bufferedReader().use { it.readText() }
                } finally {
                    conn.disconnect()
                }

                val releases = JSONArray(body)
                var best: AndroidReleaseUpdate? = null
                for (i in 0 until releases.length()) {
                    val rel = releases.getJSONObject(i)
                    if (rel.optBoolean("draft", false)) continue
                    val tag = rel.optString("tag_name", "")
                    if (!tag.startsWith("android-v")) continue
                    val ver = tag.removePrefix("android-v").trim()
                    if (compareSemver(ver, currentVersion) <= 0) continue

                    val assets = rel.optJSONArray("assets") ?: continue
                    var apkUrl: String? = null
                    var apkName: String? = null
                    var apkSize = 0L
                    for (j in 0 until assets.length()) {
                        val a = assets.getJSONObject(j)
                        val name = a.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = a.optString("browser_download_url", "")
                            apkName = name
                            apkSize = a.optLong("size", 0L)
                            break
                        }
                    }
                    if (apkUrl.isNullOrBlank() || apkName.isNullOrBlank()) continue

                    if (best == null || compareSemver(ver, best.version) > 0) {
                        best = AndroidReleaseUpdate(
                            tag = tag,
                            version = ver,
                            notes = rel.optString("body", "").trim(),
                            apkUrl = apkUrl,
                            apkName = apkName,
                            apkSizeBytes = apkSize,
                        )
                    }
                }
                best
            }
        }

    suspend fun downloadApk(
        context: Context,
        update: AndroidReleaseUpdate,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(context.filesDir, "updates").apply { mkdirs() }
            val tmp = File(dir, "ark-update.apk.tmp")
            val out = File(dir, "ark-update.apk")
            val conn = (URL(update.apkUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 30_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "Ark-Android/${BuildConfig.VERSION_NAME}")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) error("Download HTTP $code")
                val total = conn.contentLengthLong.takeIf { it > 0L } ?: update.apkSizeBytes
                var readTotal = 0L
                val buf = ByteArray(16 * 1024)
                conn.inputStream.use { input ->
                    FileOutputStream(tmp).use { output ->
                        while (true) {
                            val n = input.read(buf)
                            if (n <= 0) break
                            output.write(buf, 0, n)
                            readTotal += n
                            onProgress(readTotal, total)
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }

            if (out.exists()) out.delete()
            if (!tmp.renameTo(out)) {
                tmp.copyTo(out, overwrite = true)
                tmp.delete()
            }
            out
        }
    }

    fun promptInstallApk(context: Context, apkFile: File): Result<Unit> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
        } else {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(installIntent)
        }
    }

    suspend fun downloadAndPromptInstall(
        context: Context,
        update: AndroidReleaseUpdate,
        onProgress: (Float) -> Unit,
    ): Result<Unit> {
        val dl = downloadApk(context, update) { read, total ->
            if (total > 0L) onProgress((read.toFloat() / total.toFloat()).coerceIn(0f, 1f))
        }
        val file = dl.getOrElse { return Result.failure(it) }
        return promptInstallApk(context, file)
    }

    private fun compareSemver(a: String, b: String): Int {
        val pa = a.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val pb = b.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}

class ArkUpdateWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val res = ArkUpdater.checkForUpdate(BuildConfig.VERSION_NAME)
        val upd = res.getOrElse { return Result.retry() }
        ArkUpdater.markChecked(applicationContext)
        if (upd != null && !ArkUpdater.hasNotifiedVersion(applicationContext, upd.version)) {
            ArkUpdater.markNotifiedVersion(applicationContext, upd.version)
            ArkUpdater.showUpdateNotification(applicationContext, upd)
        }
        return Result.success()
    }
}
