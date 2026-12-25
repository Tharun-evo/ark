package dev.ark.proof

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class GhostSticker(
    val id: String,
    val label: String,
    val bgTop: Color,
    val bgBottom: Color,
    val bodyColor: Color,
    val accentColor: Color,
)

val ARK_GHOST_STICKERS = listOf(
    GhostSticker("classic", "Classic", Color(0xFF4B2B8E), Color(0xFF21143D), Color(0xFFF3EEFF), Color(0xFFCBBEFF)),
    GhostSticker("santa", "Santa", Color(0xFF8C1D2F), Color(0xFF31111C), Color(0xFFFFF8F8), Color(0xFFE53935)),
    GhostSticker("headphones", "DJ", Color(0xFF1F4E78), Color(0xFF112238), Color(0xFFEBF5FF), Color(0xFF64B5F6)),
    GhostSticker("frost", "Frost", Color(0xFF195E73), Color(0xFF0E2938), Color(0xFFE6FAFF), Color(0xFF80DEEA)),
    GhostSticker("neon", "Neon", Color(0xFF5D1D7A), Color(0xFF1B0E2E), Color(0xFFF7E8FF), Color(0xFFFF4081)),
    GhostSticker("gold", "Starlight", Color(0xFF6E4E12), Color(0xFF261C0B), Color(0xFFFFF7E0), Color(0xFFFFD54F)),
)

object ProfilePrefs {
    private const val PREFS_NAME = "ark_prefs"
    private const val KEY_GIFT_OPENED = "christmas_gift_opened"
    private const val KEY_STICKER_ID = "profile_sticker_id"

    private val _giftOpened = MutableStateFlow(false)
    val giftOpened: StateFlow<Boolean> = _giftOpened.asStateFlow()

    private val _stickerId = MutableStateFlow<String?>(null)
    val stickerId: StateFlow<String?> = _stickerId.asStateFlow()

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        _giftOpened.value = prefs.getBoolean(KEY_GIFT_OPENED, false)
        _stickerId.value = prefs.getString(KEY_STICKER_ID, null)
    }

    fun openGift(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_GIFT_OPENED, true)
            .apply()
        _giftOpened.value = true
    }

    fun selectSticker(context: Context, id: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_STICKER_ID, id)
            .apply()
        _stickerId.value = id
    }
}

