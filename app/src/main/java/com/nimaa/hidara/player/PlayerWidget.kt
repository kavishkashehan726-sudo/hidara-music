package com.nimaa.hidara.player

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.view.KeyEvent
import android.widget.RemoteViews
import androidx.media3.session.MediaButtonReceiver
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import com.nimaa.hidara.MainActivity
import com.nimaa.hidara.R
import com.nimaa.hidara.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * The home-screen player: cover, song, back, play or pause, next. The buttons go to the player
 * as media keys, so they work with the app closed (play picks up the last queue).
 */
class PlayerWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val saved = saved(context)
        val playing = saved != null && PlaybackService.playing
        lastKey = null
        render(context, saved, playing, cover = lastCover.takeIf { saved?.thumbnail != null && lastCoverFor == saved.thumbnail })
        if (saved != null) scope.launch { coverOf(context, saved.thumbnail)?.let { render(context, saved, playing, it) } }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == PAUSE || action == NEXT || action == PREVIOUS) {
            // Only reaches a player that's running; with the app closed only play does anything
            PlaybackService.live?.fromWidget(action)
            return
        }
        super.onReceive(context, intent)
    }

    companion object {
        const val PAUSE = "com.nimaa.hidara.widget.PAUSE"
        const val NEXT = "com.nimaa.hidara.widget.NEXT"
        const val PREVIOUS = "com.nimaa.hidara.widget.PREVIOUS"

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        @Volatile private var lastKey: String? = null
        @Volatile private var lastCover: Bitmap? = null
        @Volatile private var lastCoverFor: String? = null

        private data class Shown(val id: String, val title: String, val artist: String, val thumbnail: String?)

        /** Called by the player whenever the song or play/pause changes. Cheap when nothing did. */
        fun update(context: Context, song: Song?, playing: Boolean) {
            val app = context.applicationContext
            val shown = song?.let { Shown(it.id, it.title, it.artistLine, it.thumbnail) }
            val key = "${shown?.id}|$playing"
            if (key == lastKey) return
            lastKey = key
            // Kept even with no widget yet, so one added later shows the last song straight away
            if (shown != null) save(app, shown)
            val manager = AppWidgetManager.getInstance(app)
            if (manager.getAppWidgetIds(ComponentName(app, PlayerWidget::class.java)).isEmpty()) return
            val cached = lastCover.takeIf { shown?.thumbnail != null && lastCoverFor == shown.thumbnail }
            render(app, shown, playing, cached)
            if (shown?.thumbnail != null && cached == null) {
                scope.launch {
                    val cover = coverOf(app, shown.thumbnail) ?: return@launch
                    if (lastKey == key) render(app, shown, playing, cover)
                }
            }
        }

        private fun render(context: Context, shown: Shown?, playing: Boolean, cover: Bitmap?) {
            val views = RemoteViews(context.packageName, R.layout.widget_player)
            views.setTextViewText(R.id.widget_title, shown?.title ?: context.getString(R.string.widget_idle))
            views.setTextViewText(R.id.widget_artist, shown?.artist?.ifBlank { null } ?: context.getString(R.string.widget_idle_sub))
            if (cover != null) {
                views.setImageViewBitmap(R.id.widget_cover, cover)
                views.setViewPadding(R.id.widget_cover, 0, 0, 0, 0)
            } else {
                views.setImageViewResource(R.id.widget_cover, R.drawable.ic_stat_hidara)
                val pad = (16 * context.resources.displayMetrics.density).toInt()
                views.setViewPadding(R.id.widget_cover, pad, pad, pad, pad)
            }
            views.setImageViewResource(R.id.widget_play, if (playing) R.drawable.ph_pause_fill else R.drawable.ph_play_fill)
            views.setContentDescription(R.id.widget_play, context.getString(if (playing) R.string.widget_pause else R.string.widget_play))
            views.setOnClickPendingIntent(R.id.widget_play, if (playing) own(context, PAUSE) else play(context))
            views.setOnClickPendingIntent(R.id.widget_prev, own(context, PREVIOUS))
            views.setOnClickPendingIntent(R.id.widget_next, own(context, NEXT))
            val open = PendingIntent.getActivity(
                context, 10,
                Intent(context, MainActivity::class.java).putExtra(MainActivity.OPEN_PLAYER, shown != null),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_root, open)
            AppWidgetManager.getInstance(context).updateAppWidget(ComponentName(context, PlayerWidget::class.java), views)
        }

        /** Play goes in as a media key: that also starts the player with the app closed, on the last queue. */
        private fun play(context: Context): PendingIntent = PendingIntent.getBroadcast(
            context, 20,
            Intent(Intent.ACTION_MEDIA_BUTTON).setClass(context, MediaButtonReceiver::class.java)
                .putExtra(Intent.EXTRA_KEY_EVENT, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private fun own(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
            context, action.hashCode(),
            Intent(action).setClass(context, PlayerWidget::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        private suspend fun coverOf(context: Context, url: String?): Bitmap? {
            url ?: return null
            if (lastCoverFor == url) lastCover?.let { return it }
            val request = ImageRequest.Builder(context).data(url).size(256).allowHardware(false).build()
            val result = runCatching { SingletonImageLoader.get(context).execute(request) }.getOrNull() as? SuccessResult ?: return null
            return runCatching { result.image.toBitmap() }.getOrNull()?.also {
                lastCover = it
                lastCoverFor = url
            }
        }

        private fun save(context: Context, shown: Shown) {
            context.getSharedPreferences("widget", Context.MODE_PRIVATE).edit()
                .putString("id", shown.id).putString("title", shown.title)
                .putString("artist", shown.artist).putString("thumbnail", shown.thumbnail)
                .apply()
        }

        private fun saved(context: Context): Shown? {
            val prefs = context.getSharedPreferences("widget", Context.MODE_PRIVATE)
            val id = prefs.getString("id", null) ?: return null
            return Shown(id, prefs.getString("title", null) ?: return null, prefs.getString("artist", "").orEmpty(), prefs.getString("thumbnail", null))
        }
    }
}
