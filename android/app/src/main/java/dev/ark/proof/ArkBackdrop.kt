package dev.ark.proof

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

val LocalArkAccent = compositionLocalOf { ArkPrimary }
val LocalBackdropLayer = compositionLocalOf<GraphicsLayer?> { null }
val LocalBackdropOrigin = compositionLocalOf { Offset.Zero }

private const val ART_SIZE = 64
private const val TINT = 0.45f
private const val TINT_LUMA = 110.0f
private const val VIVID_SCORE = 0.05f
private const val VIVID_SHARE = 0.015f
private const val HUE_BINS = 12
private const val ACCENT_LUMA = 90.0f
private const val GREYSCALE = 0.05f
private const val READABLE_KNEE = 0.2f
private const val READABLE_CAP = 0.3f

data class ArkArt(
    val bitmap: Bitmap,
    val accent: Color,
    val brightness: Float,
    val gradientColors: List<Color>,
)

@Stable
class ArkBackdropState(
    val currentArt: ArkArt?,
    val previousArt: ArkArt?,
    val blend: Float,
    val timeSeconds: Float,
    val accentColor: Color,
)

@Composable
fun rememberArkBackdropState(coverUrl: String?): ArkBackdropState {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var currentArt by remember { mutableStateOf<ArkArt?>(null) }
    var previousArt by remember { mutableStateOf<ArkArt?>(null) }
    val blendAnim = remember { Animatable(1f) }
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
        onDispose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    LaunchedEffect(coverUrl) {
        if (coverUrl.isNullOrBlank()) {
            previousArt = currentArt
            currentArt = null
            blendAnim.snapTo(0f)
            blendAnim.animateTo(1f, tween(durationMillis = 1000, easing = LinearEasing))
            previousArt = null
            return@LaunchedEffect
        }
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val request = ImageRequest.Builder(context)
                    .data(coverUrl)
                    .allowHardware(false)
                    .size(256, 256)
                    .build()
                val result = context.imageLoader.execute(request)
                val bmp = (result as? SuccessResult)?.drawable?.let { (it as? BitmapDrawable)?.bitmap }
                if (bmp != null) {
                    withContext(Dispatchers.Default) { processCoverBitmap(bmp) }
                } else {
                    null
                }
            }.getOrNull()
        }
        if (loaded != null) {
            previousArt = currentArt
            currentArt = loaded
            blendAnim.snapTo(0f)
            blendAnim.animateTo(1f, tween(durationMillis = 1000, easing = LinearEasing))
        }
    }

    var timeSeconds by remember { mutableFloatStateOf(0f) }
    val shouldAnimate = isForeground && !isPowerSave && currentArt != null
    LaunchedEffect(shouldAnimate) {
        if (!shouldAnimate) return@LaunchedEffect
        var lastNanos = 0L
        while (true) {
            withFrameNanos { nanos ->
                if (lastNanos != 0L) {
                    val dt = (nanos - lastNanos) / 1_000_000_000f
                    if (dt in 0f..0.25f) {
                        timeSeconds += dt
                    }
                }
                lastNanos = nanos
            }
        }
    }

    val targetAccent = currentArt?.accent ?: ArkPrimary
    val animatedAccent by animateColorAsState(
        targetValue = targetAccent,
        animationSpec = tween(durationMillis = 1000),
        label = "arkAccent",
    )

    return ArkBackdropState(
        currentArt = currentArt,
        previousArt = previousArt,
        blend = blendAnim.value,
        timeSeconds = timeSeconds,
        accentColor = animatedAccent,
    )
}

