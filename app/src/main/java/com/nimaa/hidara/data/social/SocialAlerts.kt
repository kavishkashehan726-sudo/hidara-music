package com.nimaa.hidara.data.social

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nimaa.hidara.HidaraApp
import com.nimaa.hidara.MainActivity
import com.nimaa.hidara.R
import com.nimaa.hidara.graph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.util.concurrent.TimeUnit

/**
 * Notifications for chat, only for what's meant for this person: a private message, or a
 * community message that mentions them, answers them, or mentions everyone. Never the rest
 * of the community. Each kind can be turned off in Friends settings.
 *
 * With hidara open or playing, the live connection brings them at once. With it closed, a
 * check every 15 minutes asks the server what came in (there is no push service).
 */
class SocialAlerts(private val context: Context) {
    private val prefs = context.getSharedPreferences("social_alerts", Context.MODE_PRIVATE)

    data class Settings(
        val privateMessages: Boolean = true,
        val mentions: Boolean = true,
        val everyone: Boolean = true,
        val replies: Boolean = true,
        val preview: Boolean = true,
    )

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    /** The chat on screen right now, which never notifies. */
    val openConv = MutableStateFlow<String?>(null)

    private fun read() = Settings(
        privateMessages = prefs.getBoolean("dms", true),
        mentions = prefs.getBoolean("mentions", true),
        everyone = prefs.getBoolean("everyone", true),
        replies = prefs.getBoolean("replies", true),
        preview = prefs.getBoolean("preview", true),
    )

    fun update(change: (Settings) -> Settings) {
        val next = change(_settings.value)
        prefs.edit()
            .putBoolean("dms", next.privateMessages).putBoolean("mentions", next.mentions)
            .putBoolean("everyone", next.everyone).putBoolean("replies", next.replies).putBoolean("preview", next.preview)
            .apply()
        _settings.value = next
    }

    /** Messages newer than this were not yet considered; nothing older ever notifies. */
    private var since: Long
        get() = prefs.getLong("since", 0L).takeIf { it > 0 } ?: System.currentTimeMillis().also { since = it }
        set(value) = prefs.edit().putLong("since", value).apply()

    val checkedSince: Long get() = since

    /** Asked once, the first time a chat opens, whether hidara may notify (Android 13 and later). */
    var askedPermission: Boolean
        get() = prefs.getBoolean("asked", false)
        set(value) = prefs.edit().putBoolean("asked", value).apply()

    /** Why a message should notify, or null. */
    private fun reason(m: ChatEntity, me: String): Int? {
        if (m.senderId == me || m.state != ChatEntity.SENT) return null
        val s = _settings.value
        if (m.conv.startsWith("dm:")) return if (s.privateMessages) R.string.soc_alert_dm else null
        val mentions = m.mentions?.let { runCatching { Json.parseToJsonElement(it) as JsonObject }.getOrNull() }
        val ids = (mentions?.get("ids") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty()
        if (me in ids) return if (s.mentions) R.string.soc_alert_mention else null
        val repliedTo = m.reply?.let { runCatching { ((Json.parseToJsonElement(it) as JsonObject)["from"] as? JsonObject)?.get("id") }.getOrNull() }
        if ((repliedTo as? JsonPrimitive)?.content == me) return if (s.replies) R.string.soc_alert_reply else null
        if ((mentions?.get("all") as? JsonPrimitive)?.booleanOrNull == true) return if (s.everyone) R.string.soc_alert_everyone else null
        return null
    }

    /** Considers new messages: notifies for those meant for this person, at most once each. */
    fun consider(messages: List<ChatEntity>, me: String) {
        val after = since
        val fresh = messages.filter { it.at > after }
        if (fresh.isEmpty()) return
        since = fresh.maxOf { it.at }
        val visible = HidaraApp.visible.value
        for (m in fresh.sortedBy { it.at }) {
            val why = reason(m, me) ?: continue
            if (visible && openConv.value == m.conv) continue
            post(m, why)
        }
    }

    @SuppressLint("MissingPermission")
    private fun post(m: ChatEntity, why: Int) {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val dm = m.conv.startsWith("dm:")
        val channel = if (dm) CHANNEL_DM else CHANNEL_MENTION
        val system = context.getSystemService(NotificationManager::class.java)
        system.createNotificationChannel(
            NotificationChannel(CHANNEL_DM, context.getString(R.string.channel_private_messages), NotificationManager.IMPORTANCE_HIGH),
        )
        system.createNotificationChannel(
            NotificationChannel(CHANNEL_MENTION, context.getString(R.string.channel_mentions), NotificationManager.IMPORTANCE_HIGH),
        )
        val title = if (dm) m.senderName else context.getString(R.string.soc_alert_in_channel, m.senderName, m.conv.removePrefix("ch:"))
        val words = when {
            !_settings.value.preview -> context.getString(why)
            m.kind == "voice" -> context.getString(R.string.soc_voice_message)
            m.body.isNotEmpty() -> m.body
            m.song != null -> context.getString(R.string.soc_alert_song)
            else -> context.getString(why)
        }
        val tap = PendingIntent.getActivity(
            context, m.conv.hashCode(),
            Intent(context, MainActivity::class.java).putExtra(MainActivity.OPEN_CONV, m.conv).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_hidara)
            .setContentTitle(title)
            .setContentText(words)
            .setStyle(NotificationCompat.BigTextStyle().bigText(words))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setGroup(m.conv)
            .setWhen(m.at)
            .setAutoCancel(true)
            .setContentIntent(tap)
            .build()
        manager.notify(m.conv, 1, notification)
    }

    /** The chat was opened: its notification goes. */
    fun clear(conv: String) {
        NotificationManagerCompat.from(context).cancel(conv, 1)
    }

    companion object {
        const val CHANNEL_DM = "social_dm"
        const val CHANNEL_MENTION = "social_mention"
        private const val WORK = "social-check"

        /** The 15-minute check while hidara is closed. Started once per launch; the system keeps it going. */
        fun schedule(context: Context) {
            val work = PeriodicWorkRequestBuilder<SocialCheckWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, work)
        }
    }
}

/** Asks the server for private messages and mentions that came in while hidara was closed. */
class SocialCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        runCatching { applicationContext.graph.social.checkForAlerts() }
        return Result.success()
    }
}
