package com.nimaa.hidara.player

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.nimaa.hidara.data.model.Song
import com.nimaa.hidara.graph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One row of the play queue as the screens see it. */
data class QueueEntry(val index: Int, val song: Song, val autoplay: Boolean, val uid: String)

/**
 * The screens' handle on the playback service: a media controller plus state
 * flows of what's playing, so Compose can draw from them.
 */
@UnstableApi
class PlayerConnection(private val context: Context) {
    private var controller: MediaController? = null
    private var pending = mutableListOf<(MediaController) -> Unit>()

    private val _current = MutableStateFlow<Song?>(null)
    val current: StateFlow<Song?> = _current.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _buffering = MutableStateFlow(false)
    val buffering: StateFlow<Boolean> = _buffering.asStateFlow()

    private val _queue = MutableStateFlow<List<QueueEntry>>(emptyList())
    val queue: StateFlow<List<QueueEntry>> = _queue.asStateFlow()

    private val _index = MutableStateFlow(-1)
    val index: StateFlow<Int> = _index.asStateFlow()

    private val _shuffle = MutableStateFlow(false)
    val shuffle: StateFlow<Boolean> = _shuffle.asStateFlow()

    private val _repeat = MutableStateFlow(Player.REPEAT_MODE_OFF)
    val repeat: StateFlow<Int> = _repeat.asStateFlow()

    private val _duration = MutableStateFlow(0L)
    val duration: StateFlow<Long> = _duration.asStateFlow()

    val position: Long get() = controller?.currentPosition ?: 0L

    /** Playback speed (1 = normal), for clocks that run between position readings. */
    val speed: Float get() = controller?.playbackParameters?.speed ?: 1f

    /**
     * Counts seeks, skips and restarts: anything after which the position may
     * legitimately go backwards. Clocks that smooth the position watch it.
     */
    @Volatile
    var jumps: Int = 0
        private set
    val buffered: Long get() = controller?.bufferedPosition ?: 0L

    fun connect() {
        if (controller != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(listener)
            refresh(c)
            pending.forEach { it(c) }
            pending.clear()
        }, ContextCompat.getMainExecutor(context))
    }

    fun release() {
        controller?.release()
        controller = null
    }

    private fun withController(action: (MediaController) -> Unit) {
        val c = controller
        if (c != null) action(c) else {
            pending += action
            connect()
        }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh(player)

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            jumps++
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            jumps++
        }
    }

    private fun refresh(p: Player) {
        _current.value = p.currentMediaItem?.let(MediaItems::toSong)
        _isPlaying.value = p.isPlaying
        _buffering.value = p.playbackState == Player.STATE_BUFFERING
        _index.value = p.currentMediaItemIndex
        _shuffle.value = p.shuffleModeEnabled
        _repeat.value = p.repeatMode
        _duration.value = p.duration.takeIf { it > 0 } ?: (_current.value?.durationMs ?: 0L)
        // Keys that survive reordering: the id, plus which copy of it this is
        val seen = HashMap<String, Int>()
        _queue.value = (0 until p.mediaItemCount).map { i ->
            val item: MediaItem = p.getMediaItemAt(i)
            val copy = seen.merge(item.mediaId, 1, Int::plus)!!
            QueueEntry(i, MediaItems.toSong(item), MediaItems.isAutoplay(item), "${item.mediaId}#$copy")
        }
    }

    // Commands

    /** Replace the queue with [songs] and play from [start]. [source] names where they came from. */
    fun play(songs: List<Song>, start: Int = 0, source: String? = null, shuffle: Boolean = false, startMs: Long = 0) {
        if (songs.isEmpty()) return
        PlayerHub.source.value = source
        withController { c ->
            c.shuffleModeEnabled = shuffle
            val first = if (shuffle) songs.indices.random() else start.coerceIn(0, songs.size - 1)
            c.setMediaItems(songs.map { MediaItems.of(it) }, first, startMs.coerceAtLeast(0))
            c.prepare()
            c.play()
        }
    }

    /** Start a radio: this song, then YouTube Music's endless mix that follows from it. */
    fun radio(song: Song) = play(listOf(song), source = null)

    fun playNext(songs: List<Song>) = withController { c ->
        if (c.mediaItemCount == 0) return@withController play(songs)
        c.addMediaItems(c.currentMediaItemIndex + 1, songs.map { MediaItems.of(it) })
    }

    fun addToQueue(songs: List<Song>) = withController { c ->
        if (c.mediaItemCount == 0) return@withController play(songs)
        // Before the autoplay songs, after anything chosen
        val firstAuto = (c.currentMediaItemIndex + 1 until c.mediaItemCount)
            .firstOrNull { MediaItems.isAutoplay(c.getMediaItemAt(it)) } ?: c.mediaItemCount
        c.addMediaItems(firstAuto, songs.map { MediaItems.of(it) })
    }

    fun toggle() = withController { c -> if (c.isPlaying) c.pause() else c.play() }

    /** After a problem: forget what failed and try the current song again. */
    fun retry() {
        context.graph.streams.reset()
        PlayerHub.problem.value = null
        PlayerHub.problemNeedsAccount.value = false
        withController { c ->
            c.prepare()
            c.play()
        }
    }
    fun pause() = withController { it.pause() }
    fun next() = withController { it.seekToNextMediaItem() }
    fun previous() = withController { c -> if (c.currentPosition > 4_000) c.seekTo(0) else c.seekToPreviousMediaItem() }
    fun seekTo(ms: Long) = withController { it.seekTo(ms) }
    fun skipTo(index: Int) = withController { c ->
        c.seekTo(index, 0)
        c.play()
    }
    fun move(from: Int, to: Int) = withController { it.moveMediaItem(from, to) }
    fun remove(index: Int) = withController { it.removeMediaItem(index) }

    /** Clear everything after the current song. */
    fun clearUpNext() = withController { c ->
        if (c.currentMediaItemIndex + 1 < c.mediaItemCount) c.removeMediaItems(c.currentMediaItemIndex + 1, c.mediaItemCount)
    }

    /** Mix up what's coming: the songs picked for later change places; autoplay's songs stay last. */
    fun shuffleUpNext() = withController { c ->
        val from = c.currentMediaItemIndex + 1
        if (from >= c.mediaItemCount) return@withController
        val rest = (from until c.mediaItemCount).map { c.getMediaItemAt(it) }
        val (auto, chosen) = rest.partition { MediaItems.isAutoplay(it) }
        val mixed = if (chosen.size > 1) chosen.shuffled() else auto.shuffled()
        c.removeMediaItems(from, c.mediaItemCount)
        c.addMediaItems(from, if (chosen.size > 1) mixed + auto else chosen + mixed)
    }

    fun toggleShuffle() = withController { it.shuffleModeEnabled = !it.shuffleModeEnabled }

    fun cycleRepeat() = withController { c ->
        c.repeatMode = when (c.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
    }
}
