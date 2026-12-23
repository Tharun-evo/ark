package dev.ark.proof

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.annotation.OptIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class TrackItem(
    val id: String,
    val title: String,
    val artist: String,
    val durationSecs: Int?,
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ArkBridge.init(filesDir.absolutePath)
        val initialSignedIn = AuthStore.loadCookie(this)?.let { cookie ->
            ArkBridge.setCookie(cookie)
            true
        } ?: false

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ArkProofRoot(initialSignedIn = initialSignedIn)
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun ArkProofRoot(initialSignedIn: Boolean) {
    val context = LocalContext.current
    var signedIn by remember { mutableStateOf(initialSignedIn) }
    var showLogin by remember { mutableStateOf(false) }

    val httpFactory = remember { DefaultHttpDataSource.Factory() }
    val player = remember {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(httpFactory))
            .build()
    }
    DisposableEffect(Unit) {
        onDispose { player.release() }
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

    ArkProofScreen(
        player = player,
        httpFactory = httpFactory,
        signedIn = signedIn,
        onSignInClick = { showLogin = true },
        onSignOutClick = {
            AuthStore.clear(context)
            ArkBridge.setCookie("")
            signedIn = false
        },
    )
}

@OptIn(UnstableApi::class)
@Composable
private fun ArkProofScreen(
    player: ExoPlayer,
    httpFactory: DefaultHttpDataSource.Factory,
    signedIn: Boolean,
    onSignInClick: () -> Unit,
    onSignOutClick: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var status by remember {
        mutableStateOf(
            if (signedIn) "Signed in. Search a song to play."
            else "Search a song (sign in if playback hits bot check).",
        )
    }
    var tracks by remember { mutableStateOf<List<TrackItem>>(emptyList()) }
    var nowPlaying by remember { mutableStateOf<TrackItem?>(null) }
    var isPlaying by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "Ark (Android Proof)",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            if (signedIn) {
                OutlinedButton(onClick = {
                    onSignOutClick()
                    status = "Signed out."
                }) {
                    Text("Sign out")
                }
            } else {
                Button(onClick = onSignInClick) {
                    Text("Sign in")
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("Search songs...") },
            )
            Button(
                onClick = {
                    val q = query.trim()
                    if (q.isNotEmpty()) {
                        status = "Searching..."
                        scope.launch {
                            val res = withContext(Dispatchers.IO) { ArkBridge.searchSongs(q) }
                            runCatching {
                                if (res.trimStart().startsWith("{")) {
                                    status = "Error: " + JSONObject(res).optString("error", res)
                                    tracks = emptyList()
                                } else {
                                    val arr = JSONArray(res)
                                    tracks = (0 until arr.length()).map { i ->
                                        val o = arr.getJSONObject(i)
                                        TrackItem(
                                            id = o.getString("id"),
                                            title = o.getString("title"),
                                            artist = o.optString("artist", ""),
                                            durationSecs = if (o.isNull("duration_secs")) null else o.getInt("duration_secs"),
                                        )
                                    }
                                    status = "Found ${tracks.size} songs"
                                }
                            }.onFailure { status = "Parse error: ${it.message}" }
                        }
                    }
                },
            ) {
                Text("Search")
            }
        }

        Text(text = status, style = MaterialTheme.typography.bodySmall)

        nowPlaying?.let { track ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(track.title, fontWeight = FontWeight.SemiBold)
                        Text(track.artist, style = MaterialTheme.typography.bodySmall)
                    }
                    Button(
                        onClick = {
                            if (player.isPlaying) {
                                player.pause()
                                isPlaying = false
                            } else {
                                player.play()
                                isPlaying = true
                            }
                        },
                    ) {
                        Text(if (isPlaying) "Pause" else "Play")
                    }
                }
            }
        }

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(tracks, key = { it.id }) { track ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            status = "Resolving stream for ${track.title}..."
                            scope.launch {
                                val res = withContext(Dispatchers.IO) { ArkBridge.resolveStream(track.id) }
                                runCatching {
                                    val obj = JSONObject(res)
                                    if (obj.has("error")) {
                                        status = "Stream error: ${obj.getString("error")}"
                                    } else {
                                        val url = obj.getString("url")
                                        val ua = obj.optString("user_agent", "")
                                        if (ua.isNotBlank()) {
                                            httpFactory.setUserAgent(ua)
                                        }
                                        player.setMediaItem(MediaItem.fromUri(url))
                                        player.prepare()
                                        player.play()
                                        nowPlaying = track
                                        isPlaying = true
                                        status = "Playing ${track.title}"
                                    }
                                }.onFailure { status = "Stream parse error: ${it.message}" }
                            }
                        }
                        .padding(vertical = 10.dp),
                ) {
                    Text(track.title, fontWeight = FontWeight.Medium)
                    val meta = listOfNotNull(
                        track.artist.takeIf { it.isNotBlank() },
                        track.durationSecs?.let { "%d:%02d".format(it / 60, it % 60) },
                    ).joinToString(" · ")
                    Text(meta, style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider()
            }
        }
    }
}
