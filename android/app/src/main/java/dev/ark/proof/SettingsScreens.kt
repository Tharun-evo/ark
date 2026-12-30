package dev.ark.proof

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

enum class SettingsPage {
    Hub,
    Account,
    About,
}

@Composable
fun SettingsScreen(
    isGuest: Boolean = false,
    onContinueWithGoogle: () -> Unit = {},
    onBack: () -> Unit,
    onSignOut: () -> Unit,
) {
    var page by remember { mutableStateOf(SettingsPage.Hub) }

    BackHandler {
        if (page == SettingsPage.Hub) onBack() else page = SettingsPage.Hub
    }

    when (page) {
        SettingsPage.Hub -> SettingsHub(
            onBack = onBack,
            onOpenAccount = { page = SettingsPage.Account },
            onOpenAbout = { page = SettingsPage.About },
        )
        SettingsPage.Account -> AccountSettingsScreen(
            isGuest = isGuest,
            onContinueWithGoogle = onContinueWithGoogle,
            onBack = { page = SettingsPage.Hub },
            onSignOut = onSignOut,
        )
        SettingsPage.About -> AboutSettingsScreen(
            onBack = { page = SettingsPage.Hub },
        )
    }
}

@Composable
private fun SettingsHeader(title: String, crumb: String? = null, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = ArkText)
        }
        Spacer(Modifier.width(4.dp))
        if (crumb != null) {
            Text(crumb, style = MaterialTheme.typography.bodyMedium, color = ArkTextDim)
            Text("  ›  ", style = MaterialTheme.typography.bodyMedium, color = ArkTextDim)
        }
        Text(title, style = MaterialTheme.typography.titleLarge)
    }
}

@Composable
private fun SettingsHub(
    onBack: () -> Unit,
    onOpenAccount: () -> Unit,
    onOpenAbout: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val wifiOnly by DownloadStore.wifiOnly.collectAsState()
    var updateStatus by remember { mutableStateOf<String?>(null) }
    var foundUpdate by remember { mutableStateOf<AndroidReleaseUpdate?>(null) }
    var previewUpdate by remember { mutableStateOf<AndroidReleaseUpdate?>(null) }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ArkBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        SettingsHeader(title = "Settings", onBack = onBack)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                color = ArkSurfaceLow,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .clickable(onClick = onOpenAccount)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(Icons.Rounded.AccountCircle, contentDescription = null, tint = ArkPrimary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Account", style = MaterialTheme.typography.titleMedium)
                            Text("Google session & sign out", style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = ArkTextDim)
                    }
                    HorizontalDivider(color = ArkOutlineVariant.copy(alpha = 0.4f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .clickable { DownloadStore.setWifiOnly(context, !wifiOnly) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(Icons.Rounded.Wifi, contentDescription = null, tint = ArkPrimary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Wi-Fi only downloads", style = MaterialTheme.typography.titleMedium)
                            Text("Download songs only when connected to Wi-Fi", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(
                            checked = wifiOnly,
                            onCheckedChange = { DownloadStore.setWifiOnly(context, it) },
                        )
                    }
                    HorizontalDivider(color = ArkOutlineVariant.copy(alpha = 0.4f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .clickable {
                                updateStatus = "Checking for updates..."
                                scope.launch {
                                    ArkUpdater.checkForUpdate()
                                        .onSuccess { upd ->
                                            if (upd == null) {
                                                updateStatus = "You're on the latest version (v${BuildConfig.VERSION_NAME})"
                                            } else {
                                                updateStatus = null
                                                foundUpdate = upd
                                            }
                                        }
                                        .onFailure { updateStatus = "Update check failed: ${it.message}" }
                                }
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(Icons.Rounded.SystemUpdate, contentDescription = null, tint = ArkPrimary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Check for updates", style = MaterialTheme.typography.titleMedium)
                            Text(updateStatus ?: "v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = ArkTextDim)
                    }
                    if (BuildConfig.DEBUG) {
                        HorizontalDivider(color = ArkOutlineVariant.copy(alpha = 0.4f))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 64.dp)
                                .clickable {
                                    previewUpdate = AndroidReleaseUpdate(
                                        tag = "android-v1.0.4",
                                        version = "1.0.4",
                                        notes = "- Profile with your top songs\n- A Christmas gift for you\n- New glass rain play button\n- Faster cover-theme transitions on track skip",
                                        apkUrl = "",
                                        apkName = "ark-android-1.0.4-arm64-v8a.apk",
                                        apkSizeBytes = 12_430_888L,
                                    )
                                }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Icon(Icons.Rounded.BugReport, contentDescription = null, tint = ArkPrimary)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Preview update popup", style = MaterialTheme.typography.titleMedium)
                                Text("Debug-only preview", style = MaterialTheme.typography.bodySmall)
                            }
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = ArkTextDim)
                        }
                    }
                    HorizontalDivider(color = ArkOutlineVariant.copy(alpha = 0.4f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 64.dp)
                            .clickable(onClick = onOpenAbout)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(Icons.Rounded.Info, contentDescription = null, tint = ArkPrimary)
                        Column(modifier = Modifier.weight(1f)) {
                            Text("About", style = MaterialTheme.typography.titleMedium)
                            Text("Release notes, credits & GPL-3.0", style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = ArkTextDim)
                    }
                }
            }
        }
    }

    foundUpdate?.let { upd ->
        ArkUpdateDialog(
            update = upd,
            onDismiss = { foundUpdate = null },
            onSnoozeLater = {
                ArkUpdater.dismissUntilNextDay(context, upd.version)
                foundUpdate = null
            },
        )
    }

    previewUpdate?.let { upd ->
        ArkUpdateDialog(
            update = upd,
            isPreview = true,
            onDismiss = { previewUpdate = null },
            onSnoozeLater = { previewUpdate = null },
        )
    }
}

@Composable
private fun AccountSettingsScreen(
    isGuest: Boolean,
    onContinueWithGoogle: () -> Unit,
    onBack: () -> Unit,
    onSignOut: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ArkBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        SettingsHeader(title = "Account", crumb = "Settings", onBack = onBack)
        Surface(
            color = ArkSurfaceLow,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(ArkPrimaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Person, contentDescription = null, tint = ArkOnPrimaryContainer)
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(if (isGuest) "Guest Session" else "YouTube Music", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (isGuest) "Temporary session — data is not saved" else "Signed in with Google",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    OutlinedButton(
                        onClick = onSignOut,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.Logout, contentDescription = null, tint = ArkText, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(if (isGuest) "Exit guest" else "Sign out", color = ArkText, style = MaterialTheme.typography.labelLarge)
                    }
                }
                Text(
                    text = if (isGuest) {
                        "Guest accounts can browse and stream music, but likes, downloads, and playlists are disabled and not permanently saved."
                    } else {
                        "Your home feed, library, and playback come from this account. Session cookies are stored encrypted in Android Keystore."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = ArkTextDim,
                )
                if (isGuest) {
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
                }
            }
        }
    }
}

