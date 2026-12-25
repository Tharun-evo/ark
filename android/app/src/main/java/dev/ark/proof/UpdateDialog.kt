package dev.ark.proof

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

private sealed interface UpdateUiStage {
    data object Ready : UpdateUiStage
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : UpdateUiStage
    data class Downloaded(val file: File?) : UpdateUiStage
    data class Failed(val message: String) : UpdateUiStage
}

@Composable
fun ArkUpdateDialog(
    update: AndroidReleaseUpdate,
    isPreview: Boolean = false,
    onDismiss: () -> Unit,
    onSnoozeLater: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stage by remember(update.version) { mutableStateOf<UpdateUiStage>(UpdateUiStage.Ready) }
    var showAllChanges by remember(update.version) { mutableStateOf(false) }
    var downloadJob by remember { mutableStateOf<Job?>(null) }

    val cleanNotes = remember(update.notes) { ArkUpdater.formatReleaseNotes(update.notes) }
    val highlights = remember(update.notes) { ArkUpdater.extractHighlights(update.notes) }
    val sizeText = remember(update.apkSizeBytes) { ArkUpdater.formatSizeMb(update.apkSizeBytes) }
    val versionChip = buildString {
        append("${BuildConfig.VERSION_NAME} → ${update.version}")
        if (sizeText.isNotBlank()) append(" · $sizeText")
    }

    fun startDownload() {
        downloadJob?.cancel()
        downloadJob = scope.launch {
            if (isPreview) {
                val total = update.apkSizeBytes.takeIf { it > 0L } ?: 12_400_000L
                for (step in 1..20) {
                    delay(120)
                    stage = UpdateUiStage.Downloading(total * step / 20, total)
                }
                stage = UpdateUiStage.Downloaded(null)
                return@launch
            }
            stage = UpdateUiStage.Downloading(0L, update.apkSizeBytes)
            val res = ArkUpdater.downloadApk(context, update) { read, total ->
                stage = UpdateUiStage.Downloading(read, total)
            }
            res.onSuccess { file ->
                stage = UpdateUiStage.Downloaded(file)
                ArkUpdater.promptInstallApk(context, file)
            }.onFailure { err ->
                stage = UpdateUiStage.Failed(err.message ?: "Download failed")
            }
        }
    }

    Dialog(
        onDismissRequest = {
            if (stage !is UpdateUiStage.Downloading) onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0x99000000))
                .padding(horizontal = 16.dp, vertical = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                color = Color(0xEB221F2E),
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Color(0x59938E9E)),
                shadowElevation = 24.dp,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 380.dp),
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    // Subtle header snow dots matching Stitch export
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(140.dp),
                    ) {
                        val dots = listOf(
                            Triple(0.10f, 0.16f, 3.0f),
                            Triple(0.22f, 0.30f, 2.0f),
                            Triple(0.84f, 0.18f, 3.0f),
                            Triple(0.90f, 0.42f, 2.0f),
                            Triple(0.14f, 0.68f, 2.0f),
                            Triple(0.76f, 0.56f, 2.2f),
                        )
                        for ((xf, yf, r) in dots) {
                            drawCircle(
                                color = ArkText.copy(alpha = 0.55f),
                                radius = r.dp.toPx() / 2f,
                                center = Offset(size.width * xf, size.height * yf),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        // Ghost mascot box + Title + Version pill
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(96.dp)
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(Color(0xB32B2931))
                                    .border(1.dp, Color(0x4D938E9E), RoundedCornerShape(20.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    painter = painterResource(R.drawable.ark_logo),
                                    contentDescription = "Ark logo",
                                    modifier = Modifier.size(68.dp),
                                )
                            }

                            Text(
                                text = when (stage) {
                                    is UpdateUiStage.Downloading -> "Downloading update"
                                    is UpdateUiStage.Downloaded -> "Ready to install"
                                    is UpdateUiStage.Failed -> "Download failed"
                                    UpdateUiStage.Ready -> "New in Ark"
                                },
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = ArkText,
                                textAlign = TextAlign.Center,
                            )

                            Surface(
                                color = Color(0xCC6E56CF),
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, Color(0x4DCBBEFF)),
                            ) {
                                Text(
                                    text = versionChip,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color(0xFFEFE8FF),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                                )
                            }
                        }

                        when (val cur = stage) {
                            is UpdateUiStage.Downloading -> {
                                val total = cur.totalBytes.coerceAtLeast(0L)
                                val pct = if (total > 0L) ((cur.downloadedBytes * 100L) / total).toInt().coerceIn(0, 100) else 0
                                Surface(
                                    color = Color(0xB3201F26),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, Color(0x66484553)),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text("Downloading APK...", style = MaterialTheme.typography.titleMedium, color = ArkText)
                                            Text(
                                                text = "$pct%",
                                                fontFamily = FontFamily.Monospace,
                                                fontSize = 12.sp,
                                                color = ArkPrimary,
                                            )
                                        }
                                        if (total > 0L) {
                                            LinearProgressIndicator(
                                                progress = { (cur.downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f) },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(8.dp)
                                                    .clip(RoundedCornerShape(999.dp)),
                                                color = ArkPrimary,
                                                trackColor = ArkSurfaceHighest,
                                            )
                                        } else {
                                            LinearProgressIndicator(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(8.dp)
                                                    .clip(RoundedCornerShape(999.dp)),
                                                color = ArkPrimary,
                                                trackColor = ArkSurfaceHighest,
                                            )
                                        }
                                        val dlMb = "%.1f".format(cur.downloadedBytes / (1024.0 * 1024.0))
                                        val totMb = if (total > 0L) "%.1f MB".format(total / (1024.0 * 1024.0)) else "..."
                                        Text(
                                            text = "$dlMb / $totMb",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp,
                                            color = ArkTextDim,
                                        )
                                    }
                                }

                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            downloadJob?.cancel()
                                            stage = UpdateUiStage.Ready
                                        },
                                        shape = RoundedCornerShape(999.dp),
                                        border = BorderStroke(1.dp, ArkOutlineVariant),
                                        colors = ButtonDefaults.outlinedButtonColors(
                                            containerColor = ArkSurfaceHigh,
                                            contentColor = ArkText,
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp),
                                    ) {
                                        Icon(Icons.Rounded.Close, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Cancel", style = MaterialTheme.typography.labelLarge)
                                    }
                                    TextButton(
                                        onClick = onDismiss,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text("Download in background", style = MaterialTheme.typography.labelLarge, color = ArkTextDim)
                                    }
                                }
                            }

                            else -> {
                                if (cur is UpdateUiStage.Failed) {
                                    Surface(
                                        color = Color(0x33BA1A1A),
                                        shape = RoundedCornerShape(12.dp),
                                        border = BorderStroke(1.dp, Color(0x66FFB4AB)),
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(
                                            text = cur.message,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFFFFB4AB),
                                            modifier = Modifier.padding(12.dp),
                                        )
                                    }
                                }

                                if (highlights.isNotEmpty()) {
                                    val icons = listOf(
                                        Icons.Rounded.Person,
                                        Icons.Rounded.CardGiftcard,
                                        Icons.Rounded.WaterDrop,
                                    )
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        highlights.forEachIndexed { idx, line ->
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                            ) {
                                                Icon(
                                                    imageVector = icons.getOrElse(idx) { Icons.Rounded.AutoAwesome },
                                                    contentDescription = null,
                                                    tint = ArkPrimary,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                                Text(
                                                    text = line,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = ArkText,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                }

                                if (cleanNotes.isNotBlank()) {
                                    Column(modifier = Modifier.fillMaxWidth()) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .clickable { showAllChanges = !showAllChanges }
                                                .padding(horizontal = 4.dp),
                                        ) {
                                            Text("See all changes", style = MaterialTheme.typography.labelLarge, color = ArkPrimary)
                                            Spacer(Modifier.width(4.dp))
                                            Icon(
                                                imageVector = if (showAllChanges) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                                contentDescription = null,
                                                tint = ArkPrimary,
                                                modifier = Modifier.size(18.dp),
                                            )
                                        }
                                        AnimatedVisibility(visible = showAllChanges) {
                                            Surface(
                                                color = Color(0xB3201F26),
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, Color(0x66484553)),
                                                modifier = Modifier.fillMaxWidth(),
                                            ) {
                                                Box(
                                                    modifier = Modifier
                                                        .heightIn(max = 180.dp)
                                                        .verticalScroll(rememberScrollState())
                                                        .padding(12.dp),
                                                ) {
                                                    Text(cleanNotes, style = MaterialTheme.typography.bodySmall, color = ArkTextDim)
                                                }
                                            }
                                        }
                                    }
                                }

                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Button(
                                        onClick = {
                                            when (cur) {
                                                is UpdateUiStage.Downloaded -> {
                                                    if (isPreview) onDismiss()
                                                    else if (cur.file != null) ArkUpdater.promptInstallApk(context, cur.file)
                                                }
                                                else -> startDownload()
                                            }
                                        },
                                        shape = RoundedCornerShape(999.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = ArkPrimary,
                                            contentColor = ArkOnPrimary,
                                        ),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(48.dp),
                                    ) {
                                        Text(
                                            text = when (cur) {
                                                is UpdateUiStage.Downloaded -> "Install"
                                                is UpdateUiStage.Failed -> "Retry"
                                                else -> "Update now"
                                            },
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                    }

                                    TextButton(
                                        onClick = onSnoozeLater,
                                        modifier = Modifier.heightIn(min = 48.dp),
                                    ) {
                                        Text("Later", style = MaterialTheme.typography.labelLarge, color = ArkTextDim)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
