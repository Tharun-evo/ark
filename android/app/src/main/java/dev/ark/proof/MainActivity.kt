package dev.ark.proof

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import coil.compose.AsyncImage
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class TrackItem(
    val id: String,
    val title: String,
    val artist: String,
    val durationSecs: Int?,
    val thumbnailUrl: String?,
    val hiResThumbnailUrl: String? = null,
)

data class CardItem(
    val id: String,
    val isAlbum: Boolean,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
)

data class ChipItem(
    val title: String,
    val params: String?,
    val selected: Boolean,
)

data class HomeShelf(
    val title: String,
    val tracks: List<TrackItem>,
    val cards: List<CardItem>,
)

data class MoodItem(
    val title: String,
    val params: String,
    val color: Long,
)

data class LyricLine(
    val startMs: Int,
    val durMs: Int,
    val text: String,
    val instrumental: Boolean,
)

data class LyricsState(
    val loading: Boolean = false,
    val synced: Boolean = false,
    val lines: List<LyricLine> = emptyList(),
)

enum class BottomTab(val label: String) {
    Home("Home"),
    Explore("Explore"),
    Library("Library"),
    Profile("Profile"),
}

enum class PlayerOverlay {
    None,
    Full,
    Lyrics,
    Queue,
}

class MainActivity : ComponentActivity() {
    private val notifLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        ArkBridge.init(filesDir.absolutePath)
        DownloadStore.init(this)
        ListeningStatsStore.init(this)
        ProfilePrefs.init(this)
        ArkUpdater.scheduleBackgroundCheck(this)
        val initialSignedIn = AuthStore.loadCookie(this)?.let { cookie ->
            ArkBridge.setGuestMode(false)
            ArkBridge.setCookie(cookie)
            ListeningStatsStore.setGuestMode(false)
            true
        } ?: false

        setContent {
            MaterialTheme(colorScheme = ArkColorScheme, typography = ArkTypography) {
                Surface(modifier = Modifier.fillMaxSize(), color = ArkBg) {
                    ArkApp(initialSignedIn = initialSignedIn)
                }
            }
        }
    }
}

