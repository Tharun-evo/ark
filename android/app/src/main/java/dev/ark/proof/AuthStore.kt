package dev.ark.proof

import android.content.Context
import android.webkit.CookieManager
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Stores the YouTube Music session cookie encrypted with Android Keystore (AES256-GCM).
 * Never logs or prints the cookie.
 */
object AuthStore {
    private const val PREFS_NAME = "ark_auth_encrypted"
    private const val KEY_COOKIE = "ytm_cookie"

    private fun prefs(context: Context) = EncryptedSharedPreferences.create(
        context,
        PREFS_NAME,
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    fun loadCookie(context: Context): String? =
        prefs(context).getString(KEY_COOKIE, null)?.takeIf { it.isNotBlank() }

    fun saveCookie(context: Context, cookie: String) {
        prefs(context).edit().putString(KEY_COOKIE, cookie).apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().remove(KEY_COOKIE).apply()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }
}
