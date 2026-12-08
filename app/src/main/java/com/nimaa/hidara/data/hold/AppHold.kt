package com.nimaa.hidara.data.hold

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.nimaa.hidara.BuildConfig
import com.nimaa.hidara.HidaraApp
import com.nimaa.hidara.MainActivity
import com.nimaa.hidara.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/** What hidara shows while it's switched off: the owner's words (both may be empty) and until when. */
data class Hold(val title: String, val message: String, val until: Long?)

/**
 * The owner's switch: hidara can be turned off from the admin panel for a while or until it's
 * turned back on. It comes with every update check (android.json carries it), from the live
 * connection the moment it changes, and from hold.json for builds that don't update themselves.
 * Once seen it's kept, so hidara stays off offline too, until the server says otherwise or the
 * time runs out.
 */
class AppHold(private val app: Application, private val http: OkHttpClient, private val scope: CoroutineScope) {
    private data class Value(
        val off: Boolean,
        val until: Long,
        val title: String,
        val message: String,
        val android: Boolean,
        val upTo: String,
        val at: Long,
    )

    private val store = app.getSharedPreferences("hold", Context.MODE_PRIVATE)
    private var value: Value? = store.getString(KEY, null)?.let { runCatching { parse(Json.parseToJsonElement(it)) }.getOrNull() }

    private val _active = MutableStateFlow(activeNow())
    /** The screen to show, or null while hidara runs. */
    val active: StateFlow<Hold?> = _active

    init {
        // A time limit runs out on its own, even offline
        scope.launch {
            while (true) {
                delay(30_000)
                refresh()
            }
        }
    }

    /** A hold as the server sent it: the "hold" part of android.json, the live event, or hold.json. */
    fun take(raw: JsonElement?) {
        val next = raw?.let { runCatching { parse(it) }.getOrNull() } ?: return
        val before = value
        // An older word never overrides a newer one
        if (before != null && next.at > 0 && before.at > 0 && next.at < before.at) return
        value = next
        store.edit { putString(KEY, raw.toString()) }
        refresh()
        val now = _active.value
        if (now != null && (now.title.isNotBlank() || now.message.isNotBlank()) && !HidaraApp.visible.value &&
            store.getLong(NOTIFIED, 0) != next.at
        ) {
            store.edit { putLong(NOTIFIED, next.at) }
            notify(now)
        }
        if (now == null) NotificationManagerCompat.from(app).cancel(NOTE)
    }

    /** For builds that don't check for updates (staging, store builds): hold.json now and then. */
    fun watchAlone() {
        scope.launch {
            while (true) {
                if (HidaraApp.visible.value) fetchAlone()
                delay(5 * 60_000L)
            }
        }
    }

    suspend fun fetchAlone() = withContext(Dispatchers.IO) {
        runCatching {
            // Test copies ask their own account server (its /v1/hold), never the real switch
            val url = if (BuildConfig.STAGING) com.nimaa.hidara.data.cloud.CloudApi.BASE + "/v1/hold" else HOLD_URL
            val request = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
            http.newCall(request).execute().use { r ->
                if (!r.isSuccessful) return@use
                val body = Json.parseToJsonElement(r.body.string())
                take((body as? JsonObject)?.get("hold") ?: body)
            }
        }.onFailure { Log.i(TAG, "hold.json: $it") }
    }

    private fun refresh() {
        val next = activeNow()
        if (next != _active.value) _active.value = next
    }

    private fun activeNow(): Hold? {
        val v = value ?: return null
        if (!v.off || !v.android) return null
        if (v.until > 0 && v.until <= System.currentTimeMillis()) return null
        if (v.upTo.isNotBlank() && older(v.upTo, BuildConfig.VERSION_NAME)) return null
        return Hold(v.title, v.message, v.until.takeIf { it > 0 })
    }

    private fun parse(e: JsonElement): Value {
        val o = e as JsonObject
        fun s(k: String, n: Int) = o[k]?.let { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }.orEmpty().take(n)
        fun b(k: String, default: Boolean) = o[k]?.let { runCatching { it.jsonPrimitive.booleanOrNull }.getOrNull() } ?: default
        fun l(k: String) = o[k]?.let { runCatching { it.jsonPrimitive.longOrNull }.getOrNull() } ?: 0L
        return Value(b("off", false), l("until"), s("title", 80), s("message", 600), b("android", true), s("upTo", 20), l("at"))
    }

    private fun notify(hold: Hold) {
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val system = app.getSystemService(NotificationManager::class.java) ?: return
        system.createNotificationChannel(
            NotificationChannel(CHANNEL, app.getString(R.string.channel_from_hidara), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open = PendingIntent.getActivity(
            app, NOTE, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val note = NotificationCompat.Builder(app, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_hidara)
            .setContentTitle(hold.title.ifBlank { "hidara" })
            .setContentText(hold.message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(hold.message))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(app).notify(NOTE, note) }
    }

    companion object {
        private const val TAG = "hidara-hold"
        private const val KEY = "hold"
        private const val NOTIFIED = "notified_at"
        private const val CHANNEL = "from-hidara"
        private const val NOTE = 7101
        const val HOLD_URL = "https://hidara-updates.drv0id.workers.dev/hold.json"

        /** Whether version [a] is older than [b] ("0.14.0" < "0.15.0"). */
        fun older(a: String, b: String): Boolean {
            val pa = a.split('.').map { it.toIntOrNull() ?: 0 }
            val pb = b.split('.').map { it.substringBefore('-').toIntOrNull() ?: 0 }
            for (i in 0 until 3) {
                val x = pa.getOrElse(i) { 0 }
                val y = pb.getOrElse(i) { 0 }
                if (x != y) return x < y
            }
            return false
        }
    }
}