@Composable
private fun ArkApp(initialSignedIn: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var signedIn by remember { mutableStateOf(initialSignedIn) }
    var isGuest by remember { mutableStateOf(false) }
    var showLoginWebView by remember { mutableStateOf(false) }
    var showGuestRestrictionDialog by remember { mutableStateOf(false) }
    var guestNoticeDismissed by remember { mutableStateOf(false) }
    var showSearch by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { BottomTab.entries.size })
    var pagerScrollJob by remember { mutableStateOf<Job?>(null) }
    var openCollectionTitle by remember { mutableStateOf<String?>(null) }
    var openCollectionId by remember { mutableStateOf<String?>(null) }

    fun selectTab(tab: BottomTab) {
        openCollectionTitle = null
        openCollectionId = null
        pagerScrollJob?.cancel()
        pagerScrollJob = scope.launch {
            pagerState.animateScrollToPage(tab.ordinal)
        }
    }
    var collectionTracks by remember { mutableStateOf<List<TrackItem>>(emptyList()) }
    var removeConfirmTrack by remember { mutableStateOf<TrackItem?>(null) }

    val downloadStates by DownloadStore.states.collectAsState()
    val downloadedTracks by DownloadStore.downloadedTracks.collectAsState()
    val wifiOnly by DownloadStore.wifiOnly.collectAsState()
    val downloadStatus by DownloadStore.statusMessage.collectAsState()
    var availableUpdate by remember { mutableStateOf<AndroidReleaseUpdate?>(null) }

    var likedIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    var controller by remember { mutableStateOf<MediaController?>(null) }
    val playbackState by ArkPlaybackService.uiState.collectAsState()
    val queue = playbackState.queue
    val queueIndex = playbackState.queueIndex
    val currentTrack = queue.getOrNull(queueIndex)
    var isPlaying by remember { mutableStateOf(false) }
    var positionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var shuffleEnabled by remember { mutableStateOf(false) }
    var repeatMode by remember { mutableIntStateOf(Player.REPEAT_MODE_OFF) }
    var overlay by remember { mutableStateOf(PlayerOverlay.None) }
    var localStatus by remember { mutableStateOf<String?>(null) }
    var isOpeningCollection by remember { mutableStateOf(false) }
    val statusText = playbackState.statusText ?: downloadStatus ?: localStatus
    var lyricsState by remember { mutableStateOf(LyricsState()) }

    val lifecycleOwner = LocalLifecycleOwner.current

    fun checkUpdatesIfDue() {
        if (!ArkUpdater.shouldAutoCheck(context)) return
        scope.launch {
            ArkUpdater.checkForUpdate().onSuccess { upd ->
                ArkUpdater.markChecked(context)
                if (upd != null && !ArkUpdater.isDismissedToday(context, upd.version)) {
                    availableUpdate = upd
                }
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START) {
                checkUpdatesIfDue()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(signedIn) {
        checkUpdatesIfDue()
        if (!signedIn) {
            likedIds = emptySet()
            return@LaunchedEffect
        }
        val json = withContext(Dispatchers.IO) { ArkBridge.likedIds() }
        runCatching {
            val arr = JSONArray(json)
            likedIds = (0 until arr.length()).map { arr.getString(it) }.toSet()
        }
    }

    fun toggleLike(videoId: String) {
        if (isGuest) {
            showGuestRestrictionDialog = true
            return
        }
        val next = videoId !in likedIds
        likedIds = if (next) likedIds + videoId else likedIds - videoId
        scope.launch {
            val res = withContext(Dispatchers.IO) { ArkBridge.setLike(videoId, next) }
            runCatching {
                val obj = JSONObject(res)
                if (obj.has("error")) {
                    // Revert on failure
                    likedIds = if (next) likedIds - videoId else likedIds + videoId
                    localStatus = obj.getString("error")
                }
            }
        }
    }

    DisposableEffect(context) {
        val token = SessionToken(context, ComponentName(context, ArkPlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            runCatching {
                val c = future.get()
                controller = c
                isPlaying = c.isPlaying
                shuffleEnabled = c.shuffleModeEnabled
                repeatMode = c.repeatMode
            }
        }, MoreExecutors.directExecutor())
        onDispose {
            MediaController.releaseFuture(future)
            controller = null
        }
    }

    fun playAt(list: List<TrackItem>, idx: Int, sourceTitle: String) {
        if (idx !in list.indices) return
        val c = controller
        if (c == null) {
            localStatus = "Playback service connecting..."
            return
        }
        localStatus = null
        val arr = JSONArray()
        for (t in list) {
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
        val args = Bundle().apply {
            putString(ArkPlaybackService.ARG_TRACKS_JSON, arr.toString())
            putInt(ArkPlaybackService.ARG_INDEX, idx)
            putString(ArkPlaybackService.ARG_SOURCE_TITLE, sourceTitle)
        }
        c.sendCustomCommand(SessionCommand(ArkPlaybackService.CMD_SET_QUEUE, Bundle.EMPTY), args)
    }

    LaunchedEffect(currentTrack?.id) {
        val track = currentTrack
        if (track == null) {
            lyricsState = LyricsState()
            return@LaunchedEffect
        }
        lyricsState = LyricsState(loading = true)
        val lyrJson = withContext(Dispatchers.IO) {
            ArkBridge.fetchLyrics(track.id, track.title, track.artist, track.durationSecs ?: 0)
        }
        lyricsState = runCatching {
            val obj = JSONObject(lyrJson)
            val synced = obj.optBoolean("synced", false)
            val arr = obj.optJSONArray("lines") ?: JSONArray()
            val lines = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                LyricLine(
                    startMs = o.optInt("start_ms", 0),
                    durMs = o.optInt("dur_ms", 0),
                    text = o.optString("text", ""),
                    instrumental = o.optBoolean("instrumental", false),
                )
            }
            LyricsState(loading = false, synced = synced, lines = lines)
        }.getOrElse { LyricsState(loading = false) }
    }

    DisposableEffect(controller) {
        val c = controller ?: return@DisposableEffect onDispose {}
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onShuffleModeEnabledChanged(enabled: Boolean) {
                shuffleEnabled = enabled
            }

            override fun onRepeatModeChanged(mode: Int) {
                repeatMode = mode
            }
        }
        c.addListener(listener)
        onDispose { c.removeListener(listener) }
    }

    LaunchedEffect(controller, isPlaying, queueIndex) {
        while (true) {
            val c = controller
            if (c != null) {
                isPlaying = c.isPlaying
                positionMs = c.currentPosition.coerceAtLeast(0L)
                durationMs = c.duration.coerceAtLeast(0L)
            }
            delay(400)
        }
    }

    val canNavigateBack = showLoginWebView ||
        showSettings ||
        (currentTrack != null && overlay != PlayerOverlay.None) ||
        showSearch ||
        openCollectionTitle != null ||
        pagerState.currentPage != BottomTab.Home.ordinal

    BackHandler(enabled = canNavigateBack) {
        when {
            currentTrack != null && (overlay == PlayerOverlay.Lyrics || overlay == PlayerOverlay.Queue) -> {
                overlay = PlayerOverlay.Full
            }
            currentTrack != null && overlay == PlayerOverlay.Full -> {
                overlay = PlayerOverlay.None
            }
            showLoginWebView -> {
                showLoginWebView = false
            }
            showSettings -> {
                showSettings = false
            }
            showSearch -> {
                showSearch = false
            }
            openCollectionTitle != null -> {
                openCollectionTitle = null
                openCollectionId = null
            }
            pagerState.currentPage != BottomTab.Home.ordinal -> {
                selectTab(BottomTab.Home)
            }
        }
    }

    if (showLoginWebView) {
        LoginScreen(
            onSignedIn = { cookie ->
                AuthStore.saveCookie(context, cookie)
                ArkBridge.setGuestMode(false)
                ArkBridge.setCookie(cookie)
                ListeningStatsStore.setGuestMode(false)
                isGuest = false
                signedIn = true
                showLoginWebView = false
            },
            onCancel = { showLoginWebView = false },
        )
        return
    }

    if (!signedIn && !isGuest) {
        WelcomeScreen(
            onSignInClick = { showLoginWebView = true },
            onGuestClick = {
                ArkBridge.setGuestMode(true)
                ListeningStatsStore.setGuestMode(true)
                guestNoticeDismissed = false
                isGuest = true
            },
        )
        return
    }

    val backdropState = rememberArkBackdropState(
        coverUrl = currentTrack?.hiResThumbnailUrl ?: currentTrack?.thumbnailUrl,
    )
    val backdropLayer = rememberGraphicsLayer()
    var backdropOrigin by remember { mutableStateOf(Offset.Zero) }

    CompositionLocalProvider(
        LocalArkAccent provides backdropState.accentColor,
        LocalBackdropLayer provides backdropLayer,
        LocalBackdropOrigin provides backdropOrigin,
    ) {
        if (showSettings) {
            SettingsScreen(
                isGuest = isGuest,
                onContinueWithGoogle = {
                    showSettings = false
                    showLoginWebView = true
                },
                onBack = { showSettings = false },
                onSignOut = {
                    controller?.sendCustomCommand(SessionCommand(ArkPlaybackService.CMD_CLEAR_QUEUE, Bundle.EMPTY), Bundle.EMPTY)
                    if (isGuest) {
                        ArkBridge.setGuestMode(false)
                        ListeningStatsStore.setGuestMode(false)
                        isGuest = false
                    } else {
                        AuthStore.clear(context)
                        ArkBridge.setCookie("")
                        signedIn = false
                    }
                    showSettings = false
                    overlay = PlayerOverlay.None
                },
            )
            return@CompositionLocalProvider
        }

        val isPlayerOverlay = currentTrack != null && overlay != PlayerOverlay.None

        Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { backdropOrigin = it.positionInRoot() }
                    .drawWithContent {
                        backdropLayer.record {
                            this@drawWithContent.drawContent()
                        }
                        drawLayer(backdropLayer)
                    },
            ) {
                ArkBackdropBackground(
                    state = backdropState,
                    isPlayerOverlay = isPlayerOverlay,
                    modifier = Modifier.fillMaxSize(),
                )
                if (rememberSnowActive() && !isPlayerOverlay) {
                    ChristmasSnowBackground(modifier = Modifier.fillMaxSize())
                }

                if (!isPlayerOverlay && showSearch) {
                SearchScreen(
                    activeTrackId = currentTrack?.id,
                    likedIds = likedIds,
                    onToggleLike = ::toggleLike,
                    onBack = { showSearch = false },
                    onPlayTrack = { list, idx -> playAt(list, idx, "Search") },
                )
            } else if (!isPlayerOverlay) {
                val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                val listBottomPadding = (if (currentTrack != null) 152.dp else 76.dp) + navBottom
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { selectTab(BottomTab.Home) }
                                .padding(horizontal = 4.dp),
                        ) {
                            Image(
                                painter = painterResource(R.drawable.ark_logo),
                                contentDescription = "Ark logo",
                                modifier = Modifier.size(28.dp),
                            )
                            Text("Ark", style = MaterialTheme.typography.titleLarge)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (isOpeningCollection || playbackState.isLoading) {
                                CircularProgressIndicator(
                                    modifier = Modifier
                                        .padding(end = 8.dp)
                                        .size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = backdropState.accentColor,
                                )
                            }
                            IconButton(onClick = { showSearch = true }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Rounded.Search, contentDescription = "Search", tint = ArkText)
                            }
                            IconButton(onClick = { showSettings = true }, modifier = Modifier.size(48.dp)) {
                                Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = ArkText)
                            }
                        }
                    }

                    if (isGuest && !guestNoticeDismissed) {
                        Surface(
                            color = ArkSurfaceHigh,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, ArkOutlineVariant),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Guest mode: temporary session — guest accounts do not support permanent storage.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ArkTextDim,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(
                                    onClick = { guestNoticeDismissed = true },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = ArkTextDim, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        if (openCollectionTitle != null) {
                            CollectionScreen(
                                collectionId = openCollectionId,
                                title = openCollectionTitle!!,
                                tracks = collectionTracks,
                                activeTrackId = currentTrack?.id,
                                likedIds = likedIds,
                                downloadStates = downloadStates,
                                bottomPadding = listBottomPadding,
                                onToggleLike = ::toggleLike,
                                onDownloadClick = { track ->
                                    if (isGuest) {
                                        showGuestRestrictionDialog = true
                                    } else {
                                        when (downloadStates[track.id]) {
                                            is DownloadState.Queued, is DownloadState.Downloading -> ArkDownloadService.cancelOne(context, track.id)
                                            is DownloadState.Downloaded -> removeConfirmTrack = track
                                            else -> ArkDownloadService.enqueue(context, listOf(track))
                                        }
                                    }
                                },
                                onDownloadAll = {
                                    if (isGuest) {
                                        showGuestRestrictionDialog = true
                                    } else {
                                        ArkDownloadService.enqueue(context, collectionTracks)
                                    }
                                },
                                onCancelAllDownloads = { ArkDownloadService.cancelAll(context) },
                                onBack = {
                                    openCollectionTitle = null
                                    openCollectionId = null
                                },
                                onPlayTrack = { idx -> playAt(collectionTracks, idx, openCollectionTitle!!) },
                            )
                        } else {
                            HorizontalPager(
                                state = pagerState,
                                userScrollEnabled = openCollectionTitle == null,
                                modifier = Modifier.fillMaxSize(),
                            ) { page ->
                                when (BottomTab.entries[page]) {
                                BottomTab.Home -> HomeTab(
                                    activeTrackId = currentTrack?.id,
                                    likedIds = likedIds,
                                    bottomPadding = listBottomPadding,
                            onToggleLike = ::toggleLike,
                            onPlayTrack = { list, idx, src -> playAt(list, idx, src) },
                            onOpenCard = { card ->
                                scope.launch {
                                    isOpeningCollection = true
                                    localStatus = null
                                    val json = withContext(Dispatchers.IO) { ArkBridge.openCollection(card.id, card.isAlbum) }
                                    isOpeningCollection = false
                                    runCatching {
                                        val obj = JSONObject(json)
                                        if (obj.has("error")) {
                                            localStatus = obj.getString("error")
                                        } else {
                                            collectionTracks = parseTracks(obj.getJSONArray("tracks"))
                                            openCollectionId = card.id
                                            openCollectionTitle = obj.optString("title", card.title)
                                            localStatus = null
                                        }
                                    }.onFailure { localStatus = it.message }
                                }
                            },
                        )
                        BottomTab.Explore -> ExploreTab(
                            activeTrackId = currentTrack?.id,
                            likedIds = likedIds,
                            bottomPadding = listBottomPadding,
                            onToggleLike = ::toggleLike,
                            onPlayTrack = { list, idx, src -> playAt(list, idx, src) },
                            onOpenCard = { card ->
                                scope.launch {
                                    isOpeningCollection = true
                                    localStatus = null
                                    val json = withContext(Dispatchers.IO) { ArkBridge.openCollection(card.id, card.isAlbum) }
                                    isOpeningCollection = false
                                    runCatching {
                                        val obj = JSONObject(json)
                                        if (obj.has("error")) {
                                            localStatus = obj.getString("error")
                                        } else {
                                            collectionTracks = parseTracks(obj.getJSONArray("tracks"))
                                            openCollectionId = card.id
                                            openCollectionTitle = obj.optString("title", card.title)
                                            localStatus = null
                                        }
                                    }.onFailure { localStatus = it.message }
                                }
                            },
                            onOpenMood = { mood ->
                                scope.launch {
                                    isOpeningCollection = true
                                    localStatus = null
                                    val json = withContext(Dispatchers.IO) { ArkBridge.moodPage(mood.params) }
                                    runCatching {
                                        val arr = JSONArray(json)
                                        val firstCard = (0 until arr.length()).firstNotNullOfOrNull { i ->
                                            val s = arr.getJSONObject(i)
                                            parseCards(s.optJSONArray("cards") ?: JSONArray()).firstOrNull()
                                        }
                                        if (firstCard != null) {
                                            val colJson = withContext(Dispatchers.IO) { ArkBridge.openCollection(firstCard.id, firstCard.isAlbum) }
                                            val obj = JSONObject(colJson)
                                            collectionTracks = parseTracks(obj.getJSONArray("tracks"))
                                            openCollectionId = firstCard.id
                                            openCollectionTitle = mood.title
                                            localStatus = null
                                        } else {
                                            localStatus = "No playlists found for ${mood.title}"
                                        }
                                    }.onFailure { localStatus = it.message }
                                    isOpeningCollection = false
                                }
                            },
                        )
                        BottomTab.Library -> LibraryTab(
                            isGuest = isGuest,
                            activeTrackId = currentTrack?.id,
                            likedIds = likedIds,
                            downloadedTracks = downloadedTracks,
                            downloadStates = downloadStates,
                            wifiOnly = wifiOnly,
                            bottomPadding = listBottomPadding,
                            onRequireSignIn = { showGuestRestrictionDialog = true },
                            onContinueWithGoogle = { showLoginWebView = true },
                            onToggleLike = ::toggleLike,
                            onToggleWifiOnly = {
                                if (isGuest) {
                                    showGuestRestrictionDialog = true
                                } else {
                                    DownloadStore.setWifiOnly(context, !wifiOnly)
                                }
                            },
                            onRemoveDownload = {
                                if (isGuest) {
                                    showGuestRestrictionDialog = true
                                } else {
                                    removeConfirmTrack = it
                                }
                            },
                            onPlayTrack = { list, idx, src -> playAt(list, idx, src) },
                            onOpenCard = { card ->
                                scope.launch {
                                    isOpeningCollection = true
                                    localStatus = null
                                    val json = withContext(Dispatchers.IO) { ArkBridge.openCollection(card.id, card.isAlbum) }
                                    isOpeningCollection = false
                                    runCatching {
                                        val obj = JSONObject(json)
                                        if (obj.has("error")) {
                                            localStatus = obj.getString("error")
                                        } else {
                                            collectionTracks = parseTracks(obj.getJSONArray("tracks"))
                                            openCollectionId = card.id
                                            openCollectionTitle = obj.optString("title", card.title)
                                            localStatus = null
                                        }
                                    }.onFailure { localStatus = it.message }
                                }
                            },
                        )
                        BottomTab.Profile -> ProfileTab(
                            bottomPadding = listBottomPadding,
                            onPlayTopTracks = { tracks, idx -> playAt(tracks, idx, "Top 5") },
                        )
                                }
                            }
                }
            }
        }
                }
            } // end backdropLayer-recorded Box

            if (isPlayerOverlay && currentTrack != null) {
                when (overlay) {
                    PlayerOverlay.Full -> FullPlayerScreen(
                        track = currentTrack,
                        sourceTitle = playbackState.sourceTitle,
                        isPlaying = isPlaying,
                        isLiked = currentTrack.id in likedIds,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        shuffleEnabled = shuffleEnabled,
                        repeatMode = repeatMode,
                        onClose = { overlay = PlayerOverlay.None },
                        onToggleLike = { toggleLike(currentTrack.id) },
                        onOpenQueue = { overlay = PlayerOverlay.Queue },
                        onOpenLyrics = { overlay = PlayerOverlay.Lyrics },
                        onTogglePlay = {
                            val c = controller ?: return@FullPlayerScreen
                            if (c.isPlaying) c.pause() else c.play()
                        },
                        onPrevious = { controller?.seekToPrevious() },
                        onNext = { controller?.seekToNext() },
                        onSeek = { controller?.seekTo(it) },
                        onToggleShuffle = {
                            val next = !shuffleEnabled
                            shuffleEnabled = next
                            controller?.setShuffleModeEnabled(next)
                        },
                        onCycleRepeat = {
                            val next = when (repeatMode) {
                                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                                else -> Player.REPEAT_MODE_OFF
                            }
                            repeatMode = next
                            controller?.setRepeatMode(next)
                        },
                    )
                    PlayerOverlay.Lyrics -> LyricsScreen(
                        track = currentTrack,
                        lyricsState = lyricsState,
                        isPlaying = isPlaying,
                        positionMs = positionMs,
                        durationMs = durationMs,
                        onBack = { overlay = PlayerOverlay.Full },
                        onSeek = { controller?.seekTo(it) },
                        onTogglePlay = {
                            val c = controller ?: return@LyricsScreen
                            if (c.isPlaying) c.pause() else c.play()
                        },
                        onPrevious = { controller?.seekToPrevious() },
                        onNext = { controller?.seekToNext() },
                    )
                    PlayerOverlay.Queue -> QueueScreen(
                        queue = queue,
                        queueIndex = queueIndex,
                        onBack = { overlay = PlayerOverlay.Full },
                        onClear = {
                            controller?.sendCustomCommand(SessionCommand(ArkPlaybackService.CMD_CLEAR_QUEUE, Bundle.EMPTY), Bundle.EMPTY)
                            overlay = PlayerOverlay.None
                        },
                        onShuffle = {
                            val next = !shuffleEnabled
                            shuffleEnabled = next
                            controller?.setShuffleModeEnabled(next)
                        },
                        onSelectIndex = { idx ->
                            val args = Bundle().apply { putInt(ArkPlaybackService.ARG_INDEX, idx) }
                            controller?.sendCustomCommand(SessionCommand(ArkPlaybackService.CMD_JUMP_TO, Bundle.EMPTY), args)
                        },
                    )
                    PlayerOverlay.None -> {}
                }
            }

            if (!isPlayerOverlay && !showSearch) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                ) {
                    statusText?.let { msg ->
                        val clipboard = LocalClipboardManager.current
                        var copied by remember(msg) { mutableStateOf(false) }
                        Surface(
                            color = Color(0xD9201F26),
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, Color(0x66FFB4AB)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 4.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFFFB4AB),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                playbackState.errorDetails?.let { details ->
                                    TextButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(details))
                                            copied = true
                                        },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                    ) {
                                        Text(
                                            text = if (copied) "Copied" else "Copy error details",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = ArkPrimary,
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = {
                                        localStatus = null
                                        DownloadStore.setStatus(null)
                                        controller?.sendCustomCommand(
                                            SessionCommand(ArkPlaybackService.CMD_CLEAR_ERROR, Bundle.EMPTY),
                                            Bundle.EMPTY,
                                        )
                                    },
                                    modifier = Modifier.size(32.dp),
                                ) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Dismiss", tint = ArkTextDim, modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                    if (currentTrack != null) {
                        MiniPlayerBar(
                            track = currentTrack,
                            isPlaying = isPlaying,
                            positionMs = positionMs,
                            durationMs = durationMs,
                            onTogglePlay = {
                                val c = controller ?: return@MiniPlayerBar
                                if (c.isPlaying) c.pause() else c.play()
                            },
                            onPrevious = { controller?.seekToPrevious() },
                            onNext = { controller?.seekToNext() },
                            onOpenFull = { overlay = PlayerOverlay.Full },
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ArkSurfaceLowest),
                    ) {
                        HorizontalDivider(color = ArkOutlineVariant.copy(alpha = 0.4f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            BottomTab.entries.forEach { tab ->
                                val selected = pagerState.targetPage == tab.ordinal && openCollectionTitle == null
                                val icon = when (tab) {
                                    BottomTab.Home -> Icons.Rounded.Home
                                    BottomTab.Explore -> Icons.Rounded.Explore
                                    BottomTab.Library -> Icons.Rounded.LibraryMusic
                                    BottomTab.Profile -> Icons.Rounded.Person
                                }
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                        ) {
                                            selectTab(tab)
                                        }
                                        .padding(vertical = 4.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = tab.label,
                                        tint = if (selected) ArkText else ArkTextDim,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = tab.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) ArkText else ArkTextDim,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            removeConfirmTrack?.let { target ->
                AlertDialog(
                    onDismissRequest = { removeConfirmTrack = null },
                    containerColor = ArkSurfaceHigh,
                    title = { Text("Remove download?", color = ArkText) },
                    text = { Text("Remove \"${target.title}\" from offline storage?", color = ArkTextDim) },
                    confirmButton = {
                        TextButton(onClick = {
                            DownloadStore.remove(context, target.id)
                            removeConfirmTrack = null
                        }) {
                            Text("Remove", color = ArkPrimary)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { removeConfirmTrack = null }) {
                            Text("Cancel", color = ArkTextDim)
                        }
                    },
                )
            }

            availableUpdate?.let { update ->
                ArkUpdateDialog(
                    update = update,
                    onDismiss = { availableUpdate = null },
                    onSnoozeLater = {
                        ArkUpdater.dismissUntilNextDay(context, update.version)
                        availableUpdate = null
                    },
                )
            }

            if (showGuestRestrictionDialog) {
                AlertDialog(
                    onDismissRequest = { showGuestRestrictionDialog = false },
                    containerColor = ArkSurfaceHigh,
                    title = { Text("Sign in required", color = ArkText) },
                    text = {
                        Text(
                            "Sign in to unlock this feature. Create an account or continue with Google to save your music and playlists.",
                            color = ArkTextDim,
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                showGuestRestrictionDialog = false
                                showLoginWebView = true
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = ArkPrimary, contentColor = ArkOnPrimary),
                        ) {
                            Text("Continue with Google")
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showGuestRestrictionDialog = false }) {
                            Text("Maybe Later", color = ArkTextDim)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun WelcomeScreen(
    onSignInClick: () -> Unit,
    onGuestClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(Color(0xFF332161), ArkBg, ArkBg),
                ),
            )
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 32.dp),
    ) {
        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Surface(
                color = ArkSurfaceHigh,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.size(84.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Image(
                        painter = painterResource(R.drawable.ark_logo),
                        contentDescription = "Ark logo",
                        modifier = Modifier.size(52.dp),
                    )
                }
            }
            Spacer(Modifier.height(18.dp))
            Text("Ark", style = MaterialTheme.typography.headlineLarge)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "Your music, shifting its atmosphere with every cover.",
                style = MaterialTheme.typography.bodyMedium,
                color = ArkTextDim,
                textAlign = TextAlign.Center,
            )
        }

        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Button(
                onClick = onSignInClick,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF14121A)),
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Icon(Icons.Rounded.AccountCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("Continue with Google", style = MaterialTheme.typography.labelLarge, color = Color(0xFF14121A))
            }
            OutlinedButton(
                onClick = onGuestClick,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, ArkOutlineVariant),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
            ) {
                Text("Continue as Guest", style = MaterialTheme.typography.labelLarge, color = ArkText)
            }
        }
    }
}

