package dev.ark.proof

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import coil.compose.AsyncImage
import kotlin.random.Random

private val MiniDockBg = Color(0xF0343140) // --ark-dock-bg: rgba(52, 49, 64, 0.94)

@Composable
fun TrackCoverImage(
    track: TrackItem,
    preferHiRes: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val candidates = remember(track.id, track.thumbnailUrl, track.hiResThumbnailUrl, preferHiRes) {
        buildList {
            if (preferHiRes && !track.hiResThumbnailUrl.isNullOrBlank()) add(track.hiResThumbnailUrl)
            if (!track.thumbnailUrl.isNullOrBlank()) add(track.thumbnailUrl)
            if (track.id.isNotBlank()) {
                add("https://i.ytimg.com/vi/${track.id}/hqdefault.jpg")
                add("https://i.ytimg.com/vi/${track.id}/mqdefault.jpg")
            }
        }.distinct()
    }
    var attempt by remember(candidates) { mutableIntStateOf(0) }
    AsyncImage(
        model = candidates.getOrNull(attempt),
        contentDescription = track.title,
        contentScale = ContentScale.Crop,
        onError = {
            if (attempt + 1 < candidates.size) attempt++
        },
        modifier = modifier,
    )
}

private data class RainDrop(
    val xFrac: Float,
    val yOffset: Float,
    val speedPerSec: Float,
    val lenFrac: Float,
    val alpha: Float,
)

@Composable
fun RainPlayPauseButton(
    isPlaying: Boolean,
    accent: Color,
    onClick: () -> Unit,
    iconSize: Dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var isForeground by remember { mutableStateOf(true) }
    var isPowerSave by remember {
        mutableStateOf(
            (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true,
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> isForeground = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> isForeground = false
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(context) {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                isPowerSave = pm?.isPowerSaveMode == true
            }
        }
        val filter = IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    val drops = remember {
        val rng = Random(20261225)
        List(14) {
            RainDrop(
                xFrac = rng.nextFloat(),
                yOffset = rng.nextFloat(),
                speedPerSec = 0.85f + rng.nextFloat() * 0.95f,
                lenFrac = 0.14f + rng.nextFloat() * 0.12f,
                alpha = 0.25f + rng.nextFloat() * 0.35f,
            )
        }
    }

    var timeSec by remember { mutableFloatStateOf(0f) }
    val shouldAnimate = isPlaying && isForeground && !isPowerSave
    LaunchedEffect(shouldAnimate) {
        if (!shouldAnimate) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos != 0L) {
                    val dt = (nanos - lastNanos) / 1_000_000_000f
                    if (dt in 0f..0.25f) {
                        timeSec += dt
                    }
                }
                lastNanos = nanos
            }
        }
    }

    val tintBg = lerp(Color(0xFF1D1A26), accent, 0.38f).copy(alpha = 0.72f)
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(tintBg)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas

            // Soft top highlight
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.White.copy(alpha = 0.30f), Color.Transparent),
                    startY = 0f,
                    endY = h * 0.45f,
                ),
            )

            // Angled pouring rain streaks + bottom splashes
            val strokePx = 1.3.dp.toPx()
            val slantFrac = 0.18f
            for (d in drops) {
                val p = (d.yOffset + timeSec * d.speedPerSec) % 1f
                val yEnd = p * (h * 1.08f)
                val len = h * d.lenFrac
                val yStart = yEnd - len
                val xEnd = d.xFrac * w - p * w * slantFrac * 0.35f
                val xStart = xEnd + len * slantFrac
                drawLine(
                    color = Color.White.copy(alpha = d.alpha),
                    start = Offset(xStart, yStart),
                    end = Offset(xEnd, yEnd),
                    strokeWidth = strokePx,
                    cap = StrokeCap.Round,
                )
                if (p > 0.84f) {
                    val sp = (p - 0.84f) / 0.16f
                    val splashY = h * 0.91f
                    val spread = 3.5.dp.toPx() * sp
                    val sAlpha = d.alpha * (1f - sp)
                    drawCircle(
                        color = Color.White.copy(alpha = sAlpha),
                        radius = 1.1.dp.toPx(),
                        center = Offset(xEnd - spread, splashY - sp * 2.dp.toPx()),
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = sAlpha),
                        radius = 1.1.dp.toPx(),
                        center = Offset(xEnd + spread, splashY - sp * 2.dp.toPx()),
                    )
                }
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)), CircleShape),
        )
        Icon(
            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (isPlaying) "Pause" else "Play",
            tint = Color.White,
            modifier = Modifier.size(iconSize),
        )
    }
}

