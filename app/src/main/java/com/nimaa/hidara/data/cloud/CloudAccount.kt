package com.nimaa.hidara.data.cloud

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Who is signed in to hidara, kept on this phone. The session token is sealed
 * with a key that stays in the Android Keystore, like the YouTube Music session
 * is; the profile beside it is only what the screens show.
 *
 * Signed out is a perfectly good state: everything works without an account, it
 * just stays on this phone.
 */
class CloudAccount(context: Context, private val api: CloudApi) {
    private val prefs = context.getSharedPreferences("cloud", Context.MODE_PRIVATE)

    private val _profile = MutableStateFlow(readProfile())
    val profile: StateFlow<Profile?> = _profile.asStateFlow()

    /** Set once the account screens have been shown (or skipped), so they don't greet someone twice. */
    val offered: Boolean get() = prefs.getBoolean("offered", false)

    val token: String? get() = prefs.getString("token", null)?.let { runCatching { open(it) }.getOrNull() }

    val signedIn: Boolean get() = _profile.value != null && token != null

    private val device: String get() = "${Build.MANUFACTURER} ${Build.MODEL}".trim()

    fun markOffered() {
        prefs.edit().putBoolean("offered", true).apply()
    }

    suspend fun signUp(email: String, password: String, name: String): String? =
        adopt(api.signUp(email.trim(), password, name.trim(), device))

    suspend fun signIn(email: String, password: String) {
        adopt(api.signIn(email.trim(), password, device))
    }

    /** A new password by the recovery code; the answer is the new code to keep. */
    suspend fun recover(email: String, code: String, password: String): String? =
        adopt(api.recover(email.trim(), code, password, device))

    private fun adopt(granted: Granted): String? {
        // A different account than before on this phone starts its sync from scratch
        if (prefs.getString("lastUser", null) != granted.profile.id) prefs.edit().remove("cursor").apply()
        prefs.edit()
            .putString("token", seal(granted.token))
            .putString("lastUser", granted.profile.id)
            .putBoolean("offered", true)
            .commit()
        store(granted.profile)
        return granted.recoveryCode
    }

    /** Pulls the latest of the profile, e.g. after another device changed it. A failure leaves what's shown as it is. */
    suspend fun refresh() {
        val token = token ?: return
        runCatching { api.me(token) }
            .onSuccess(::store)
            .onFailure { if (it is CloudException && it.status == 401) endSession() }
    }

    suspend fun update(
        name: String? = null, bio: String? = null, ytmName: String? = null, clearYtm: Boolean = false,
        handle: String? = null, activityVis: String? = null, wrappedVis: String? = null,
    ) {
        val token = token ?: throw CloudException("Sign in first.", 401)
        store(api.update(token, name, bio, ytmName, clearYtm, handle, activityVis, wrappedVis))
    }

    suspend fun setAvatar(bytes: ByteArray, type: String) {
        val token = token ?: throw CloudException("Sign in first.", 401)
        store(api.putAvatar(token, bytes, type))
    }

    suspend fun removeAvatar() {
        val token = token ?: throw CloudException("Sign in first.", 401)
        store(api.removeAvatar(token))
    }

    suspend fun changePassword(current: String, next: String) {
        val token = token ?: throw CloudException("Sign in first.", 401)
        api.changePassword(token, current, next)
    }

    suspend fun signOut() {
        token?.let { api.signOut(it) }
        endSession()
    }

    suspend fun delete(password: String) {
        val token = token ?: throw CloudException("Sign in first.", 401)
        api.deleteAccount(token, password)
        endSession()
        prefs.edit().remove("lastUser").remove("cursor").apply()
    }

    suspend fun export(): String {
        val token = token ?: throw CloudException("Sign in first.", 401)
        return api.exportAll(token)
    }

    /** Where the last sync got to, for asking the server only what's new. */
    var cursor: Long
        get() = prefs.getLong("cursor", 0)
        set(value) = prefs.edit().putLong("cursor", value).apply()

    var lastSyncAt: Long
        get() = prefs.getLong("syncedAt", 0)
        set(value) = prefs.edit().putLong("syncedAt", value).apply()

    private fun endSession() {
        prefs.edit().remove("token").remove("profile").apply()
        _profile.value = null
    }

    private fun store(profile: Profile) {
        // Kept as JSON: the old one-field-a-line form turned a bio's line breaks into spaces
        val json = org.json.JSONObject()
            .put("id", profile.id).put("email", profile.email).put("name", profile.name).put("bio", profile.bio)
            .put("ytmName", profile.ytmName ?: org.json.JSONObject.NULL).put("avatarVersion", profile.avatarVersion)
            .put("createdAt", profile.createdAt).put("handle", profile.handle ?: org.json.JSONObject.NULL)
            .put("activityVis", profile.activityVis).put("wrappedVis", profile.wrappedVis)
            .put("badge", profile.badge ?: org.json.JSONObject.NULL).put("suspended", profile.suspended)
            .put("mutedUntil", profile.mutedUntil ?: org.json.JSONObject.NULL)
        prefs.edit().putString("profile", json.toString()).apply()
        _profile.value = profile
    }

    private fun readProfile(): Profile? {
        val stored = prefs.getString("profile", null) ?: return null
        if (!prefs.contains("token")) return null
        return runCatching {
            if (stored.startsWith("{")) {
                val json = org.json.JSONObject(stored)
                fun opt(key: String) = if (json.isNull(key) || !json.has(key)) null else json.optString(key).ifEmpty { null }
                Profile(
                    json.getString("id"), json.getString("email"), json.getString("name"), json.optString("bio"),
                    opt("ytmName"), json.optInt("avatarVersion"),
                    createdAt = json.optLong("createdAt"),
                    handle = opt("handle"),
                    activityVis = opt("activityVis") ?: "friends",
                    wrappedVis = opt("wrappedVis") ?: "friends",
                    badge = opt("badge"),
                    suspended = json.optBoolean("suspended"),
                    mutedUntil = opt("mutedUntil")?.toLongOrNull(),
                )
            } else {
                // Kept by 0.9.x: one field to a line
                val lines = stored.split(Char(10))
                Profile(lines[0], lines[1], lines[2], lines[3], lines[4].ifEmpty { null }, lines[5].toIntOrNull() ?: 0)
            }
        }.getOrNull()
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias(ALIAS)) {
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

    private fun seal(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun open(stored: String): String {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }

    private companion object {
        const val ALIAS = "hidara_cloud"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}
