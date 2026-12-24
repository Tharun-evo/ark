package dev.ark.proof

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

internal fun isChristmasSeasonForDate(month: Int, day: Int): Boolean =
    (month == Calendar.DECEMBER && day >= 1) || (month == Calendar.JANUARY && day <= 6)

fun isChristmasSeason(cal: Calendar = Calendar.getInstance()): Boolean =
    isChristmasSeasonForDate(cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))

internal fun isChristmasGiftSeasonForDate(month: Int, day: Int): Boolean =
    (month == Calendar.DECEMBER && day >= 25) || (month == Calendar.JANUARY && day <= 6)

fun isChristmasGiftSeason(cal: Calendar = Calendar.getInstance()): Boolean =
    isChristmasGiftSeasonForDate(cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH))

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
    val sizeDp: Float,
    val speedFracPerSec: Float,
    val driftDp: Float,
    val phase: Float,
    val alpha: Float,
    val rotOffsetDeg: Float,
    val rotSpeedDeg: Float,
    val designIndex: Int, // -1 = soft far dot, 0..3 = crystal bitmap
)

private fun createSnowflakeBitmaps(): List<ImageBitmap> {
    val px = 64
    val c = px / 2f
    val maxR = px * 0.44f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = android.graphics.Color.WHITE
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    fun drawArm(canvas: AndroidCanvas, design: Int) {
        paint.strokeWidth = 2.4f
        canvas.drawLine(0f, 0f, 0f, -maxR, paint)
        when (design) {
            0 -> {
                // Classic 2-branch dendritic crystal
                paint.strokeWidth = 1.9f
                for (frac in floatArrayOf(0.45f, 0.72f)) {
                    val y = -maxR * frac
                    val b = maxR * (if (frac < 0.6f) 0.24f else 0.17f)
                    canvas.drawLine(0f, y, -b * 0.75f, y - b * 0.65f, paint)
                    canvas.drawLine(0f, y, b * 0.75f, y - b * 0.65f, paint)
                }
            }
            1 -> {
                // Fern-like 3-branch crystal
                paint.strokeWidth = 1.7f
                for (frac in floatArrayOf(0.35f, 0.58f, 0.80f)) {
                    val y = -maxR * frac
                    val b = maxR * (0.28f - frac * 0.16f)
                    canvas.drawLine(0f, y, -b * 0.78f, y - b * 0.62f, paint)
                    canvas.drawLine(0f, y, b * 0.78f, y - b * 0.62f, paint)
                }
            }
            2 -> {
                // Star-plate with inner hexagon and cross tips
                paint.strokeWidth = 1.8f
                val hexR = maxR * 0.34f
                canvas.drawLine(0f, -hexR, hexR * 0.866f, -hexR * 0.5f, paint)
                val tipY = -maxR * 0.76f
                val b = maxR * 0.16f
                canvas.drawLine(-b, tipY, b, tipY, paint)
            }
            else -> {
                // Delicate needle crystal with inner ring & V-fork
                paint.strokeWidth = 1.8f
                val ringR = maxR * 0.26f
                canvas.drawLine(0f, -ringR, ringR * 0.866f, -ringR * 0.5f, paint)
                val y1 = -maxR * 0.68f
                val b1 = maxR * 0.20f
                canvas.drawLine(0f, y1, -b1 * 0.7f, y1 - b1 * 0.7f, paint)
                canvas.drawLine(0f, y1, b1 * 0.7f, y1 - b1 * 0.7f, paint)
            }
        }
    }

    return (0..3).map { design ->
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bmp)
        canvas.translate(c, c)
        for (arm in 0 until 6) {
            canvas.save()
            canvas.rotate(arm * 60f)
            drawArm(canvas, design)
            canvas.restore()
        }
        bmp.asImageBitmap()
    }
}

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
    var animatorEnabled by remember {
        mutableStateOf(
            runCatching {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
            }.getOrDefault(true),
        )
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    isForeground = true
                    animatorEnabled = runCatching {
                        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
                    }.getOrDefault(true)
                }
                Lifecycle.Event.ON_STOP -> isForeground = false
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

    val bitmaps = remember { createSnowflakeBitmaps() }
    val flakes = remember {
        val rng = Random(20261224)
        val crystals = List(22) {
            val size = 8f + rng.nextFloat() * 14f // 8..22 dp
            val depth = (size - 8f) / 14f
            Snowflake(
                xFrac = rng.nextFloat(),
                yOffset = rng.nextFloat(),
                sizeDp = size,
                speedFracPerSec = 0.025f + depth * 0.040f + rng.nextFloat() * 0.015f,
                driftDp = 6f + rng.nextFloat() * 14f,
                phase = rng.nextFloat() * (2f * PI.toFloat()),
                alpha = 0.14f + depth * 0.18f + rng.nextFloat() * 0.05f,
                rotOffsetDeg = rng.nextFloat() * 360f,
                rotSpeedDeg = (if (rng.nextBoolean()) 1f else -1f) * (6f + rng.nextFloat() * 12f),
                designIndex = rng.nextInt(4),
            )
        }
        val farDots = List(14) {
            Snowflake(
                xFrac = rng.nextFloat(),
                yOffset = rng.nextFloat(),
                sizeDp = 2.0f + rng.nextFloat() * 1.8f,
                speedFracPerSec = 0.018f + rng.nextFloat() * 0.020f,
                driftDp = 4f + rng.nextFloat() * 8f,
                phase = rng.nextFloat() * (2f * PI.toFloat()),
                alpha = 0.12f + rng.nextFloat() * 0.14f,
                rotOffsetDeg = 0f,
                rotSpeedDeg = 0f,
                designIndex = -1,
            )
        }
        farDots + crystals
    }

    var timeSec by remember { mutableFloatStateOf(0f) }
    val shouldAnimate = isForeground && !isPowerSave && animatorEnabled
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
            val yFrac = (f.yOffset + timeSec * f.speedFracPerSec) % 1.08f - 0.04f
            val y = yFrac * h
            val sway = sin(timeSec * 0.9f + f.phase) * f.driftDp.dp.toPx()
            val x = ((f.xFrac * w + sway) % w + w) % w
            if (f.designIndex < 0) {
                drawCircle(
                    color = Color.White.copy(alpha = f.alpha),
                    radius = f.sizeDp.dp.toPx(),
                    center = Offset(x, y),
                )
            } else {
                val bmp = bitmaps[f.designIndex]
                val szPx = f.sizeDp.dp.toPx().roundToInt().coerceAtLeast(1)
                val half = szPx / 2
                val angle = f.rotOffsetDeg + timeSec * f.rotSpeedDeg
                rotate(degrees = angle, pivot = Offset(x, y)) {
                    drawImage(
                        image = bmp,
                        dstOffset = IntOffset(x.roundToInt() - half, y.roundToInt() - half),
                        dstSize = IntSize(szPx, szPx),
                        alpha = f.alpha,
                    )
                }
            }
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
