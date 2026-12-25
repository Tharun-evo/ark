package dev.ark.proof

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class PlaybackUiState(
    val queue: List<TrackItem> = emptyList(),
    val queueIndex: Int = -1,
    val sourceTitle: String = "Ark",
    val statusText: String? = null,
    val errorDetails: String? = null,
    val isLoading: Boolean = false,
)

@OptIn(UnstableApi::class)
class ArkPlaybackService : MediaSessionService() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var resolveJob: Job? = null
    private var statsJob: Job? = null
    private var statsTrackId: String? = null
    private var statsAccumulatedMs: Long = 0L
    private var statsCounted: Boolean = false
    private var retriedTrackId: String? = null
    private var lastClient: String = "unknown"
    private var lastRetryAttempted: Boolean = false

    private lateinit var exoPlayer: ExoPlayer
    private lateinit var sessionPlayer: ArkSessionPlayer
    private lateinit var httpFactory: DefaultHttpDataSource.Factory
    private var mediaSession: MediaSession? = null

    private var queue: List<TrackItem> = emptyList()
    private var queueIndex: Int = -1
    private var sourceTitle: String = "Ark"
    private var shuffle: Boolean = false
    private var repeat: Int = Player.REPEAT_MODE_OFF

    override fun onCreate() {
        super.onCreate()
        ArkBridge.init(filesDir.absolutePath)
        ListeningStatsStore.init(this)
        AuthStore.loadCookie(this)?.let { ArkBridge.setCookie(it) }

        httpFactory = DefaultHttpDataSource.Factory()
            .setUserAgent("Ark-Android/0.1")
            .setAllowCrossProtocolRedirects(true)

        val dataSourceFactory = DefaultDataSource.Factory(this, httpFactory)

        exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()

        exoPlayer.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    ListeningStatsStore.flush(this@ArkPlaybackService)
                    playNext(auto = true)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (!isPlaying) {
                    ListeningStatsStore.flush(this@ArkPlaybackService)
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val track = queue.getOrNull(queueIndex)
                if (track != null &&
                    retriedTrackId != track.id &&
                    DownloadStore.localAudioFile(this@ArkPlaybackService, track.id) == null
                ) {
                    retriedTrackId = track.id
                    lastRetryAttempted = true
                    playAt(queueIndex, isRetry = true)
                    return
                }
                val raw = error.cause?.message ?: error.message ?: "Playback error"
                val msg = "${error.errorCodeName}: ${sanitizeErrorText(raw)}"
                updateUiState(
                    status = msg,
                    errorDetails = buildErrorDetails(msg),
                )
            }
        })

        statsJob = serviceScope.launch {
            while (true) {
                delay(1000L)
                val track = queue.getOrNull(queueIndex)
                if (track != null && exoPlayer.isPlaying && exoPlayer.playbackState == Player.STATE_READY) {
                    if (statsTrackId != track.id) {
                        statsTrackId = track.id
                        statsAccumulatedMs = 0L
                        statsCounted = false
                    }
                    statsAccumulatedMs += 1000L
                    val countPlay = !statsCounted && statsAccumulatedMs >= 5_000L
                    if (countPlay) statsCounted = true
                    ListeningStatsStore.recordPlaybackTick(this@ArkPlaybackService, track, 1000L, countPlay)
                }
            }
        }

        sessionPlayer = ArkSessionPlayer(exoPlayer)

        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val pending = launchIntent?.let {
            PendingIntent.getActivity(
                this,
                0,
                it.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        val builder = MediaSession.Builder(this, sessionPlayer)
            .setCallback(SessionCallback())
        if (pending != null) {
            builder.setSessionActivity(pending)
        }
        mediaSession = builder.build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        ListeningStatsStore.flush(this)
        statsJob?.cancel()
        resolveJob?.cancel()
        serviceScope.cancel()
        mediaSession?.run {
            exoPlayer.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }

    private fun updateUiState(
        status: String?,
        errorDetails: String? = null,
        isLoading: Boolean = false,
    ) {
        _uiState.value = PlaybackUiState(
            queue = queue,
            queueIndex = queueIndex,
            sourceTitle = sourceTitle,
            statusText = status,
            errorDetails = errorDetails,
            isLoading = isLoading,
        )
    }

    private fun sanitizeErrorText(raw: String?): String {
        if (raw.isNullOrBlank()) return "Unknown error"
        return raw
            .replace(Regex("https?://\\S+"), "[url]")
            .replace(Regex("(?i)(cookie|sapisid|authorization|token)=\\S+"), "$1=[redacted]")
            .take(240)
    }

    private fun buildErrorDetails(errorSummary: String): String {
        return buildString {
            appendLine("Ark ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
            appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL}")
            appendLine("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            appendLine("Client: $lastClient | Retry: ${if (lastRetryAttempted) "yes" else "no"}")
            append("Error: ${sanitizeErrorText(errorSummary)}")
        }
    }

    private fun hasNextItem(): Boolean {
        if (queue.isEmpty()) return false
        if (repeat == Player.REPEAT_MODE_ALL || repeat == Player.REPEAT_MODE_ONE) return true
        if (shuffle && queue.size > 1) return true
        return queueIndex + 1 < queue.size
    }

    private fun hasPreviousItem(): Boolean {
        if (queue.isEmpty()) return false
        if (repeat == Player.REPEAT_MODE_ALL || repeat == Player.REPEAT_MODE_ONE) return true
        return queueIndex > 0 || exoPlayer.currentPosition > 3000L
    }

    private fun playAt(index: Int, isRetry: Boolean = false) {
        if (index !in queue.indices) return
        queueIndex = index
        val track = queue[index]
        if (!isRetry) {
            retriedTrackId = null
            lastRetryAttempted = false
        } else {
            lastRetryAttempted = true
        }
        resolveJob?.cancel()

        val localFile = DownloadStore.localAudioFile(this, track.id)
        if (localFile != null) {
            lastClient = "local file"
            val coverUri = DownloadStore.localCoverFile(this, track.id)?.let { Uri.fromFile(it).toString() }
            val offlineTrack = if (coverUri != null) {
                track.copy(thumbnailUrl = coverUri, hiResThumbnailUrl = coverUri)
            } else {
                track
            }
            exoPlayer.setMediaItem(buildMediaItem(offlineTrack, Uri.fromFile(localFile).toString()))
            exoPlayer.prepare()
            exoPlayer.play()
            updateUiState(null)
            return
        }

        updateUiState(null, isLoading = true)

        resolveJob = serviceScope.launch {
            val res = withContext(Dispatchers.IO) {
                ArkBridge.resolveStreamWithFallback(track.id, isRetry)
            }
            runCatching {
                val obj = JSONObject(res)
                if (obj.has("error")) {
                    val err = sanitizeErrorText(obj.getString("error"))
                    if (!isRetry && retriedTrackId != track.id) {
                        retriedTrackId = track.id
                        lastRetryAttempted = true
                        playAt(index, isRetry = true)
                    } else {
                        updateUiState(err, errorDetails = buildErrorDetails(err))
                    }
                } else {
                    val url = obj.getString("url")
                    val ua = obj.optString("user_agent", "")
                    lastClient = obj.optString("client", "unknown")
                    if (ua.isNotBlank()) {
                        httpFactory.setUserAgent(ua)
                    }
                    if (lastClient.startsWith("WEB_REMIX")) {
                        httpFactory.setDefaultRequestProperties(
                            mapOf(
                                "Origin" to "https://music.youtube.com",
                                "Referer" to "https://music.youtube.com/",
                            ),
                        )
                    } else {
                        httpFactory.setDefaultRequestProperties(emptyMap())
                    }
                    exoPlayer.setMediaItem(buildMediaItem(track, url))
                    exoPlayer.prepare()
                    exoPlayer.play()
                    updateUiState(null)
                }
            }.onFailure {
                val err = sanitizeErrorText(it.message)
                if (!isRetry && retriedTrackId != track.id) {
                    retriedTrackId = track.id
                    lastRetryAttempted = true
                    playAt(index, isRetry = true)
                } else {
                    updateUiState("Stream error: $err", errorDetails = buildErrorDetails("Stream error: $err"))
                }
            }
        }
    }

    private fun playNext(auto: Boolean = false) {
        if (queue.isEmpty()) return
        val next = when {
            auto && repeat == Player.REPEAT_MODE_ONE -> queueIndex
            shuffle && queue.size > 1 -> queue.indices.filter { it != queueIndex }.random()
            queueIndex + 1 < queue.size -> queueIndex + 1
            repeat == Player.REPEAT_MODE_ALL -> 0
            else -> -1
        }
        if (next >= 0) {
            playAt(next)
        }
    }

    private fun playPrevious() {
        if (queue.isEmpty()) return
        if (exoPlayer.currentPosition > 3000L) {
            exoPlayer.seekTo(0L)
            return
        }
        val prev = when {
            queueIndex - 1 >= 0 -> queueIndex - 1
            repeat == Player.REPEAT_MODE_ALL -> queue.lastIndex
            else -> 0
        }
        playAt(prev)
    }

    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(CMD_SET_QUEUE, Bundle.EMPTY))
                .add(SessionCommand(CMD_JUMP_TO, Bundle.EMPTY))
                .add(SessionCommand(CMD_CLEAR_QUEUE, Bundle.EMPTY))
                .add(SessionCommand(CMD_CLEAR_ERROR, Bundle.EMPTY))
                .build()
            val playerCommands = MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS.buildUpon()
                .add(Player.COMMAND_SEEK_TO_NEXT)
                .add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS)
                .add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .add(Player.COMMAND_SET_SHUFFLE_MODE)
                .add(Player.COMMAND_SET_REPEAT_MODE)
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .setAvailablePlayerCommands(playerCommands)
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                CMD_SET_QUEUE -> {
                    val json = args.getString(ARG_TRACKS_JSON) ?: "[]"
                    val index = args.getInt(ARG_INDEX, 0)
                    sourceTitle = args.getString(ARG_SOURCE_TITLE) ?: "Ark"
                    val parsed = runCatching { parseQueue(JSONArray(json)) }.getOrDefault(emptyList())
                    if (parsed.isNotEmpty()) {
                        queue = parsed
                        playAt(index.coerceIn(0, parsed.lastIndex))
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CMD_JUMP_TO -> {
                    val index = args.getInt(ARG_INDEX, -1)
                    if (index in queue.indices) {
                        playAt(index)
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CMD_CLEAR_QUEUE -> {
                    resolveJob?.cancel()
                    exoPlayer.stop()
                    exoPlayer.clearMediaItems()
                    queue = emptyList()
                    queueIndex = -1
                    updateUiState(null)
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                CMD_CLEAR_ERROR -> {
                    updateUiState(null)
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }
    }

    private inner class ArkSessionPlayer(player: Player) : ForwardingPlayer(player) {
        override fun getAvailableCommands(): Player.Commands {
            return super.getAvailableCommands().buildUpon()
                .add(COMMAND_SEEK_TO_NEXT)
                .add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(COMMAND_SEEK_TO_PREVIOUS)
                .add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .add(COMMAND_SET_SHUFFLE_MODE)
                .add(COMMAND_SET_REPEAT_MODE)
                .build()
        }

        override fun isCommandAvailable(command: Int): Boolean = when (command) {
            COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> hasNextItem()
            COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> hasPreviousItem()
            COMMAND_SET_SHUFFLE_MODE, COMMAND_SET_REPEAT_MODE -> true
            else -> super.isCommandAvailable(command)
        }

        override fun hasNextMediaItem(): Boolean = hasNextItem()
        override fun hasPreviousMediaItem(): Boolean = hasPreviousItem()

        override fun seekToNext() {
            playNext(auto = false)
        }

        override fun seekToNextMediaItem() {
            playNext(auto = false)
        }

        override fun seekToPrevious() {
            playPrevious()
        }

        override fun seekToPreviousMediaItem() {
            playPrevious()
        }

        override fun getShuffleModeEnabled(): Boolean = shuffle

        override fun setShuffleModeEnabled(shuffleModeEnabled: Boolean) {
            shuffle = shuffleModeEnabled
            super.setShuffleModeEnabled(shuffleModeEnabled)
        }

        override fun getRepeatMode(): Int = repeat

        override fun setRepeatMode(repeatMode: Int) {
            repeat = repeatMode
            super.setRepeatMode(REPEAT_MODE_OFF)
        }
    }

    companion object {
        const val CMD_SET_QUEUE = "dev.ark.proof.SET_QUEUE"
        const val CMD_JUMP_TO = "dev.ark.proof.JUMP_TO"
        const val CMD_CLEAR_QUEUE = "dev.ark.proof.CLEAR_QUEUE"
        const val CMD_CLEAR_ERROR = "dev.ark.proof.CLEAR_ERROR"
        const val ARG_TRACKS_JSON = "tracks_json"
        const val ARG_INDEX = "index"
        const val ARG_SOURCE_TITLE = "source_title"

        private val _uiState = MutableStateFlow(PlaybackUiState())
        val uiState: StateFlow<PlaybackUiState> = _uiState.asStateFlow()

        fun buildMediaItem(track: TrackItem, streamUrl: String): MediaItem {
            val art = track.hiResThumbnailUrl?.takeIf { it.isNotBlank() }
                ?: track.thumbnailUrl?.takeIf { it.isNotBlank() }
            val meta = MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist)
                .apply {
                    art?.let { setArtworkUri(Uri.parse(it)) }
                }
                .build()
            return MediaItem.Builder()
                .setMediaId(track.id)
                .setUri(streamUrl)
                .setMediaMetadata(meta)
                .build()
        }

        private fun parseQueue(arr: JSONArray): List<TrackItem> = (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            TrackItem(
                id = o.getString("id"),
                title = o.getString("title"),
                artist = o.optString("artist", ""),
                durationSecs = if (o.isNull("duration_secs")) null else o.getInt("duration_secs"),
                thumbnailUrl = if (o.isNull("thumbnail_url")) null else o.optString("thumbnail_url").takeIf { it.isNotBlank() },
                hiResThumbnailUrl = if (o.isNull("hi_res_thumbnail_url")) null else o.optString("hi_res_thumbnail_url").takeIf { it.isNotBlank() },
            )
        }
    }
}
