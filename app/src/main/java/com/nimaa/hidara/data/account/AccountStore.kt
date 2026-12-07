package com.nimaa.hidara.data.account

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.nimaa.hidara.data.innertube.YtmAuth
import com.nimaa.hidara.data.innertube.YtmProfileId
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Who is signed in, as YouTube Music's account menu shows them. */
data class AccountInfo(val name: String, val handle: String?, val photo: String?)

/**
 * The YouTube Music session, kept on this phone only. The cookies are
 * encrypted with a key that never leaves the Android Keystore, so a copy of
 * the app's files alone can't be used to sign in elsewhere.
 *
 * It has to survive app updates and the odd bad moment: writes are finished
 * before signing in returns, the key is never replaced while one exists (a
 * new key would lock the saved session away for good), a failed read is
 * retried instead of reading as signed out, and the cookies YouTube refreshes
 * along the way are kept, so the session doesn't quietly expire.
 */
class AccountStore(context: Context) {
    private val prefs = context.getSharedPreferences("account", Context.MODE_PRIVATE)

    private val _auth = MutableStateFlow(load())
    val auth: StateFlow<YtmAuth?> = _auth.asStateFlow()

    private val _info = MutableStateFlow(
        prefs.getString("name", null)?.let { AccountInfo(it, prefs.getString("handle", null), prefs.getString("photo", null)) },
    )
    val info: StateFlow<AccountInfo?> = _info.asStateFlow()

    val current: YtmAuth? get() = _auth.value

    init {
        // A session is saved but couldn't be read just now (the Keystore can be slow right after an
        // update or at boot): try again shortly rather than treating it as signed out
        if (_auth.value == null && prefs.contains(COOKIE)) {
            thread(name = "account-retry", isDaemon = true) {
                for (wait in listOf(500L, 2_000L, 8_000L, 30_000L)) {
                    Thread.sleep(wait)
                    if (_auth.value != null || !prefs.contains(COOKIE)) return@thread
                    load()?.let {
                        _auth.value = it
                        return@thread
                    }
                }
            }
        }
    }

    /**
     * A new session, speaking for [profile]: the channel the sign-in page was showing when the
     * listener said "use this one". Without one it is the account's own profile.
     */
    fun signIn(cookie: String, profile: YtmProfileId = YtmProfileId()) {
        prefs.edit()
            .putString(COOKIE, encrypt(cookie))
            .putInt(AUTH_USER, profile.authUser)
            .putString(PAGE_ID, profile.pageId)
            .putString(DATASYNC_ID, profile.dataSyncId)
            .commit()
        _auth.value = YtmAuth(cookie, profile)
    }

    /** Speak for another profile of the signed-in accounts from now on. */
    @Synchronized
    fun useProfile(profile: YtmProfileId) {
        val current = _auth.value ?: return
        prefs.edit()
            .putInt(AUTH_USER, profile.authUser)
            .putString(PAGE_ID, profile.pageId)
            .putString(DATASYNC_ID, profile.dataSyncId)
            .commit()
        _auth.value = YtmAuth(current.cookie, profile)
    }

    private fun profile() = YtmProfileId(
        authUser = prefs.getInt(AUTH_USER, 0),
        pageId = prefs.getString(PAGE_ID, null),
        dataSyncId = prefs.getString(DATASYNC_ID, null),
    )

    fun setInfo(info: AccountInfo) {
        prefs.edit().putString("name", info.name).putString("handle", info.handle).putString("photo", info.photo).commit()
        _info.value = info
    }

    fun signOut() {
        prefs.edit().clear().commit()
        _auth.value = null
        _info.value = null
        // The sign-in page's own copy too, or the next sign-in could only be this same account
        BrowserCookies.forgetGoogle()
    }

    /**
     * Cookies YouTube sent back with an answer ("Set-Cookie"). Google rotates some of them; keeping
     * the new values keeps the session alive. Removals are ignored: only signing out ends a session.
     */
    @Synchronized
    fun refresh(setCookies: List<String>) {
        val current = _auth.value ?: return
        val updates = setCookies.mapNotNull { header ->
            val pair = header.substringBefore(';').trim()
            val name = pair.substringBefore('=', "").trim()
            val value = pair.substringAfter('=', "").trim()
            val gone = value.isEmpty() || value == "EXPIRED" || header.contains("Max-Age=0", ignoreCase = true)
            if (name.isEmpty() || gone) null else name to value
        }
        if (updates.isEmpty()) return
        val cookies = LinkedHashMap<String, String>()
        current.cookie.split(';').map { it.trim() }.filter { '=' in it }.forEach { cookies[it.substringBefore('=')] = it.substringAfter('=') }
        var changed = false
        for ((name, value) in updates) {
            // Only cookies of the session itself, not every tracking cookie on the way
            if (name !in cookies && !name.contains("SID") && !name.contains("PAPISID")) continue
            if (cookies[name] != value) {
                cookies[name] = value
                changed = true
            }
        }
        if (!changed) return
        val merged = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
        runCatching { prefs.edit().putString(COOKIE, encrypt(merged)).apply() }
        _auth.value = YtmAuth(merged, current.profile)
    }

    private fun load(): YtmAuth? {
        val stored = prefs.getString(COOKIE, null) ?: return null
        return runCatching { YtmAuth(decrypt(stored), profile()) }.getOrNull()
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias(ALIAS)) {
            // Never make a new key while this one exists, even if reading it fails now
            return (keyStore.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
                ?: throw IllegalStateException("The account key can't be read right now")
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        return generator.generateKey()
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.iv + cipher.doFinal(text.toByteArray())
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }

    companion object {
        private const val ALIAS = "hidara_ytm"
        private const val TRANSFORM = "AES/GCM/NoPadding"
        private const val COOKIE = "cookie"
        private const val AUTH_USER = "auth_user"
        private const val PAGE_ID = "page_id"
        private const val DATASYNC_ID = "datasync_id"
    }
}
