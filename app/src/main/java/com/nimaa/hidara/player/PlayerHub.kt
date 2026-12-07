package com.nimaa.hidara.player

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * What the playback service shares with the screens beyond play/pause and the
 * queue (which travel through the media session): where playback came from,
 * the sleep timer, the beat, problems. The service and the UI live in the
 * same process, so a few state flows are all it takes.
 */
object PlayerHub {
    /** "Playing from …" line for Now Playing, e.g. an album or playlist name. */
    val source = MutableStateFlow<String?>(null)

    /** Wall-clock time a sleep timer pauses at, or null. */
    val sleepAt = MutableStateFlow<Long?>(null)

    /** Pause when the current song ends. */
    val sleepAtSongEnd = MutableStateFlow(false)

    /** Elapsed-realtime of the last bass hit the listener heard; drives the cover's pulse. */
    val pulse = MutableStateFlow(0L)

    /** A plain-words problem with playback, shown until the next song starts. */
    val problem = MutableStateFlow<String?>(null)

    /** The problem is YouTube's bot check and connecting YouTube Music may get past it. */
    val problemNeedsAccount = MutableStateFlow(false)

    /** Playback stopped on the bot check; Retry may get through (after switching VPN server, say). */
    val problemCanRetry = MutableStateFlow(false)

    /** The format really playing, for the quality badge; null until audio starts. */
    val quality = MutableStateFlow<AudioQuality?>(null)

    /** How loud the current song is next to YouTube's target, as applied (dB), for Settings. */
    val levelling = MutableStateFlow<Float?>(null)
}