@Composable
fun MiniPlayerBar(
    track: TrackItem,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onOpenFull: () -> Unit,
) {
    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    val accent = LocalArkAccent.current

    FrostedGlassBox(
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clickable(onClick = onOpenFull),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TrackCoverImage(
                    track = track,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(ArkSurface),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = ArkText)
                }
                Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    RainPlayPauseButton(
                        isPlaying = isPlaying,
                        accent = accent,
                        onClick = onTogglePlay,
                        iconSize = 24.dp,
                        modifier = Modifier.size(44.dp),
                    )
                }
                IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = ArkText)
                }
            }
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(3.dp),
                color = accent,
                trackColor = ArkSurfaceHighest,
            )
        }
        if (rememberSnowActive()) {
            MiniPlayerSnowCap(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(10.dp),
            )
        }
    }
}

@Composable
fun FullPlayerScreen(
    track: TrackItem,
    sourceTitle: String,
    isPlaying: Boolean,
    isLiked: Boolean,
    positionMs: Long,
    durationMs: Long,
    shuffleEnabled: Boolean,
    repeatMode: Int,
    onClose: () -> Unit,
    onToggleLike: () -> Unit,
    onOpenQueue: () -> Unit,
    onOpenLyrics: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
) {
    val accent = LocalArkAccent.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Minimize player", tint = ArkText)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                Text("PLAYING FROM MIX", style = MaterialTheme.typography.labelMedium, color = ArkTextDim, letterSpacing = 0.8.sp)
                Text(
                    text = sourceTitle,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.size(48.dp))
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            TrackCoverImage(
                track = track,
                preferHiRes = true,
                modifier = Modifier
                    .widthIn(max = 320.dp)
                    .fillMaxWidth(0.9f)
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .border(1.dp, ArkOutlineVariant.copy(alpha = 0.4f), RoundedCornerShape(20.dp))
                    .background(ArkSurface),
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.headlineSmall,
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = track.artist,
                        style = MaterialTheme.typography.bodyMedium,
                        color = ArkTextDim,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onToggleLike, modifier = Modifier.size(48.dp)) {
                    Icon(
                        imageVector = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                        contentDescription = if (isLiked) "Unlike" else "Like",
                        tint = if (isLiked) accent else ArkTextDim,
                    )
                }
            }

            Column {
                val totalMs = durationMs.coerceAtLeast(1L)
                var draggingPos by remember(track.id) { mutableStateOf<Float?>(null) }
                val sliderVal = draggingPos ?: (positionMs.coerceIn(0L, totalMs).toFloat() / totalMs.toFloat())
                Slider(
                    value = sliderVal,
                    onValueChange = { draggingPos = it },
                    onValueChangeFinished = {
                        draggingPos?.let { onSeek((it * totalMs).toLong()) }
                        draggingPos = null
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = accent,
                        activeTrackColor = accent,
                        inactiveTrackColor = ArkSurfaceHighest,
                    ),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(formatMs(positionMs), style = MaterialTheme.typography.bodySmall)
                    Text(formatMs(durationMs), style = MaterialTheme.typography.bodySmall)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onToggleShuffle, modifier = Modifier.size(48.dp)) {
                    Icon(
                        Icons.Rounded.Shuffle,
                        contentDescription = "Shuffle",
                        tint = if (shuffleEnabled) accent else ArkTextDim,
                    )
                }
                IconButton(onClick = onPrevious, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.SkipPrevious, contentDescription = "Previous", tint = ArkText, modifier = Modifier.size(32.dp))
                }
                RainPlayPauseButton(
                    isPlaying = isPlaying,
                    accent = accent,
                    onClick = onTogglePlay,
                    iconSize = 32.dp,
                    modifier = Modifier.size(64.dp),
                )
                IconButton(onClick = onNext, modifier = Modifier.size(48.dp)) {
                    Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = ArkText, modifier = Modifier.size(32.dp))
                }
                IconButton(onClick = onCycleRepeat, modifier = Modifier.size(48.dp)) {
                    val icon = if (repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat
                    val tint = if (repeatMode == Player.REPEAT_MODE_OFF) ArkTextDim else accent
                    Icon(icon, contentDescription = "Repeat", tint = tint)
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    color = ArkSurfaceHigh,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, ArkOutlineVariant),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clickable(onClick = onOpenQueue),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null, tint = ArkText, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Queue", style = MaterialTheme.typography.labelLarge)
                    }
                }
                Surface(
                    color = ArkSurfaceHigh,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, ArkOutlineVariant),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .clickable(onClick = onOpenLyrics),
                ) {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Lyrics, contentDescription = null, tint = ArkText, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Lyrics", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Composable
fun LyricsScreen(
    track: TrackItem,
    lyricsState: LyricsState,
    isPlaying: Boolean,
    positionMs: Long,
    durationMs: Long,
    onBack: () -> Unit,
    onSeek: (Long) -> Unit,
    onTogglePlay: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    val accent = LocalArkAccent.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Back", tint = ArkText)
            }
            Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(track.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.size(48.dp))
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
            when {
                lyricsState.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = accent)
                }
                lyricsState.lines.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No lyrics available", style = MaterialTheme.typography.bodyLarge, color = ArkTextDim)
                }
                else -> {
                    val activeIndex = remember(lyricsState.lines, positionMs) {
                        if (!lyricsState.synced) -1
                        else lyricsState.lines.indexOfLast { it.startMs <= positionMs }
                    }
                    val listState = rememberLazyListState()
                    LaunchedEffect(activeIndex) {
                        if (activeIndex >= 0) {
                            listState.animateScrollToItem((activeIndex - 2).coerceAtLeast(0))
                        }
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        contentPadding = PaddingValues(vertical = 16.dp),
                    ) {
                        itemsIndexed(lyricsState.lines) { idx, line ->
                            val active = idx == activeIndex
                            val display = if (line.instrumental && line.text.isBlank()) "• • •" else line.text
                            Surface(
                                color = if (active) ArkSurfaceHigh else Color.Transparent,
                                shape = RoundedCornerShape(14.dp),
                                border = if (active) BorderStroke(1.dp, ArkOutlineVariant.copy(alpha = 0.5f)) else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = lyricsState.synced && line.startMs >= 0) {
                                        onSeek(line.startMs.toLong())
                                    },
                            ) {
                                Text(
                                    text = display,
                                    fontFamily = ArkFontFamily,
                                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = if (active) 19.sp else 16.sp,
                                    lineHeight = 25.sp,
                                    color = if (active) ArkText else ArkTextDim.copy(alpha = 0.7f),
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        MiniPlayerBar(
            track = track,
            isPlaying = isPlaying,
            positionMs = positionMs,
            durationMs = durationMs,
            onTogglePlay = onTogglePlay,
            onPrevious = onPrevious,
            onNext = onNext,
            onOpenFull = onBack,
        )
    }
}

@Composable
fun QueueScreen(
    queue: List<TrackItem>,
    queueIndex: Int,
    onBack: () -> Unit,
    onClear: () -> Unit,
    onShuffle: () -> Unit,
    onSelectIndex: (Int) -> Unit,
) {
    val current = queue.getOrNull(queueIndex)
    val accent = LocalArkAccent.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Transparent)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "Close", tint = ArkText)
            }
            Text("Queue", style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onClear, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Clear", color = accent, style = MaterialTheme.typography.labelLarge)
            }
        }

        if (current != null) {
            Text("Now playing", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(vertical = 8.dp))
            Surface(
                color = ArkSurfaceHigh,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AsyncImage(
                        model = current.thumbnailUrl,
                        contentDescription = current.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(ArkSurface),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(current.title, style = MaterialTheme.typography.titleMedium, color = accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(current.artist, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        Spacer(Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Up next", style = MaterialTheme.typography.titleLarge)
            Surface(
                color = ArkSurfaceHigh,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, ArkOutlineVariant),
                modifier = Modifier
                    .height(40.dp)
                    .clickable(onClick = onShuffle),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Shuffle, contentDescription = null, tint = ArkText, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Shuffle", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        Spacer(Modifier.height(8.dp))

        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            itemsIndexed(queue) { idx, item ->
                if (idx == queueIndex) return@itemsIndexed
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onSelectIndex(idx) }
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(Icons.Rounded.DragHandle, contentDescription = null, tint = ArkTextDim)
                    AsyncImage(
                        model = item.thumbnailUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(ArkSurfaceHigh),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(item.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val meta = listOfNotNull(
                            item.artist.takeIf { it.isNotBlank() },
                            item.durationSecs?.let { "%d:%02d".format(it / 60, it % 60) },
                        ).joinToString(" · ")
                        Text(meta, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val totalSecs = (ms / 1000L).coerceAtLeast(0L)
    return "%d:%02d".format(totalSecs / 60L, totalSecs % 60L)
}
