package dev.ark.proof

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

private const val LOGIN_URL =
    "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"
private const val HOME_PREFIX = "https://music.youtube.com/"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(
    onSignedIn: (String) -> Unit,
    onCancel: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Sign in to YouTube Music",
                style = MaterialTheme.typography.titleMedium,
            )
            TextButton(onClick = onCancel) {
                Text("Cancel")
            }
        }
        HorizontalDivider()
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    val cm = CookieManager.getInstance()
                    cm.setAcceptCookie(true)
                    cm.setAcceptThirdPartyCookies(this, true)
                    var done = false
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (done || url == null || !url.startsWith(HOME_PREFIX)) return
                            val cookie = cm.getCookie(HOME_PREFIX) ?: return
                            if (cookie.contains("SAPISID=") || cookie.contains("__Secure-3PAPISID=")) {
                                done = true
                                onSignedIn(cookie)
                            }
                        }
                    }
                    loadUrl(LOGIN_URL)
                }
            },
        )
    }
}
