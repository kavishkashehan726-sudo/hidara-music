package com.nimaa.hidara.data.cloud

import android.content.Context
import android.os.Build
import com.nimaa.hidara.data.db.SongEntity
import com.nimaa.hidara.data.model.Song
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Carry on where another device left off. While signed in, this phone tells the account what
 * it's playing (on a new song, on pause, and every 30 seconds while playing); when the app comes
 * to the front it asks what the account's latest device played, and offers to continue that
 * when it was another device, in the last 12 hours.
 */
class Handoff(context: Context, private val scope: CoroutineScope, private val account: CloudAccount, private val api: CloudApi) {
    /** Another device's song, ready to continue here. */
    data class Offer(val deviceName: String, val kind: String, val song: Song, val positionMs: Long, val at: Long)

    private val prefs = context.getSharedPreferences("handoff", Context.MODE_PRIVATE)

    /** This install's own id, so the phone never offers to continue itself. */
    val deviceId: String = prefs.getString("device", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("device", it).apply()
    }

    private val deviceName: String = run {
        val named = runCatching { android.provider.Settings.Global.getString(context.contentResolver, "device_name") }.getOrNull()
        named?.takeIf { it.isNotBlank() } ?: Build.MODEL.orEmpty().ifBlank { "Android phone" }
    }.take(60)

    private val _offer = MutableStateFlow<Offer?>(null)
    val offer: StateFlow<Offer?> = _offer.asStateFlow()

    @Volatile private var pending: JsonObject? = null
    private var pushing: Job? = null
    @Volatile private var lastPush = 0L

    /** Tell the account what's playing here. Cheap to call often: sends are spaced out and the latest wins. */
    fun push(song: Song, positionMs: Long, playing: Boolean) {
        if (!account.signedIn || song.isLocalFile) return
        pending = buildJsonObject {
            put("device", buildJsonObject {
                put("id", deviceId)
                put("name", deviceName)
                put("kind", "android")
            })
            put("song", buildJsonObject {
                put("id", song.id)
                put("data", songData(SongEntity.of(song)))
            })
            put("positionMs", positionMs.coerceAtLeast(0))
            put("playing", playing)
            put("at", System.currentTimeMillis())
        }
        // What's playing here is newer than any offer from elsewhere
        _offer.value = null
        if (pushing?.isActive == true) return
        pushing = scope.launch(Dispatchers.IO) {
            val wait = lastPush + MIN_GAP_MS - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            val body = pending ?: return@launch
            pending = null
            lastPush = System.currentTimeMillis()
            val token = account.token ?: return@launch
            runCatching { api.putHandoff(token, body) }
        }
    }

    /** Ask the account what was playing elsewhere. [playingHere] = something is playing on this phone now. */
    fun check(playingHere: Boolean) {
        if (!account.signedIn) {
            _offer.value = null
            return
        }
        scope.launch(Dispatchers.IO) {
            val token = account.token ?: return@launch
            val remote = runCatching { api.getHandoff(token) }.getOrNull()
            _offer.value = remote?.let { parse(it, playingHere) }
        }
    }

    /** The person said no to this one; it isn't offered again (a newer one from that device still is). */
    fun dismiss() {
        _offer.value?.let { prefs.edit().putLong("dismissed", it.at).apply() }
        _offer.value = null
    }

    internal fun parse(remote: JsonObject, playingHere: Boolean, now: Long = System.currentTimeMillis()): Offer? {
        val device = remote["device"] as? JsonObject ?: return null
        if (device.text("id") == deviceId) return null
        val at = remote.long("at") ?: return null
        if (now - at > FRESH_MS || at <= prefs.getLong("dismissed", 0)) return null
        if (playingHere) return null
        val song = (remote["song"] as? JsonObject)?.let(::songFromSync)?.toSong() ?: return null
        return Offer(
            deviceName = device.text("name").orEmpty().ifBlank { "your other device" },
            kind = device.text("kind").orEmpty(),
            song = song,
            positionMs = remote.long("positionMs") ?: 0,
            at = at,
        )
    }

    private companion object {
        const val MIN_GAP_MS = 8_000L
        const val FRESH_MS = 12 * 3_600_000L
    }
}
