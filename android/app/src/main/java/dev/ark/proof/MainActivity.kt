package dev.ark.proof

import android.Manifest
import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import coil.compose.AsyncImage
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Dispatchers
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
)

data class CardItem(
    val id: String,
    val isAlbum: Boolean,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
)

data class HomeShelf(
    val title: String,
    val tracks: List<TrackItem>,
    val cards: List<CardItem>,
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
    Search("Search"),
    Library("Library"),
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
        val initialSignedIn = AuthStore.loadCookie(this)?.let { cookie ->
            ArkBridge.setCookie(cookie)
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
    var showLogin by remember { mutableStateOf(false) }
    var activeTab by remember { mutableStateOf(BottomTab.Home) }
    var openCollectionTitle by remember { mutableStateOf<String?>(null) }
    var collectionTracks by remember { mutableStateOf<List<TrackItem>>(emptyList()) }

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
    var showFullPlayer by remember { mutableStateOf(false) }
    var localStatus by remember { mutableStateOf<String?>(null) }
    val statusText = playbackState.statusText ?: localStatus
    var lyricsState by remember { mutableStateOf(LyricsState()) }

    // Connect UI to ArkPlaybackService via MediaController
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

    fun playAt(list: List<TrackItem>, idx: Int) {
        if (idx !in list.indices) return
        val c = controller
        if (c == null) {
            localStatus = "Playback service not connected yet"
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
                },
            )
        }
        val args = Bundle().apply {
            putString(ArkPlaybackService.ARG_TRACKS_JSON, arr.toString())
            putInt(ArkPlaybackService.ARG_INDEX, idx)
        }
        c.sendCustomCommand(SessionCommand(ArkPlaybackService.CMD_SET_QUEUE, Bundle.EMPTY), args)
    }

    // Fetch synced lyrics whenever the active track changes (including auto-advance & lock-screen skips)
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

    // Listen to MediaController state changes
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

    // Poll progress smoothly while playing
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

    if (showLogin) {
        LoginScreen(
            onSignedIn = { cookie ->
                AuthStore.saveCookie(context, cookie)
                ArkBridge.setCookie(cookie)
                signedIn = true
                showLogin = false
            },
            onCancel = { showLogin = false },
        )
        return
    }

    if (showFullPlayer && currentTrack != null) {
        FullPlayerScreen(
            track = currentTrack,
            isPlaying = isPlaying,
            positionMs = positionMs,
            durationMs = durationMs,
            shuffleEnabled = shuffleEnabled,
            repeatMode = repeatMode,
            lyricsState = lyricsState,
            onClose = { showFullPlayer = false },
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
        return
    }

    Scaffold(
        containerColor = ArkBg,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Image(
                        painter = painterResource(R.drawable.ark_logo),
                        contentDescription = "Ark logo",
                        modifier = Modifier.size(30.dp),
                    )
                    Text("Ark", style = MaterialTheme.typography.headlineSmall)
                }
                if (signedIn) {
                    OutlinedButton(onClick = {
                        AuthStore.clear(context)
                        ArkBridge.setCookie("")
                        signedIn = false
                    }) {
                        Text("Sign out", color = ArkText)
                    }
                } else {
                    Button(
                        onClick = { showLogin = true },
                        colors = ButtonDefaults.buttonColors(containerColor = ArkAccent, contentColor = ArkText),
                    ) {
                        Text("Sign in")
                    }
                }
            }
        },
        bottomBar = {
            Column(modifier = Modifier.background(ArkSurface)) {
                statusText?.let { msg ->
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = ArkAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                    )
                }
                if (currentTrack != null) {
                    MiniPlayerBar(
                        track = currentTrack,
                        isPlaying = isPlaying,
                        onTogglePlay = {
                            val c = controller ?: return@MiniPlayerBar
                            if (c.isPlaying) c.pause() else c.play()
                        },
                        onNext = { controller?.seekToNext() },
                        onOpenFull = { showFullPlayer = true },
                    )
                }
                NavigationBar(containerColor = ArkSurface) {
                    BottomTab.entries.forEach { tab ->
                        val icon = when (tab) {
                            BottomTab.Home -> Icons.Rounded.Home
                            BottomTab.Search -> Icons.Rounded.Search
                            BottomTab.Library -> Icons.Rounded.LibraryMusic
                        }
                        NavigationBarItem(
                            selected = activeTab == tab && openCollectionTitle == null,
                            onClick = {
                                openCollectionTitle = null
                                activeTab = tab
                            },
                            icon = { Icon(icon, contentDescription = tab.label) },
                            label = { Text(tab.label) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = ArkAccent,
                                selectedTextColor = ArkText,
                                unselectedIconColor = ArkTextDim,
                                unselectedTextColor = ArkTextDim,
                                indicatorColor = ArkCard,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (openCollectionTitle != null) {
                CollectionScreen(
                    title = openCollectionTitle!!,
                    tracks = collectionTracks,
                    onBack = { openCollectionTitle = null },
                    onPlayTrack = { idx -> playAt(collectionTracks, idx) },
                )
            } else {
                when (activeTab) {
                    BottomTab.Home -> HomeTab(
                        signedIn = signedIn,
                        onPlayTrack = { list, idx -> playAt(list, idx) },
                        onOpenCard = { card ->
                            scope.launch {
                                localStatus = "Opening ${card.title}..."
                                val json = withContext(Dispatchers.IO) { ArkBridge.openCollection(card.id, card.isAlbum) }
                                runCatching {
                                    val obj = JSONObject(json)
                                    if (obj.has("error")) {
                                        localStatus = obj.getString("error")
                                    } else {
                                        collectionTracks = parseTracks(obj.getJSONArray("tracks"))
                                        openCollectionTitle = obj.optString("title", card.title)
                                        localStatus = null
                                    }
                                }.onFailure { localStatus = it.message }
                            }
                        },
                    )
                    BottomTab.Search -> SearchTab(onPlayTrack = { list, idx -> playAt(list, idx) })
                    BottomTab.Library -> LibraryTab(
                        signedIn = signedIn,
                        onSignInClick = { showLogin = true },
                        onOpenCard = { card ->
                            scope.launch {
                                localStatus = "Opening ${card.title}..."
                                val json = withContext(Dispatchers.IO) { ArkBridge.openCollection(card.id, card.isAlbum) }
                                runCatching {
                                    val obj = JSONObject(json)
                                    if (obj.has("error")) {
                                        localStatus = obj.getString("error")
                                    } else {
                                        collectionTracks = parseTracks(obj.getJSONArray("tracks"))
                                        openCollectionTitle = obj.optString("title", card.title)
                                        localStatus = null
                                    }
                                }.onFailure { localStatus = it.message }
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeTab(
    signedIn: Boolean,
    onPlayTrack: (List<TrackItem>, Int) -> Unit,
    onOpenCard: (CardItem) -> Unit,
) {
    var shelves by remember { mutableStateOf<List<HomeShelf>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(signedIn) {
        loading = true
        error = null
        val json = withContext(Dispatchers.IO) { ArkBridge.homeFeed() }
        runCatching {
            if (json.trimStart().startsWith("{")) {
                error = JSONObject(json).optString("error", json)
            } else {
                val arr = JSONArray(json)
                shelves = (0 until arr.length()).map { i ->
                    val o = arr.getJSONObject(i)
                    HomeShelf(
                        title = o.optString("title", ""),
                        tracks = parseTracks(o.optJSONArray("tracks") ?: JSONArray()),
                        cards = parseCards(o.optJSONArray("cards") ?: JSONArray()),
                    )
                }
            }
        }.onFailure { error = it.message }
        loading = false
    }

    when {
        loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = ArkAccent) }
        error != null -> Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) { Text(error!!, color = ArkTextDim) }
        else -> LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            items(shelves) { shelf ->
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(shelf.title, style = MaterialTheme.typography.titleMedium)
                    if (shelf.tracks.isNotEmpty()) {
                        shelf.tracks.take(8).forEachIndexed { idx, track ->
                            TrackRow(track = track, onClick = { onPlayTrack(shelf.tracks, idx) })
                        }
                    }
                    if (shelf.cards.isNotEmpty()) {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(shelf.cards) { card ->
                                CardTile(card = card, onClick = { onOpenCard(card) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchTab(onPlayTrack: (List<TrackItem>, Int) -> Unit) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var tracks by remember { mutableStateOf<List<TrackItem>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Search songs...") },
            )
            Button(
                colors = ButtonDefaults.buttonColors(containerColor = ArkAccent, contentColor = ArkText),
                onClick = {
                    val q = query.trim()
                    if (q.isNotEmpty()) {
                        status = "Searching..."
                        scope.launch {
                            val res = withContext(Dispatchers.IO) { ArkBridge.searchSongs(q) }
                            runCatching {
                                if (res.trimStart().startsWith("{")) {
                                    status = JSONObject(res).optString("error", res)
                                    tracks = emptyList()
                                } else {
                                    tracks = parseTracks(JSONArray(res))
                                    status = if (tracks.isEmpty()) "No results" else null
                                }
                            }.onFailure { status = it.message }
                        }
                    }
                },
            ) {
                Text("Search")
            }
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tracks.indices.toList()) { idx ->
                TrackRow(track = tracks[idx], onClick = { onPlayTrack(tracks, idx) })
            }
        }
    }
}

@Composable
private fun LibraryTab(
    signedIn: Boolean,
    onSignInClick: () -> Unit,
    onOpenCard: (CardItem) -> Unit,
) {
    if (!signedIn) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Sign in to view your library", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = onSignInClick,
                colors = ButtonDefaults.buttonColors(containerColor = ArkAccent, contentColor = ArkText),
            ) {
                Text("Sign in")
            }
        }
        return
    }

    var playlists by remember { mutableStateOf<List<CardItem>>(emptyList()) }
    var albums by remember { mutableStateOf<List<CardItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(signedIn) {
        loading = true
        val json = withContext(Dispatchers.IO) { ArkBridge.library() }
        runCatching {
            val obj = JSONObject(json)
            playlists = parseCards(obj.optJSONArray("playlists") ?: JSONArray())
            albums = parseCards(obj.optJSONArray("albums") ?: JSONArray())
        }
        loading = false
    }

    if (loading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = ArkAccent) }
    } else {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            if (playlists.isNotEmpty()) {
                item { Text("Playlists", style = MaterialTheme.typography.titleMedium) }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(playlists) { card -> CardTile(card = card, onClick = { onOpenCard(card) }) }
                    }
                }
            }
            if (albums.isNotEmpty()) {
                item { Text("Albums", style = MaterialTheme.typography.titleMedium) }
                item {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(albums) { card -> CardTile(card = card, onClick = { onOpenCard(card) }) }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionScreen(
    title: String,
    tracks: List<TrackItem>,
    onBack: () -> Unit,
    onPlayTrack: (Int) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(onClick = onBack) {
                Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = ArkText)
            }
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tracks.indices.toList()) { idx ->
                TrackRow(track = tracks[idx], onClick = { onPlayTrack(idx) })
            }
        }
    }
}

@Composable
private fun TrackRow(track: TrackItem, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AsyncImage(
            model = track.thumbnailUrl,
            contentDescription = track.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(ArkCard),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(track.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = listOfNotNull(
                track.artist.takeIf { it.isNotBlank() },
                track.durationSecs?.let { "%d:%02d".format(it / 60, it % 60) },
            ).joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun CardTile(card: CardItem, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .width(136.dp)
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AsyncImage(
            model = card.thumbnailUrl,
            contentDescription = card.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(136.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(ArkCard),
        )
        Text(card.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (card.subtitle.isNotBlank()) {
            Text(card.subtitle, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private fun parseTracks(arr: JSONArray): List<TrackItem> = (0 until arr.length()).map { i ->
    val o = arr.getJSONObject(i)
    TrackItem(
        id = o.getString("id"),
        title = o.getString("title"),
        artist = o.optString("artist", ""),
        durationSecs = if (o.isNull("duration_secs")) null else o.getInt("duration_secs"),
        thumbnailUrl = if (o.isNull("thumbnail_url")) null else o.optString("thumbnail_url").takeIf { it.isNotBlank() },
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