@Composable
private fun HomeTab(
    activeTrackId: String?,
    likedIds: Set<String>,
    bottomPadding: Dp,
    onToggleLike: (String) -> Unit,
    onPlayTrack: (List<TrackItem>, Int, String) -> Unit,
    onOpenCard: (CardItem) -> Unit,
) {
    var chips by remember { mutableStateOf<List<ChipItem>>(emptyList()) }
    var shelves by remember { mutableStateOf<List<HomeShelf>>(emptyList()) }
    var fallbackSongs by remember { mutableStateOf<List<TrackItem>>(emptyList()) }
    var fallbackTitle by remember { mutableStateOf("Song mixes") }
    var selectedParams by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(selectedParams) {
        loading = true
        error = null
        fallbackSongs = emptyList()
        val json = withContext(Dispatchers.IO) { ArkBridge.homeFeed(selectedParams ?: "") }
        runCatching {
            val obj = JSONObject(json)
            if (obj.has("error")) {
                error = obj.getString("error")
            } else {
                val chipArr = obj.optJSONArray("chips") ?: JSONArray()
                chips = (0 until chipArr.length()).map { i ->
                    val c = chipArr.getJSONObject(i)
                    ChipItem(
                        title = c.optString("title", ""),
                        params = if (c.isNull("params")) null else c.optString("params"),
                        selected = c.optBoolean("selected", false),
                    )
                }
                val parsed = parseShelves(obj.optJSONArray("shelves") ?: JSONArray())
                shelves = parsed
                // Ensure Home has a Song mixes section with Play all if ytm::home only returned Card shelves
                if (parsed.none { it.tracks.isNotEmpty() }) {
                    val firstPlaylist = parsed.flatMap { it.cards }.firstOrNull { !it.isAlbum }
                    if (firstPlaylist != null) {
                        val colJson = withContext(Dispatchers.IO) { ArkBridge.openCollection(firstPlaylist.id, false) }
                        val colObj = JSONObject(colJson)
                        if (!colObj.has("error")) {
                            fallbackSongs = parseTracks(colObj.optJSONArray("tracks") ?: JSONArray())
                            fallbackTitle = firstPlaylist.title
                        }
                    }
                }
            }
        }.onFailure { error = it.message }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (chips.isNotEmpty()) {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(chips) { chip ->
                    val selected = chip.selected || (selectedParams != null && chip.params == selectedParams)
                    Surface(
                        color = if (selected) ArkPrimary else ArkSurfaceHigh.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .clickable {
                                selectedParams = if (selected) null else chip.params
                            },
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                            Text(
                                text = chip.title,
                                style = MaterialTheme.typography.labelLarge,
                                color = if (selected) ArkOnPrimary else ArkText,
                            )
                        }
                    }
                }
            }
        }

        when {
            loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = ArkPrimary) }
            error != null -> Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) { Text(error!!, color = ArkTextDim) }
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                if (fallbackSongs.isNotEmpty()) {
                    item {
                        SongShelfSection(
                            title = fallbackTitle,
                            tracks = fallbackSongs,
                            activeTrackId = activeTrackId,
                            likedIds = likedIds,
                            onToggleLike = onToggleLike,
                            onPlayTrack = { idx -> onPlayTrack(fallbackSongs, idx, fallbackTitle) },
                        )
                    }
                }
                items(shelves) { shelf ->
                    if (shelf.tracks.isNotEmpty()) {
                        SongShelfSection(
                            title = shelf.title,
                            tracks = shelf.tracks,
                            activeTrackId = activeTrackId,
                            likedIds = likedIds,
                            onToggleLike = onToggleLike,
                            onPlayTrack = { idx -> onPlayTrack(shelf.tracks, idx, shelf.title) },
                        )
                    } else if (shelf.cards.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(shelf.title, style = MaterialTheme.typography.headlineSmall)
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                items(shelf.cards) { card -> CardTile(card = card, onClick = { onOpenCard(card) }) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SongShelfSection(
    title: String,
    tracks: List<TrackItem>,
    activeTrackId: String?,
    likedIds: Set<String>,
    onToggleLike: (String) -> Unit,
    onPlayTrack: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Surface(
                color = ArkSurfaceHigh,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, ArkOutlineVariant),
                modifier = Modifier
                    .height(40.dp)
                    .clickable { onPlayTrack(0) },
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 16.dp)) {
                    Text("Play all", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            tracks.take(5).forEachIndexed { idx, track ->
                TrackRow(
                    track = track,
                    isActive = track.id == activeTrackId,
                    isLiked = track.id in likedIds,
                    onToggleLike = { onToggleLike(track.id) },
                    onClick = { onPlayTrack(idx) },
                )
            }
        }
    }
}

@Composable
private fun ExploreTab(
    activeTrackId: String?,
    likedIds: Set<String>,
    bottomPadding: Dp,
    onToggleLike: (String) -> Unit,
    onPlayTrack: (List<TrackItem>, Int, String) -> Unit,
    onOpenCard: (CardItem) -> Unit,
    onOpenMood: (MoodItem) -> Unit,
) {
    var topTracks by remember { mutableStateOf<List<TrackItem>>(emptyList()) }
    var newReleases by remember { mutableStateOf<List<CardItem>>(emptyList()) }
    var playlists by remember { mutableStateOf<List<CardItem>>(emptyList()) }
    var moods by remember { mutableStateOf<List<MoodItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        loading = true
        val json = withContext(Dispatchers.IO) { ArkBridge.explore() }
        runCatching {
            val obj = JSONObject(json)
            if (obj.has("error")) {
                error = obj.getString("error")
            } else {
                topTracks = parseTracks(obj.optJSONArray("top_tracks") ?: JSONArray())
                newReleases = parseCards(obj.optJSONArray("new_releases") ?: JSONArray())
                playlists = parseCards(obj.optJSONArray("playlists") ?: JSONArray())
                val mArr = obj.optJSONArray("moods") ?: JSONArray()
                moods = (0 until mArr.length()).map { i ->
                    val m = mArr.getJSONObject(i)
                    MoodItem(
                        title = m.optString("title", ""),
                        params = m.optString("params", ""),
                        color = m.optLong("color", 0xFF6E56CF),
                    )
                }
            }
        }.onFailure { error = it.message }
        loading = false
    }

    when {
        loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = ArkPrimary) }
        error != null -> Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) { Text(error!!, color = ArkTextDim) }
        else -> LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            if (topTracks.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Trending now", style = MaterialTheme.typography.headlineSmall)
                            Surface(
                                color = ArkSurfaceHigh,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, ArkOutlineVariant),
                                modifier = Modifier
                                    .height(40.dp)
                                    .clickable { onPlayTrack(topTracks, 0, "Trending now") },
                            ) {
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 16.dp)) {
                                    Text("Play all", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                        topTracks.take(5).forEachIndexed { idx, track ->
                            TrackRow(
                                track = track,
                                rank = idx + 1,
                                isActive = track.id == activeTrackId,
                                isLiked = track.id in likedIds,
                                onToggleLike = { onToggleLike(track.id) },
                                onClick = { onPlayTrack(topTracks, idx, "Trending now") },
                            )
                        }
                    }
                }
            }
            if (moods.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Moods & genres", style = MaterialTheme.typography.headlineSmall)
                        moods.take(6).chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                pair.forEach { mood ->
                                    Surface(
                                        color = ArkSurfaceHigh,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 50.dp)
                                            .clickable { onOpenMood(mood) },
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .width(4.dp)
                                                    .height(22.dp)
                                                    .clip(RoundedCornerShape(2.dp))
                                                    .background(Color(mood.color.toInt() or (0xFF shl 24))),
                                            )
                                            Text(mood.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
            val releases = newReleases.ifEmpty { playlists }
            if (releases.isNotEmpty()) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("New releases", style = MaterialTheme.typography.headlineSmall)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(releases) { card -> CardTile(card = card, onClick = { onOpenCard(card) }) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchScreen(
    activeTrackId: String?,
    likedIds: Set<String>,
    onToggleLike: (String) -> Unit,
    onBack: () -> Unit,
    onPlayTrack: (List<TrackItem>, Int) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { context.getSharedPreferences("ark_search", Context.MODE_PRIVATE) }
    var recent by remember {
        mutableStateOf(
            (prefs.getString("recent", "") ?: "")
                .split("\n")
                .filter { it.isNotBlank() },
        )
    }
    var query by remember { mutableStateOf("") }
    var tracks by remember { mutableStateOf<List<TrackItem>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var isSearching by remember { mutableStateOf(false) }
    var searchSeq by remember { mutableIntStateOf(0) }
    val accent = LocalArkAccent.current

    fun saveRecent(q: String) {
        val next = (listOf(q) + recent.filter { !it.equals(q, ignoreCase = true) }).take(8)
        recent = next
        prefs.edit().putString("recent", next.joinToString("\n")).apply()
    }

    fun removeRecent(q: String) {
        val next = recent.filter { it != q }
        recent = next
        prefs.edit().putString("recent", next.joinToString("\n")).apply()
    }

    suspend fun executeSearch(q: String) {
        val seq = ++searchSeq
        isSearching = true
        status = null
        val res = withContext(Dispatchers.IO) { ArkBridge.searchSongs(q) }
        if (seq != searchSeq) return
        isSearching = false
        runCatching {
            if (res.trimStart().startsWith("{")) {
                status = JSONObject(res).optString("error", res)
                tracks = emptyList()
            } else {
                tracks = parseTracks(JSONArray(res))
                status = if (tracks.isEmpty()) "No songs found" else null
            }
        }.onFailure { status = it.message }
    }

    LaunchedEffect(query) {
        val q = query.trim()
        if (q.isEmpty()) {
            searchSeq++
            isSearching = false
            tracks = emptyList()
            status = null
            return@LaunchedEffect
        }
        if (q.length < 2) {
            searchSeq++
            isSearching = false
            return@LaunchedEffect
        }
        delay(300)
        executeSearch(q)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = ArkText)
            }
            Surface(
                color = ArkSurfaceHigh,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, ArkOutlineVariant),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = null, tint = ArkTextDim, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (query.isEmpty()) {
                            Text("Search songs...", style = MaterialTheme.typography.bodyMedium, color = ArkTextDim)
                        }
                        BasicTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = ArkText),
                            cursorBrush = SolidColor(accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    val q = query.trim()
                                    if (q.isNotEmpty()) {
                                        saveRecent(q)
                                        scope.launch { executeSearch(q) }
                                    }
                                },
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    if (isSearching) {
                        CircularProgressIndicator(
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .size(16.dp),
                            strokeWidth = 2.dp,
                            color = accent,
                        )
                    }
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = ""; tracks = emptyList(); status = null }, modifier = Modifier.size(40.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Clear", tint = ArkTextDim, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        status?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = accent) }

        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (query.trim().isEmpty() && recent.isNotEmpty()) {
                item { Text("Recent searches", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 4.dp)) }
                items(recent) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable {
                                query = item
                                saveRecent(item)
                                scope.launch { executeSearch(item) }
                            }
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.History, contentDescription = null, tint = ArkTextDim)
                        Spacer(Modifier.width(12.dp))
                        Text(item, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { removeRecent(item) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Close, contentDescription = "Remove", tint = ArkTextDim, modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
            if (tracks.isNotEmpty()) {
                item { Text("Results", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(vertical = 4.dp)) }
                itemsIndexed(tracks) { idx, track ->
                    TrackRow(
                        track = track,
                        isActive = track.id == activeTrackId,
                        isLiked = track.id in likedIds,
                        onToggleLike = { onToggleLike(track.id) },
                        onClick = {
                            val q = query.trim()
                            if (q.isNotEmpty()) saveRecent(q)
                            onPlayTrack(tracks, idx)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun LibraryTab(
    isGuest: Boolean,
    activeTrackId: String?,
    likedIds: Set<String>,
    downloadedTracks: List<TrackItem>,
    downloadStates: Map<String, DownloadState>,
    wifiOnly: Boolean,
    bottomPadding: Dp,
    onRequireSignIn: () -> Unit,
    onContinueWithGoogle: () -> Unit,
    onToggleLike: (String) -> Unit,
    onToggleWifiOnly: () -> Unit,
    onRemoveDownload: (TrackItem) -> Unit,
    onPlayTrack: (List<TrackItem>, Int, String) -> Unit,
    onOpenCard: (CardItem) -> Unit,
) {
    if (isGuest) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                color = ArkSurfaceLow,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, ArkOutlineVariant),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(22.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Rounded.Lock, contentDescription = null, tint = ArkPrimary, modifier = Modifier.size(32.dp))
                    Text("Library is locked in Guest mode", style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    Text(
                        text = "Sign in to unlock this feature. Create an account or continue with Google to save your music and playlists.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = ArkTextDim,
                        textAlign = TextAlign.Center,
                    )
                    Button(
                        onClick = onContinueWithGoogle,
                        colors = ButtonDefaults.buttonColors(containerColor = ArkPrimary, contentColor = ArkOnPrimary),
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp),
                    ) {
                        Text("Continue with Google", style = MaterialTheme.typography.labelLarge)
                    }
                    TextButton(onClick = onRequireSignIn) {
                        Text("Learn more", color = ArkTextDim)
                    }
                }
            }
        }
        return
    }
    var filter by remember { mutableStateOf("All") }
    var playlists by remember { mutableStateOf<List<CardItem>>(emptyList()) }
    var albums by remember { mutableStateOf<List<CardItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(Unit) {
        loading = true
        val json = withContext(Dispatchers.IO) { ArkBridge.library() }
        runCatching {
            val obj = JSONObject(json)
            val loadedPlaylists = parseCards(obj.optJSONArray("playlists") ?: JSONArray())
            playlists = if (loadedPlaylists.any { it.id == "LM" || it.id == "VLLM" }) {
                loadedPlaylists
            } else {
                listOf(
                    CardItem(
                        id = "LM",
                        isAlbum = false,
                        title = "Liked Music",
                        subtitle = "Your liked songs",
                        thumbnailUrl = null,
                    ),
                ) + loadedPlaylists
            }
            albums = parseCards(obj.optJSONArray("albums") ?: JSONArray())
        }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize()) {
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(listOf("All", "Downloads", "Playlists", "Albums")) { label ->
                val selected = filter == label
                Surface(
                    color = if (selected) ArkPrimary else ArkSurfaceHigh,
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .heightIn(min = 40.dp)
                        .clickable { filter = label },
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) ArkOnPrimary else ArkText)
                    }
                }
            }
        }

        if (loading && filter != "Downloads") {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = ArkPrimary) }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (filter == "Downloads" || (filter == "All" && downloadedTracks.isNotEmpty())) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Downloads (${downloadedTracks.size})", style = MaterialTheme.typography.headlineSmall)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Surface(
                                    color = if (wifiOnly) ArkPrimary else ArkSurfaceHigh,
                                    shape = RoundedCornerShape(999.dp),
                                    modifier = Modifier
                                        .height(36.dp)
                                        .clickable(onClick = onToggleWifiOnly),
                                ) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
                                        Text(
                                            text = if (wifiOnly) "Wi-Fi only: On" else "Wi-Fi only",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (wifiOnly) ArkOnPrimary else ArkText,
                                        )
                                    }
                                }
                                if (downloadedTracks.isNotEmpty()) {
                                    Surface(
                                        color = ArkPrimary,
                                        shape = RoundedCornerShape(999.dp),
                                        modifier = Modifier
                                            .height(36.dp)
                                            .clickable { onPlayTrack(downloadedTracks, 0, "Downloads") },
                                    ) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
                                            Text("Play all", style = MaterialTheme.typography.labelMedium, color = ArkOnPrimary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (downloadedTracks.isEmpty()) {
                        item {
                            Text(
                                text = "No offline downloads yet. Open Liked Music to download songs.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = ArkTextDim,
                                modifier = Modifier.padding(vertical = 12.dp),
                            )
                        }
                    } else {
                        itemsIndexed(downloadedTracks) { idx, track ->
                            TrackRow(
                                track = track,
                                isActive = track.id == activeTrackId,
                                isLiked = track.id in likedIds,
                                downloadState = downloadStates[track.id] ?: DownloadState.Downloaded,
                                onDownloadClick = { onRemoveDownload(track) },
                                onToggleLike = { onToggleLike(track.id) },
                                onClick = { onPlayTrack(downloadedTracks, idx, "Downloads") },
                            )
                        }
                    }
                }
                if ((filter == "All" || filter == "Playlists") && playlists.isNotEmpty()) {
                    item {
                        if (filter == "All" && downloadedTracks.isNotEmpty()) Spacer(Modifier.height(6.dp))
                        Text("Playlists", style = MaterialTheme.typography.headlineSmall)
                    }
                    items(playlists) { card ->
                        CollectionRow(card = card, onClick = { onOpenCard(card) })
                    }
                }
                if ((filter == "All" || filter == "Albums") && albums.isNotEmpty()) {
                    item {
                        Spacer(Modifier.height(6.dp))
                        Text("Albums", style = MaterialTheme.typography.headlineSmall)
                    }
                    items(albums) { card ->
                        CollectionRow(card = card, onClick = { onOpenCard(card) })
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionScreen(
    collectionId: String?,
    title: String,
    tracks: List<TrackItem>,
    activeTrackId: String?,
    likedIds: Set<String>,
    downloadStates: Map<String, DownloadState>,
    bottomPadding: Dp,
    onToggleLike: (String) -> Unit,
    onDownloadClick: (TrackItem) -> Unit,
    onDownloadAll: () -> Unit,
    onCancelAllDownloads: () -> Unit,
    onBack: () -> Unit,
    onPlayTrack: (Int) -> Unit,
) {
    val isLikedMusic = collectionId == "LM" || collectionId == "VLLM" || title.equals("Liked Music", ignoreCase = true)
    val anyDownloading = tracks.any {
        val s = downloadStates[it.id]
        s is DownloadState.Queued || s is DownloadState.Downloading
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = ArkText)
                }
                Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (tracks.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (isLikedMusic) {
                        Surface(
                            color = ArkSurfaceHigh,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, ArkOutlineVariant),
                            modifier = Modifier
                                .height(40.dp)
                                .clickable(onClick = if (anyDownloading) onCancelAllDownloads else onDownloadAll),
                        ) {
                            Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 14.dp)) {
                                Text(
                                    text = if (anyDownloading) "Cancel all" else "Download all",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = ArkText,
                                )
                            }
                        }
                    }
                    Surface(
                        color = ArkPrimary,
                        shape = RoundedCornerShape(999.dp),
                        modifier = Modifier
                            .height(40.dp)
                            .clickable { onPlayTrack(0) },
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 16.dp)) {
                            Text("Play all", style = MaterialTheme.typography.labelLarge, color = ArkOnPrimary)
                        }
                    }
                }
            }
        }
        LazyColumn(
            contentPadding = PaddingValues(bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(tracks) { idx, track ->
                TrackRow(
                    track = track,
                    isActive = track.id == activeTrackId,
                    isLiked = track.id in likedIds,
                    downloadState = if (isLikedMusic) (downloadStates[track.id] ?: DownloadState.NotDownloaded) else null,
                    onDownloadClick = if (isLikedMusic) ({ onDownloadClick(track) }) else null,
                    onToggleLike = { onToggleLike(track.id) },
                    onClick = { onPlayTrack(idx) },
                )
            }
        }
    }
}

