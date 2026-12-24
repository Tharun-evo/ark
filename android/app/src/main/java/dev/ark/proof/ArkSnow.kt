package dev.ark.proof

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

internal fun isChristmasSeasonForDate(month: Int, day: Int): Boolean =
    (month == Calendar.DECEMBER && day >= 1) || (month == Calendar.JANUARY && day <= 6)

fun isChristmasSeason(cal: Calendar = Calendar.getInstance()): Boolean =
    isChristmasSeasonForDate(cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))

private fun millisUntilNextMidnight(): Long {
    val now = Calendar.getInstance()
    val next = (now.clone() as Calendar).apply {
        add(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 500)
    }
    return (next.timeInMillis - now.timeInMillis).coerceIn(1_000L, 24L * 60L * 60L * 1000L + 1_000L)
}

private data class Snowflake(
    val xFrac: Float,
    val yOffset: Float,
    val radiusDp: Float,
    val speedFracPerSec: Float,
    val driftDp: Float,
    val phase: Float,
    val alpha: Float,
)

@Composable
fun rememberSnowActive(): Boolean {
    val lifecycleOwner = LocalLifecycleOwner.current
    var active by remember { mutableStateOf(isChristmasSeason()) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START || event == Lifecycle.Event.ON_RESUME) {
                active = isChristmasSeason()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        while (true) {
            active = isChristmasSeason()
            delay(millisUntilNextMidnight())
        }
    }

    return active
}

@Composable
fun ChristmasSnowBackground(modifier: Modifier = Modifier) {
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

    val flakes = remember {
        val rng = Random(20261224)
        List(36) {
            Snowflake(
                xFrac = rng.nextFloat(),
                yOffset = rng.nextFloat(),
                radiusDp = 1.6f + rng.nextFloat() * 2.6f,
                speedFracPerSec = 0.035f + rng.nextFloat() * 0.055f,
                driftDp = 6f + rng.nextFloat() * 14f,
                phase = rng.nextFloat() * (2f * PI.toFloat()),
                alpha = 0.16f + rng.nextFloat() * 0.30f,
            )
        }
    }

    var timeSec by remember { mutableFloatStateOf(0f) }
    val shouldAnimate = isForeground && !isPowerSave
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

    Canvas(modifier = modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        for (f in flakes) {
            val yFrac = (f.yOffset + timeSec * f.speedFracPerSec) % 1.06f - 0.03f
            val y = yFrac * h
            val sway = sin(timeSec * 1.1f + f.phase) * f.driftDp.dp.toPx()
            val x = ((f.xFrac * w + sway) % w + w) % w
            val r = f.radiusDp.dp.toPx()
            drawCircle(
                color = Color.White.copy(alpha = f.alpha),
                radius = r,
                center = Offset(x, y),
            )
        }
    }
}

@Composable
fun MiniPlayerSnowCap(modifier: Modifier = Modifier) {
    val path = remember { Path() }
    Canvas(modifier = modifier) {
        val w = size.width
        if (w <= 0f) return@Canvas
        val baseY = 4.5.dp.toPx()
        val dip = 2.6.dp.toPx()
        val capH = baseY + dip + 1.5.dp.toPx()

        path.reset()
        path.moveTo(0f, 0f)
        path.lineTo(w, 0f)
        path.lineTo(w, baseY * 0.7f)

        // Gentle wavy snow drift along the top edge (Windows 11 taskbar snow style)
        val segments = 9
        val segW = w / segments
        for (i in segments downTo 1) {
            val xEnd = (i - 1) * segW
            val xMid = xEnd + segW * 0.5f
            val wave = if (i % 2 == 0) baseY + dip else baseY - dip * 0.35f
            val endY = if (i == 1) baseY * 0.7f else baseY + (if (i % 3 == 0) dip * 0.35f else -dip * 0.15f)
            path.quadraticTo(xMid, wave, xEnd, endY)
        }
        path.close()

        drawPath(
            path = path,
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.92f),
                    Color(0xFFEAF2FF).copy(alpha = 0.58f),
                    Color.Transparent,
                ),
                startY = 0f,
                endY = capH,
            ),
        )
    }
}