@Composable
fun ArkBackdropBackground(
    state: ArkBackdropState,
    isPlayerOverlay: Boolean,
    modifier: Modifier = Modifier,
) {
    val cur = state.currentArt
    val prev = state.previousArt

    Box(modifier = modifier.fillMaxSize().background(ArkBg)) {
        if (cur == null && prev == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0x8A4E3396), Color(0x403A2575), Color.Transparent),
                        ),
                    ),
            )
            return@Box
        }

        val baseDim = if (isPlayerOverlay) 0.42f else 0.50f
        val dimA = cur?.let { artDim(baseDim, it.brightness) } ?: 0f
        val dimB = prev?.let { artDim(baseDim, it.brightness) } ?: 0f
        val saturation = if (isPlayerOverlay) 1.50f else 1.35f
        val scale = if (isPlayerOverlay) 1.20f else 1.12f
        val intensity = if (isPlayerOverlay) 1.0f else 0.9f

        val agslReady = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        var agslFailed by remember { mutableStateOf(false) }

        if (agslReady && !agslFailed) {
            AgslKawarpLayer(
                bitmapA = cur?.bitmap ?: prev!!.bitmap,
                bitmapB = prev?.bitmap ?: cur!!.bitmap,
                blend = if (cur != null) state.blend else 1f - state.blend,
                time = state.timeSeconds,
                intensity = intensity,
                scale = scale,
                saturation = saturation,
                dimA = if (cur != null) dimA else 0f,
                dimB = if (cur != null) dimB else dimB,
                onShaderError = { agslFailed = true },
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            FallbackGradientLayer(
                cur = cur,
                prev = prev,
                blend = state.blend,
                time = state.timeSeconds,
                dimA = dimA,
                dimB = dimB,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // Dark readability scrim so text stays legible on bright covers
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = if (isPlayerOverlay) {
                            listOf(Color(0x380F0D14), Color(0x520F0D14), Color(0x880F0D14))
                        } else {
                            listOf(Color(0x4A0F0D14), Color(0x6614121A), Color(0x8014121A))
                        },
                    ),
                ),
        )
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun AgslKawarpLayer(
    bitmapA: Bitmap,
    bitmapB: Bitmap,
    blend: Float,
    time: Float,
    intensity: Float,
    scale: Float,
    saturation: Float,
    dimA: Float,
    dimB: Float,
    onShaderError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shader = remember {
        runCatching { RuntimeShader(KAWARP_AGSL) }
            .onFailure { onShaderError() }
            .getOrNull()
    } ?: return
    val shaderA = remember(bitmapA) {
        BitmapShader(bitmapA, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }
    val shaderB = remember(bitmapB) {
        BitmapShader(bitmapB, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
    }

    Canvas(modifier = modifier) {
        runCatching {
            shader.setInputShader("u_a", shaderA)
            shader.setInputShader("u_b", shaderB)
            shader.setFloatUniform("u_blend", blend.coerceIn(0f, 1f))
            shader.setFloatUniform("u_time", time)
            shader.setFloatUniform("u_intensity", intensity)
            shader.setFloatUniform("u_scale", scale)
            shader.setFloatUniform("u_saturation", saturation)
            shader.setFloatUniform("u_dim", dimA)
            shader.setFloatUniform("u_dim_b", dimB)
            shader.setFloatUniform("u_contrast", 1.05f)
            shader.setFloatUniform("u_dither", 0.006f)
            shader.setFloatUniform("u_rotate", time * 0.14f)
            shader.setFloatUniform("u_art_size", ART_SIZE.toFloat())
            shader.setFloatUniform("u_resolution", size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
            drawRect(brush = ShaderBrush(shader))
        }.onFailure {
            onShaderError()
        }
    }
}

@Composable
private fun FallbackGradientLayer(
    cur: ArkArt?,
    prev: ArkArt?,
    blend: Float,
    time: Float,
    dimA: Float,
    dimB: Float,
    modifier: Modifier = Modifier,
) {
    val fallbackIdle = listOf(Color(0xFF28122E), Color(0xFF1A1024), ArkBg)
    val cA = (cur?.gradientColors ?: fallbackIdle).map {
        Color(it.red * dimA, it.green * dimA, it.blue * dimA, 1f)
    }
    val cB = (prev?.gradientColors ?: fallbackIdle).map {
        Color(it.red * dimB, it.green * dimB, it.blue * dimB, 1f)
    }
    val mixed = (0..2).map { i -> lerp(cB[i], cA[i], blend.coerceIn(0f, 1f)) }

    Canvas(modifier = modifier) {
        val dx = sin(time * 0.25f) * size.width * 0.14f
        val dy = cos(time * 0.2f) * size.height * 0.12f
        drawRect(
            brush = Brush.linearGradient(
                colors = mixed,
                start = Offset(dx, dy),
                end = Offset(size.width - dx, size.height - dy),
            ),
        )
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(mixed[1].copy(alpha = 0.65f), Color.Transparent),
                center = Offset(size.width * 0.5f + dx, size.height * 0.35f + dy),
                radius = size.maxDimension * 0.75f,
            ),
        )
    }
}

private fun artDim(base: Float, brightness: Float): Float {
    val shown = (base * brightness).coerceAtLeast(0f)
    return (base * readableDim(shown)).coerceIn(0.02f, 1f)
}

private fun readableDim(shown: Float): Float {
    if (!shown.isFinite() || shown <= READABLE_KNEE) return 1f
    val room = READABLE_CAP - READABLE_KNEE
    val eased = READABLE_KNEE + room * (1f - exp(-(shown - READABLE_KNEE) / room))
    return eased / shown
}

private fun processCoverBitmap(src: Bitmap): ArkArt {
    val side = min(src.width, src.height).coerceAtLeast(1)
    val x0 = (src.width - side) / 2
    val y0 = (src.height - side) / 2
    val cropped = if (src.width != src.height) Bitmap.createBitmap(src, x0, y0, side, side) else src
    val small = Bitmap.createScaledBitmap(cropped, ART_SIZE, ART_SIZE, true)
    val argb = if (small.config == Bitmap.Config.ARGB_8888) small else small.copy(Bitmap.Config.ARGB_8888, false)

    val count = ART_SIZE * ART_SIZE
    val pixels = IntArray(count)
    argb.getPixels(pixels, 0, ART_SIZE, 0, 0, ART_SIZE, ART_SIZE)

    val (accentRaw, colour) = analyse(pixels)
    val px = Array(count) { i ->
        val p = pixels[i]
        floatArrayOf(((p ushr 16) and 0xFF).toFloat(), ((p ushr 8) and 0xFF).toFloat(), (p and 0xFF).toFloat())
    }

    var brightnessSum = 0f
    var levelSum = 0f
    for (p in px) {
        brightnessSum += (0.299f * p[0] + 0.587f * p[1] + 0.114f * p[2]) / 255f
        levelSum += max(p[0], max(p[1], p[2]))
    }
    val brightness = brightnessSum / count
    val level = levelSum / count

    val tint = floatArrayOf(
        ((accentRaw ushr 16) and 0xFF).toFloat(),
        ((accentRaw ushr 8) and 0xFF).toFloat(),
        (accentRaw and 0xFF).toFloat(),
    )
    val tintLuma = 0.299f * tint[0] + 0.587f * tint[1] + 0.114f * tint[2]
    val tintMax = max(tint[0], max(tint[1], tint[2]))
    val k = min(TINT_LUMA / max(tintLuma, 1f), level / max(tintMax, 1f)).coerceAtMost(1f)
    for (c in 0..2) tint[c] *= k

    for (p in px) {
        val luma = (0.299f * p[0] + 0.587f * p[1] + 0.114f * p[2]) / 255f
        val dark = 1f - smoothstep(0f, 0.5f, luma)
        val pull = dark * TINT * colour
        for (c in 0..2) {
            p[c] = srgbToLinear((p[c] + (tint[c] - p[c]) * pull) / 255f)
        }
    }

    var blurred = px
    repeat(2) {
        blurred = boxBlur(blurred, ART_SIZE, 4)
    }

    val outPixels = IntArray(count)
    for (i in 0 until count) {
        val r = linearToSrgb(blurred[i][0])
        val g = linearToSrgb(blurred[i][1])
        val b = linearToSrgb(blurred[i][2])
        outPixels[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
    val outBmp = Bitmap.createBitmap(ART_SIZE, ART_SIZE, Bitmap.Config.ARGB_8888)
    outBmp.setPixels(outPixels, 0, ART_SIZE, 0, 0, ART_SIZE, ART_SIZE)

    val gradientColors = listOf(
        Color(outPixels[ART_SIZE * 12 + 12]),
        Color(outPixels[ART_SIZE * 32 + 32]),
        Color(outPixels[ART_SIZE * 52 + 52]),
    )
    return ArkArt(
        bitmap = outBmp,
        accent = Color(readable(accentRaw)),
        brightness = brightness,
        gradientColors = gradientColors,
    )
}

private fun analyse(pixels: IntArray): Pair<Int, Float> {
    val n = pixels.size.toFloat()
    val sum = FloatArray(3)
    var chroma = 0f
    val bins = Array(HUE_BINS) { FloatArray(5) }
    var bucketN = 0f

    for (p in pixels) {
        val r = ((p ushr 16) and 0xFF) / 255f
        val g = ((p ushr 8) and 0xFF) / 255f
        val b = (p and 0xFF) / 255f
        sum[0] += r
        sum[1] += g
        sum[2] += b
        val mx = max(r, max(g, b))
        val mn = min(r, min(g, b))
        chroma += mx - mn
        if (mx <= 0.45f) continue
        val sat = (mx - mn) / mx
        val score = sat * sat * (1f - abs(mx - 0.75f)) * smoothstep(0.45f, 0.6f, mx)
        if (score > VIVID_SCORE) {
            val bin = bins[hueBin(r, g, b, mx, mn)]
            bin[0] += r * score
            bin[1] += g * score
            bin[2] += b * score
            bin[3] += score
            bin[4] += 1f
            bucketN += 1f
        }
    }

    val mean = floatArrayOf(sum[0] / n, sum[1] / n, sum[2] / n)
    val raw = (chroma / n + bucketN / n * 0.35f).coerceIn(0f, 1f)
    val colour = smoothstep(GREYSCALE, 0.26f, raw)
    val luma = 0.299f * mean[0] + 0.587f * mean[1] + 0.114f * mean[2]
    val neutral = if (luma > 0.6f) 140f else 210f

    fun group(i: Int): FloatArray {
        val g = FloatArray(5)
        for (d in intArrayOf(HUE_BINS - 1, 0, 1)) {
            val bin = bins[(i + d) % HUE_BINS]
            for (c in 0..4) g[c] += bin[c]
        }
        return g
    }

    var bestGroup: FloatArray? = null
    for (i in 0 until HUE_BINS) {
        val grp = group(i)
        if (bins[i][3] * 4f >= grp[3] && grp[4] / n >= VIVID_SHARE) {
            if (bestGroup == null || grp[3] > bestGroup[3]) {
                bestGroup = grp
            }
        }
    }

    val accent = if (bestGroup != null) {
        lift(
            bestGroup[0] / bestGroup[3] * 255f,
            bestGroup[1] / bestGroup[3] * 255f,
            bestGroup[2] / bestGroup[3] * 255f,
            3.5f,
        )
    } else if (colour <= 0f) {
        val g = neutral.toInt().coerceIn(0, 255)
        (0xFF shl 24) or (g shl 16) or (g shl 8) or g
    } else {
        val c = lift(mean[0] * 255f, mean[1] * 255f, mean[2] * 255f, 3.0f)
        val keep = (colour * 2f).coerceAtMost(1f)
        if (keep < 1f) {
            fun fade(v: Int): Int = (neutral + (v - neutral) * keep).toInt().coerceIn(0, 255)
            val r = fade((c ushr 16) and 0xFF)
            val g = fade((c ushr 8) and 0xFF)
            val b = fade(c and 0xFF)
            (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        } else {
            c
        }
    }
    return accent to colour
}

private fun hueBin(r: Float, g: Float, b: Float, mx: Float, mn: Float): Int {
    val d = mx - mn
    val h = when (mx) {
        r -> (((g - b) / d) % 6f + 6f) % 6f
        g -> (b - r) / d + 2f
        else -> (r - g) / d + 4f
    }
    return ((h / 6f) * HUE_BINS).toInt().coerceIn(0, HUE_BINS - 1)
}

private fun lift(r: Float, g: Float, b: Float, gainCap: Float): Int {
    val mx = max(r, max(g, b)).coerceAtLeast(1f)
    val k = (220f / mx).coerceIn(1f, gainCap)
    val ri = min(255, (r * k).toInt())
    val gi = min(255, (g * k).toInt())
    val bi = min(255, (b * k).toInt())
    return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
}

private fun readable(argb: Int): Int {
    val r = ((argb ushr 16) and 0xFF).toFloat()
    val g = ((argb ushr 8) and 0xFF).toFloat()
    val b = (argb and 0xFF).toFloat()
    val l = 0.299f * r + 0.587f * g + 0.114f * b
    val t = ((ACCENT_LUMA - l) / (255f - l)).coerceIn(0f, 1f)
    val ri = (r + (255f - r) * t).toInt().coerceIn(0, 255)
    val gi = (g + (255f - g) * t).toInt().coerceIn(0, 255)
    val bi = (b + (255f - b) * t).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
}

private fun boxBlur(src: Array<FloatArray>, n: Int, radius: Int): Array<FloatArray> {
    val horiz = Array(n * n) { FloatArray(3) }
    val out = Array(n * n) { FloatArray(3) }
    val inv = 1f / (2 * radius + 1)
    for (y in 0 until n) {
        val row = y * n
        for (x in 0 until n) {
            var r = 0f; var g = 0f; var b = 0f
            for (d in -radius..radius) {
                val p = src[row + (x + d).coerceIn(0, n - 1)]
                r += p[0]; g += p[1]; b += p[2]
            }
            horiz[row + x][0] = r * inv
            horiz[row + x][1] = g * inv
            horiz[row + x][2] = b * inv
        }
    }
    for (y in 0 until n) {
        for (x in 0 until n) {
            var r = 0f; var g = 0f; var b = 0f
            for (d in -radius..radius) {
                val p = horiz[(y + d).coerceIn(0, n - 1) * n + x]
                r += p[0]; g += p[1]; b += p[2]
            }
            val idx = y * n + x
            out[idx][0] = r * inv
            out[idx][1] = g * inv
            out[idx][2] = b * inv
        }
    }
    return out
}

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private fun srgbToLinear(v: Float): Float =
    if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)

private fun linearToSrgb(v: Float): Int {
    val c = v.coerceIn(0f, 1f)
    val s = if (c <= 0.0031308f) 12.92f * c else 1.055f * c.pow(1f / 2.4f) - 0.055f
    return (s * 255f).roundToInt().coerceIn(0, 255)
}

private const val KAWARP_AGSL = """
uniform shader u_a;
uniform shader u_b;
uniform float u_blend;
uniform float u_time;
uniform float u_intensity;
uniform float u_scale;
uniform float u_saturation;
uniform float u_dim;
uniform float u_dim_b;
uniform float u_contrast;
uniform float u_dither;
uniform float u_rotate;
uniform float u_art_size;
uniform float2 u_resolution;

float3 mod289_3(float3 x) { return x - floor(x * (1.0 / 289.0)) * 289.0; }
float2 mod289_2(float2 x) { return x - floor(x * (1.0 / 289.0)) * 289.0; }
float3 permute(float3 x) { return mod289_3(((x * 34.0) + 1.0) * x); }

float snoise(float2 v) {
    float4 C = float4(0.211324865405187, 0.366025403784439, -0.577350269189626, 0.024390243902439);
    float2 i = floor(v + dot(v, C.yy));
    float2 x0 = v - i + dot(i, C.xx);
    float2 i1 = (x0.x > x0.y) ? float2(1.0, 0.0) : float2(0.0, 1.0);
    float4 x12 = x0.xyxy + C.xxzz;
    x12.xy -= i1;
    i = mod289_2(i);
    float3 p = permute(permute(i.y + float3(0.0, i1.y, 1.0)) + i.x + float3(0.0, i1.x, 1.0));
    float3 m = max(0.5 - float3(dot(x0, x0), dot(x12.xy, x12.xy), dot(x12.zw, x12.zw)), 0.0);
    m = m * m;
    m = m * m;
    float3 x = 2.0 * fract(p * C.www) - 1.0;
    float3 h = abs(x) - 0.5;
    float3 ox = floor(x + 0.5);
    float3 a0 = x - ox;
    m *= 1.79284291400159 - 0.85373472095314 * (a0 * a0 + h * h);
    float3 g;
    g.x = a0.x * x0.x + h.x * x0.y;
    g.yz = a0.yz * x12.xz + h.yz * x12.yw;
    return 130.0 * dot(m, g);
}

float hash(float3 p) {
    p = fract(p * 0.1031);
    p += dot(p, p.zyx + 31.32);
    return fract((p.x + p.y) * p.z);
}

half3 grade(half3 color, float vignette) {
    float3 c = float3(color) * vignette;
    float gray = dot(c, float3(0.299, 0.587, 0.114));
    c = mix(float3(gray), c, u_saturation);
    c = (c - 0.5) * u_contrast + 0.5;
    return half3(c);
}

float2 rotateUv(float2 uv, float angle) {
    float s = sin(angle);
    float k = cos(angle);
    float2 d = uv - 0.5;
    return float2(k * d.x + s * d.y, -s * d.x + k * d.y) + 0.5;
}

float4 layeredCoords(float2 v_uv, float2 warp) {
    float2 uv1 = rotateUv((v_uv - 0.5) / u_scale + 0.5, u_rotate);
    float2 drift1 = float2(sin(u_time * 0.23) * 0.05, cos(u_time * 0.19) * 0.05);
    float2 w1 = clamp(uv1 + drift1 + warp, 0.0, 1.0) * u_art_size;

    float2 uv2 = rotateUv((v_uv - 0.5) / (u_scale * 0.92) + 0.5, -u_rotate * 0.72 + 1.1);
    float2 drift2 = float2(cos(u_time * 0.17) * 0.06, -sin(u_time * 0.21) * 0.06);
    float2 w2 = clamp(uv2 + drift2 - warp * 0.65, 0.0, 1.0) * u_art_size;

    return float4(w1, w2);
}

half4 main(float2 fragCoord) {
    float2 v_uv = fragCoord / u_resolution;
    float2 uv = (v_uv - 0.5) / u_scale + 0.5;
    float2 warp = float2(0.0);
    if (u_intensity != 0.0) {
        float t = u_time * 0.22;
        float centerWeight = 1.0 - smoothstep(0.0, 0.78, length(uv - 0.5));
        float n1 = snoise(uv * 0.45 + float2(t, t * 0.7));
        float n2 = snoise(uv * 0.45 + float2(-t * 0.8, t * 0.5) + float2(50.0, 50.0));
        float n3 = snoise(uv * 1.05 + float2(t * 1.2, -t) + float2(100.0, 0.0));
        float n4 = snoise(uv * 1.05 + float2(-t, t * 1.1) + float2(0.0, 100.0));
        warp = float2(n1 * 0.65 + n3 * 0.35, n2 * 0.65 + n4 * 0.35) * centerWeight * (u_intensity * 0.28);
    }
    float4 coords = layeredCoords(v_uv, warp);
    float2 w1 = coords.xy;
    float2 w2 = coords.zw;
    float2 c = v_uv - 0.5;
    float vignette = 1.0 - dot(c, c) * 0.3;
    half3 colA = mix(grade(u_a.eval(w1).rgb, vignette), grade(u_a.eval(w2).rgb, vignette), half(0.42)) * half(u_dim);
    half3 colB = mix(grade(u_b.eval(w1).rgb, vignette), grade(u_b.eval(w2).rgb, vignette), half(0.42)) * half(u_dim_b);
    float3 color = float3(mix(colB, colA, half(u_blend)));
    color += (hash(float3(floor(fragCoord), floor(u_time * 30.0))) - 0.5) * u_dither;
    return half4(half3(clamp(color, 0.0, 1.0)), 1.0);
}
"""

@Composable
fun FrostedGlassBox(
    shape: Shape,
    modifier: Modifier = Modifier,
    blurRadiusDp: Float = 24f,
    content: @Composable BoxScope.() -> Unit,
) {
    val backdropLayer = LocalBackdropLayer.current
    val backdropOrigin = LocalBackdropOrigin.current
    val accent = LocalArkAccent.current
    val blurPx = with(LocalDensity.current) { blurRadiusDp.dp.toPx() }
    var myOrigin by remember { mutableStateOf(Offset.Zero) }
    val supportsBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && backdropLayer != null
    val tintColor = lerp(Color(0xFF14121A), accent, 0.16f).copy(
        alpha = if (supportsBlur) 0.56f else 0.90f,
    )

    Box(
        modifier = modifier
            .clip(shape)
            .onGloballyPositioned { coords ->
                myOrigin = coords.positionInRoot()
            },
    ) {
        if (supportsBlur) {
            val rel = myOrigin - backdropOrigin
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .graphicsLayer {
                        renderEffect = AndroidRenderEffect
                            .createBlurEffect(blurPx, blurPx, Shader.TileMode.CLAMP)
                            .asComposeRenderEffect()
                    }
                    .drawBehind {
                        translate(-rel.x, -rel.y) {
                            drawLayer(backdropLayer)
                        }
                    },
            )
        }
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(tintColor)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.White.copy(alpha = 0.14f), Color.Transparent, Color.Transparent),
                    ),
                )
                .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)), shape),
        )
        content()
    }
}
