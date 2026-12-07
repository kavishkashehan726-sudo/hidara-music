package com.nimaa.hidara.player

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import com.nimaa.hidara.data.model.Song
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The decisions behind Crossfade and AutoMix, kept apart from the player so they can be
 * checked on their own.
 */
object Mix {
    /** AutoMix looks this far past the fade length for an outro that's already fading. */
    const val LOOK_AHEAD_MS = 16_000L

    /** How long the music has to stay well under its own loudness to count as an outro. */
    const val OUTRO_QUIET_MS = 1_200L

    /** A beat counts as "now" for this long after it's heard. */
    private const val ON_BEAT_MS = 70L

    /** AutoMix waits at most this long past the fade point for a beat to start on. */
    private const val BEAT_WAIT_MS = 1_500L

    /** Equal-power curves: two songs mixed at any point sound as loud as one. */
    fun fadeIn(x: Float): Float = sin(x.coerceIn(0f, 1f) * PI / 2).toFloat()
    fun fadeOut(x: Float): Float = cos(x.coerceIn(0f, 1f) * PI / 2).toFloat()

    /** Back-to-back songs from one album flow into each other, so AutoMix leaves them seamless. */
    fun sameAlbum(a: Song, b: Song): Boolean {
        val id = a.album?.id ?: return false
        return id == b.album?.id
    }

    /**
     * Whether to start mixing into the next song now; asked every 50 ms near the end.
     *
     * @param remaining ms left of this song
     * @param window the fade length the person chose
     * @param quietMs how long this song has been heard well under its own loudness (0 if not)
     * @param sinceBeat ms since the last bass hit was heard, or null if none recently
     */
    fun shouldStart(autoMix: Boolean, remaining: Long, window: Long, quietMs: Long, sinceBeat: Long?): Boolean {
        if (remaining <= 0) return false
        if (!autoMix) return remaining <= window
        // The outro is fading out (or it's trailing silence): bring the next song in under it
        if (quietMs >= OUTRO_QUIET_MS && remaining <= window + LOOK_AHEAD_MS) return true
        if (remaining > window) return false
        // On the beat, or once it's clear no beat is coming
        if (sinceBeat != null && sinceBeat in 0..ON_BEAT_MS) return true
        return remaining <= window - BEAT_WAIT_MS || remaining <= 600
    }

    /**
     * How far along the handover is, 0..1: the next song's own progress through the mix,
     * or the clock against what was left of this one, whichever is further. The clock
     * keeps the old song from being cut off loud when the next one is slow to start.
     */
    fun progress(nextPositionMs: Long, mixMs: Long, elapsedMs: Long, leftAtStartMs: Long): Float {
        val byNext = if (mixMs > 0) nextPositionMs.toFloat() / mixMs else 1f
        val byClock = if (leftAtStartMs > 0) elapsedMs.toFloat() / leftAtStartMs else 1f
        return maxOf(byNext, byClock).coerceIn(0f, 1f)
    }

    /** The order shuffle plays [timeline] in, so the player taking over shuffles the same way. */
    fun shuffledOrder(timeline: Timeline): IntArray? {
        if (timeline.isEmpty) return null
        val order = ArrayList<Int>(timeline.windowCount)
        var i = timeline.getFirstWindowIndex(true)
        while (i != C.INDEX_UNSET && order.size < timeline.windowCount) {
            order += i
            i = timeline.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
        }
        return order.toIntArray().takeIf { it.size == timeline.windowCount }
    }
}