@Composable
fun GhostStickerAvatar(
    sticker: GhostSticker?,
    modifier: Modifier = Modifier,
) {
    if (sticker == null) {
        Box(
            modifier = modifier
                .clip(CircleShape)
                .background(ArkSurfaceHigh)
                .border(1.dp, ArkOutlineVariant, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.ark_logo),
                contentDescription = "Profile picture",
                modifier = Modifier.fillMaxSize(0.64f),
            )
        }
        return
    }

    Canvas(
        modifier = modifier
            .clip(CircleShape)
            .border(1.5.dp, sticker.accentColor.copy(alpha = 0.7f), CircleShape),
    ) {
        val w = size.width
        val h = size.height
        drawRect(
            brush = Brush.verticalGradient(listOf(sticker.bgTop, sticker.bgBottom)),
        )

        // Ghost body path
        val cx = w * 0.5f
        val topY = h * 0.24f
        val botY = h * 0.80f
        val halfW = w * 0.27f
        val body = Path().apply {
            moveTo(cx - halfW, h * 0.52f)
            cubicTo(cx - halfW, topY, cx + halfW, topY, cx + halfW, h * 0.52f)
            lineTo(cx + halfW, botY)
            quadraticTo(cx + halfW * 0.65f, botY - h * 0.07f, cx + halfW * 0.30f, botY)
            quadraticTo(cx, botY + h * 0.06f, cx - halfW * 0.30f, botY)
            quadraticTo(cx - halfW * 0.65f, botY - h * 0.07f, cx - halfW, botY)
            close()
        }
        drawPath(body, color = sticker.bodyColor)

        // Eyes
        val eyeY = h * 0.49f
        val eyeR = w * 0.038f
        if (sticker.id == "neon") {
            drawRoundRect(
                color = sticker.accentColor,
                topLeft = Offset(cx - w * 0.16f, eyeY - h * 0.045f),
                size = Size(w * 0.13f, h * 0.08f),
                cornerRadius = CornerRadius(w * 0.03f, w * 0.03f),
            )
            drawRoundRect(
                color = sticker.accentColor,
                topLeft = Offset(cx + w * 0.03f, eyeY - h * 0.045f),
                size = Size(w * 0.13f, h * 0.08f),
                cornerRadius = CornerRadius(w * 0.03f, w * 0.03f),
            )
            drawLine(
                color = sticker.accentColor,
                start = Offset(cx - w * 0.03f, eyeY),
                end = Offset(cx + w * 0.03f, eyeY),
                strokeWidth = w * 0.025f,
            )
        } else {
            drawCircle(color = Color(0xFF1A1624), radius = eyeR, center = Offset(cx - w * 0.09f, eyeY))
            drawCircle(color = Color(0xFF1A1624), radius = eyeR, center = Offset(cx + w * 0.09f, eyeY))
        }

        // Sticker-specific accessories
        when (sticker.id) {
            "santa" -> {
                val hat = Path().apply {
                    moveTo(cx - halfW * 0.9f, h * 0.34f)
                    lineTo(cx + w * 0.06f, h * 0.11f)
                    lineTo(cx + halfW * 0.95f, h * 0.34f)
                    close()
                }
                drawPath(hat, color = sticker.accentColor)
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(cx - halfW, h * 0.30f),
                    size = Size(halfW * 2f, h * 0.08f),
                    cornerRadius = CornerRadius(h * 0.04f, h * 0.04f),
                )
                drawCircle(color = Color.White, radius = w * 0.06f, center = Offset(cx + w * 0.08f, h * 0.12f))
            }
            "headphones" -> {
                drawArc(
                    color = sticker.accentColor,
                    startAngle = 190f,
                    sweepAngle = 160f,
                    useCenter = false,
                    topLeft = Offset(cx - halfW * 1.15f, h * 0.18f),
                    size = Size(halfW * 2.3f, h * 0.50f),
                    style = Stroke(width = w * 0.065f, cap = StrokeCap.Round),
                )
                drawRoundRect(
                    color = sticker.accentColor,
                    topLeft = Offset(cx - halfW * 1.25f, h * 0.40f),
                    size = Size(w * 0.09f, h * 0.18f),
                    cornerRadius = CornerRadius(w * 0.04f, w * 0.04f),
                )
                drawRoundRect(
                    color = sticker.accentColor,
                    topLeft = Offset(cx + halfW * 1.25f - w * 0.09f, h * 0.40f),
                    size = Size(w * 0.09f, h * 0.18f),
                    cornerRadius = CornerRadius(w * 0.04f, w * 0.04f),
                )
            }
            "frost" -> {
                val fx = cx + w * 0.18f
                val fy = h * 0.25f
                val r = w * 0.08f
                for (a in 0 until 3) {
                    val rad = Math.toRadians(a * 60.0)
                    val dx = (Math.cos(rad) * r).toFloat()
                    val dy = (Math.sin(rad) * r).toFloat()
                    drawLine(sticker.accentColor, Offset(fx - dx, fy - dy), Offset(fx + dx, fy + dy), strokeWidth = w * 0.025f)
                }
            }
            "gold" -> {
                val sx = cx + w * 0.20f
                val sy = h * 0.24f
                val r = w * 0.08f
                drawLine(sticker.accentColor, Offset(sx, sy - r), Offset(sx, sy + r), strokeWidth = w * 0.03f, cap = StrokeCap.Round)
                drawLine(sticker.accentColor, Offset(sx - r, sy), Offset(sx + r, sy), strokeWidth = w * 0.03f, cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
fun ProfileTab(
    bottomPadding: Dp,
    onPlayTopTracks: (List<TrackItem>, Int) -> Unit,
) {
    val context = LocalContext.current
    val accent = LocalArkAccent.current
    val stats by ListeningStatsStore.stats.collectAsState()
    val giftOpened by ProfilePrefs.giftOpened.collectAsState()
    val stickerId by ProfilePrefs.stickerId.collectAsState()
    val activeSticker = remember(stickerId) { ARK_GHOST_STICKERS.find { it.id == stickerId } }
    var showGiftDialog by remember { mutableStateOf(false) }
    val showGiftBox = remember { isChristmasGiftSeason() } && !giftOpened

    val totalMinutes = (stats.totalMs / 60_000L).toInt()
    val hoursText = if (totalMinutes >= 60) {
        "%.1f hrs".format(stats.totalMs / 3_600_000.0)
    } else {
        "$totalMinutes min"
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item {
            Surface(
                color = ArkSurfaceLow.copy(alpha = 0.72f),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, ArkOutlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    GhostStickerAvatar(
                        sticker = activeSticker,
                        modifier = Modifier.size(68.dp),
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Your Profile", style = MaterialTheme.typography.titleLarge)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(Icons.Rounded.Schedule, contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                            Text(
                                text = "$hoursText listened",
                                style = MaterialTheme.typography.bodyMedium,
                                color = accent,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                }
            }
        }

        if (showGiftBox) {
            item {
                Surface(
                    color = Color(0x33E53935),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, Color(0x88FF8A80)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            ProfilePrefs.openGift(context)
                            showGiftDialog = true
                        },
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(
                            Icons.Rounded.CardGiftcard,
                            contentDescription = "Christmas gift",
                            tint = Color(0xFFFFD54F),
                            modifier = Modifier.size(34.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Christmas gift", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "Tap once to unlock original Ark ghost stickers for your profile picture",
                                style = MaterialTheme.typography.bodySmall,
                                color = ArkTextDim,
                            )
                        }
                    }
                }
            }
        }

        if (giftOpened) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Ghost Stickers", style = MaterialTheme.typography.titleLarge)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(ARK_GHOST_STICKERS) { sticker ->
                            val selected = sticker.id == stickerId
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .clickable { ProfilePrefs.selectSticker(context, sticker.id) }
                                    .padding(4.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(60.dp)
                                        .then(
                                            if (selected) Modifier.border(2.dp, accent, CircleShape)
                                            else Modifier,
                                        )
                                        .padding(if (selected) 3.dp else 0.dp),
                                ) {
                                    GhostStickerAvatar(sticker = sticker, modifier = Modifier.fillMaxSize())
                                }
                                Text(
                                    text = sticker.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (selected) accent else ArkTextDim,
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Text("Top 5 most played", style = MaterialTheme.typography.titleLarge)
        }

        if (stats.topSongs.isEmpty()) {
            item {
                Text(
                    text = "Play songs to build your listening hours and Top 5 list.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = ArkTextDim,
                )
            }
        } else {
            val topTracks = stats.topSongs.map {
                TrackItem(
                    id = it.id,
                    title = it.title,
                    artist = it.artist,
                    durationSecs = null,
                    thumbnailUrl = it.thumbnailUrl,
                    hiResThumbnailUrl = it.hiResThumbnailUrl,
                )
            }
            itemsIndexed(stats.topSongs) { idx, song ->
                val mins = (song.playedMs / 60_000L).toInt().coerceAtLeast(1)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onPlayTopTracks(topTracks, idx) }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "${idx + 1}",
                        style = MaterialTheme.typography.titleMedium,
                        color = accent,
                        modifier = Modifier.width(20.dp),
                    )
                    TrackCoverImage(
                        track = topTracks[idx],
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(ArkSurfaceHigh),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(song.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            text = "${song.artist} · ${song.playCount} plays · $mins min",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    if (showGiftDialog) {
        AlertDialog(
            onDismissRequest = { showGiftDialog = false },
            containerColor = ArkSurfaceHigh,
            title = { Text("Christmas Gift Unlocked!", color = ArkText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "You unlocked 6 original Ark ghost stickers. Tap one to set it as your profile picture:",
                        style = MaterialTheme.typography.bodySmall,
                        color = ArkTextDim,
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        ARK_GHOST_STICKERS.take(3).forEach { s ->
                            GhostStickerAvatar(
                                sticker = s,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clickable {
                                        ProfilePrefs.selectSticker(context, s.id)
                                        showGiftDialog = false
                                    },
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        ARK_GHOST_STICKERS.drop(3).forEach { s ->
                            GhostStickerAvatar(
                                sticker = s,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clickable {
                                        ProfilePrefs.selectSticker(context, s.id)
                                        showGiftDialog = false
                                    },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showGiftDialog = false }) {
                    Text("Done", color = accent)
                }
            },
        )
    }
}