@Composable
private fun AboutSettingsScreen(onBack: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var notesExpanded by remember { mutableStateOf(true) }
    var copied by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ArkBg)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        SettingsHeader(title = "About", crumb = "Settings", onBack = onBack)
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Surface(
                    color = ArkSurfaceLow,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { notesExpanded = !notesExpanded },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = if (notesExpanded) Icons.Rounded.ExpandMore else Icons.Rounded.ChevronRight,
                                contentDescription = null,
                                tint = ArkText,
                            )
                            Text("What's new in ${BuildConfig.VERSION_NAME} (Android)", style = MaterialTheme.typography.titleMedium)
                        }
                        if (notesExpanded) {
                            Spacer(Modifier.height(8.dp))
                            val notes = listOf(
                                "~21.6% faster",
                                "Added Guest Login to Ark Android",
                            )
                            notes.forEach { bullet ->
                                Text(
                                    text = "•  $bullet",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = ArkTextDim,
                                    modifier = Modifier.padding(vertical = 3.dp),
                                )
                            }
                        }
                    }
                }
            }

            item {
                Surface(
                    color = ArkSurfaceLow,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Ark, built by Tharun & Mohith", style = MaterialTheme.typography.titleMedium)
                                Text("Based on Aeri by grapedjuice, GPL-3.0 · v${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall)
                            }
                            OutlinedButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(BuildConfig.VERSION_NAME))
                                    copied = true
                                },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Rounded.ContentCopy, contentDescription = null, tint = ArkText, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(if (copied) "Copied" else "Copy", color = ArkText, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        HorizontalDivider(color = ArkOutlineVariant.copy(alpha = 0.4f))
                        CreditRow(
                            title = "Lyrics",
                            desc = "Better Lyrics API: LRCLIB, QQ, KuGou and Better Lyrics TTML",
                        )
                        HorizontalDivider(color = ArkOutlineVariant.copy(alpha = 0.4f))
                        CreditRow(
                            title = "Background",
                            desc = "Adapted from Kawarp, MIT © Better Lyrics",
                        )
                        HorizontalDivider(color = ArkOutlineVariant.copy(alpha = 0.4f))
                        CreditRow(
                            title = "Fonts and icons",
                            desc = "Inter (SIL OFL 1.1) • Material Icons (Apache-2.0)",
                        )
                    }
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Image(
                        painter = painterResource(R.drawable.ark_logo),
                        contentDescription = "Ark logo",
                        modifier = Modifier.size(44.dp),
                    )
                    Text("Ark", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Built by Tharun & Mohith · GPL-3.0", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun CreditRow(title: String, desc: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(desc, style = MaterialTheme.typography.bodySmall)
    }
}