@Composable
private fun TrackRow(
    track: TrackItem,
    rank: Int? = null,
    isActive: Boolean = false,
    isLiked: Boolean = false,
    downloadState: DownloadState? = null,
    onDownloadClick: (() -> Unit)? = null,
    onToggleLike: () -> Unit,
    onClick: () -> Unit,
) {
    val accent = LocalArkAccent.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isActive) Color(0x1CFFFFFF) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 8.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (rank != null) {
            Text(
                text = rank.toString(),
                style = MaterialTheme.typography.labelLarge,
                color = ArkTextDim,
                modifier = Modifier.width(18.dp),
                textAlign = TextAlign.Center,
            )
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(ArkSurfaceHigh),
        ) {
            TrackCoverImage(
                track = track,
                modifier = Modifier.fillMaxSize(),
            )
            if (isActive) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0x88000000)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.GraphicEq, contentDescription = null, tint = ArkText)
                }
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleMedium,
                color = if (isActive) accent else ArkText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = listOfNotNull(
                track.artist.takeIf { it.isNotBlank() },
                track.durationSecs?.let { "%d:%02d".format(it / 60, it % 60) },
            ).joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (downloadState != null && onDownloadClick != null) {
            IconButton(onClick = onDownloadClick, modifier = Modifier.size(48.dp)) {
                when (downloadState) {
                    is DownloadState.Queued -> CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = accent,
                    )
                    is DownloadState.Downloading -> Box(contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(
                            progress = { downloadState.progress },
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.5.dp,
                            color = accent,
                            trackColor = ArkSurfaceHighest,
                        )
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = "Cancel download",
                            tint = ArkText,
                            modifier = Modifier.size(12.dp),
                        )
                    }
                    is DownloadState.Downloaded -> Icon(
                        Icons.Rounded.CheckCircle,
                        contentDescription = "Downloaded",
                        tint = accent,
                        modifier = Modifier.size(20.dp),
                    )
                    is DownloadState.Failed, is DownloadState.NotDownloaded -> Icon(
                        Icons.Rounded.DownloadForOffline,
                        contentDescription = "Download",
                        tint = ArkTextDim,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
        IconButton(onClick = onToggleLike, modifier = Modifier.size(48.dp)) {
            Icon(
                imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                contentDescription = if (isLiked) "Unlike" else "Like",
                tint = if (isLiked) accent else ArkTextDim,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

@Composable
private fun CollectionRow(card: CardItem, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AsyncImage(
            model = card.thumbnailUrl,
            contentDescription = card.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(52.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(ArkSurfaceHigh),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(card.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (card.subtitle.isNotBlank()) {
                Text(card.subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = ArkTextDim)
    }
}

@Composable
private fun CardTile(card: CardItem, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(140.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AsyncImage(
            model = card.thumbnailUrl,
            contentDescription = card.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(140.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(ArkSurfaceHigh),
        )
        Text(card.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (card.subtitle.isNotBlank()) {
            Text(card.subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun parseShelves(arr: JSONArray): List<HomeShelf> = (0 until arr.length()).map { i ->
    val o = arr.getJSONObject(i)
    HomeShelf(
        title = o.optString("title", ""),
        tracks = parseTracks(o.optJSONArray("tracks") ?: JSONArray()),
        cards = parseCards(o.optJSONArray("cards") ?: JSONArray()),
    )
}

private fun parseTracks(arr: JSONArray): List<TrackItem> = (0 until arr.length()).map { i ->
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

private fun parseCards(arr: JSONArray): List<CardItem> = (0 until arr.length()).map { i ->
    val o = arr.getJSONObject(i)
    CardItem(
        id = o.getString("id"),
        isAlbum = o.optBoolean("is_album", false),
        title = o.optString("title", ""),
        subtitle = o.optString("subtitle", ""),
        thumbnailUrl = if (o.isNull("thumbnail_url")) null else o.optString("thumbnail_url").takeIf { it.isNotBlank() },
    )
}
