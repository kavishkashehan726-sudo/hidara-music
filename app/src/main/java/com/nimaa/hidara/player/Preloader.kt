package com.nimaa.hidara.player

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import com.nimaa.hidara.data.stream.StreamResolver
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Gets the songs that come next ready while the current one plays, so a skip or the end of a song starts
 * at once. How much depends on the connection:
 *  - strong (unmetered, or fast): the next one to three songs are found and the first stretch of each is
 *    downloaded into the audio cache;
 *  - weak or metered: only the next song's address is found (a small request, so it still starts quickly);
 *  - Data Saver on: only that address too, never the audio.
 * Nothing here ever delays the song that's playing: it starts a few seconds after a song begins, and is
 * dropped the moment the queue changes.
 */
@UnstableApi
class Preloader(
    private val context: Context,
    private val scope: CoroutineScope,
    private val player: () -> Player,
    private val resolver: StreamResolver,
    private val sources: HidaraDataSourceFactory,
) {
    private var job: Job? = null

    /** The queue or the current song changed: look again at what's next. */
    fun refresh() {
        job?.cancel()
        job = scope.launch(Dispatchers.IO) {
            // Let the current song get going first
            delay(SETTLE_MS)
            // Only while music is meant to be playing: opening the app on a paused queue fetches nothing
            if (!withContext(Dispatchers.Main) { player().playWhenReady }) return@launch
            val connection = connection()
            val ids = runCatching { upcoming(connection.songs) }.getOrElse { return@launch }
            for ((i, id) in ids.withIndex()) {
                coroutineContext.ensureActive()
                runCatching {
                    // The address is always worth having; the audio only when the connection is good
                    resolver.resolveBlocking(id)
                    android.util.Log.i("hidara", "preload $id (${if (connection.audio) "audio" else "address only"})")
                    if (connection.audio) {
                        var writer: androidx.media3.datasource.cache.CacheWriter? = null
                        // The queue changed under it: stop downloading at once, don't finish the stretch
                        val stopper = coroutineContext[Job]?.invokeOnCompletion { writer?.cancel() }
                        try {
                            sources.warm(id, if (i == 0) FIRST_BYTES else NEXT_BYTES) { writer = it }
                        } finally {
                            stopper?.dispose()
                        }
                    }
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
    }

    /** Video ids of the next [count] songs in play order, for songs from YouTube only. */
    private suspend fun upcoming(count: Int): List<String> = withContext(Dispatchers.Main) {
        val p = player()
        val timeline = p.currentTimeline
        if (timeline.isEmpty) return@withContext emptyList()
        val ids = mutableListOf<String>()
        var index = p.currentMediaItemIndex
        if (index !in 0 until timeline.windowCount) return@withContext emptyList()
        for (step in 0 until count) {
            index = timeline.getNextWindowIndex(index, p.repeatMode, p.shuffleModeEnabled)
            // The end of the queue (or back round to this song): nothing further to get ready
            if (index == androidx.media3.common.C.INDEX_UNSET || index == p.currentMediaItemIndex) break
            val song = MediaItems.toSong(p.getMediaItemAt(index))
            if (!song.isLocalFile && song.localUri == null) ids += song.id
        }
        ids
    }

    private data class Connection(val songs: Int, val audio: Boolean)

    private fun connection(): Connection {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return Connection(1, false)
        val saver = manager.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
        val caps = manager.getNetworkCapabilities(manager.activeNetwork) ?: return Connection(1, false)
        val unmetered = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        val kbps = caps.linkDownstreamBandwidthKbps
        return when {
            saver -> Connection(1, false)
            // Wi-Fi and the like: a lot, if the link claims to be quick (0 means it didn't say)
            unmetered && (kbps == 0 || kbps >= 20_000) -> Connection(3, true)
            unmetered && kbps >= 5_000 -> Connection(2, true)
            // Mobile data that's quick enough: just the next one
            kbps >= 15_000 -> Connection(1, true)
            else -> Connection(1, false)
        }
    }

    private companion object {
        const val SETTLE_MS = 4_000L
        const val FIRST_BYTES = 1_500_000L
        const val NEXT_BYTES = 800_000L
    }
}
