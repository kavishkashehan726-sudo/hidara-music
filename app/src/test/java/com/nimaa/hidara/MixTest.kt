package com.nimaa.hidara

import androidx.media3.common.C
import androidx.media3.common.Timeline
import com.nimaa.hidara.data.model.AlbumRef
import com.nimaa.hidara.data.model.ArtistRef
import com.nimaa.hidara.data.model.Song
import com.nimaa.hidara.player.Mix
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MixTest {
    private fun song(id: String, album: String?) =
        Song(id = id, title = id, artists = listOf(ArtistRef("A")), album = album?.let { AlbumRef("Album", it) })

    @Test fun equalPowerStaysAsLoudAsOneSong() {
        for (i in 0..10) {
            val x = i / 10f
            val power = Mix.fadeIn(x) * Mix.fadeIn(x) + Mix.fadeOut(x) * Mix.fadeOut(x)
            assertEquals(1f, power, 0.001f)
        }
        assertEquals(0f, Mix.fadeIn(0f), 0.001f)
        assertEquals(1f, Mix.fadeIn(1f), 0.001f)
        assertEquals(1f, Mix.fadeIn(3f), 0.001f)
    }

    @Test fun crossfadeStartsExactlyAtTheWindow() {
        assertFalse(Mix.shouldStart(false, 6_001, 6_000, quietMs = 5_000, sinceBeat = 0))
        assertTrue(Mix.shouldStart(false, 6_000, 6_000, quietMs = 0, sinceBeat = null))
    }

    @Test fun autoMixStartsUnderAFadingOutro() {
        // 14 s left, 6 s fade: the outro has been quiet for 2 s, so the next song comes in now
        assertTrue(Mix.shouldStart(true, 14_000, 6_000, quietMs = 2_000, sinceBeat = null))
        // A short dip isn't an outro
        assertFalse(Mix.shouldStart(true, 14_000, 6_000, quietMs = 500, sinceBeat = null))
        // Too early for even a quiet stretch to count
        assertFalse(Mix.shouldStart(true, 30_000, 6_000, quietMs = 5_000, sinceBeat = null))
    }

    @Test fun autoMixWaitsForABeat() {
        assertFalse(Mix.shouldStart(true, 5_800, 6_000, quietMs = 0, sinceBeat = 300))
        assertTrue(Mix.shouldStart(true, 5_800, 6_000, quietMs = 0, sinceBeat = 20))
        // No beat in time: it starts anyway
        assertTrue(Mix.shouldStart(true, 4_500, 6_000, quietMs = 0, sinceBeat = null))
    }

    @Test fun albumsStaySeamless() {
        assertTrue(Mix.sameAlbum(song("a", "MPREb_1"), song("b", "MPREb_1")))
        assertFalse(Mix.sameAlbum(song("a", "MPREb_1"), song("b", "MPREb_2")))
        assertFalse(Mix.sameAlbum(song("a", null), song("b", null)))
    }

    @Test fun progressNeverLetsTheTailRunPastItsEnd() {
        // The next song is slow to start: the clock still brings the old one down by its end
        assertEquals(0.5f, Mix.progress(nextPositionMs = 0, mixMs = 6_000, elapsedMs = 3_000, leftAtStartMs = 6_000), 0.001f)
        // The next song is under way: its own position leads
        assertEquals(0.5f, Mix.progress(nextPositionMs = 3_000, mixMs = 6_000, elapsedMs = 1_000, leftAtStartMs = 20_000), 0.001f)
        assertEquals(1f, Mix.progress(9_000, 6_000, 9_000, 6_000), 0.001f)
    }

    /** Five songs that shuffle as 2, 0, 4, 1, 3. */
    private class Shuffled : Timeline() {
        private val order = intArrayOf(2, 0, 4, 1, 3)
        override fun getWindowCount() = 5
        override fun getWindow(windowIndex: Int, window: Window, defaultPositionProjectionUs: Long) = window
        override fun getPeriodCount() = 5
        override fun getPeriod(periodIndex: Int, period: Period, setIds: Boolean) = period
        override fun getIndexOfPeriod(uid: Any) = C.INDEX_UNSET
        override fun getUidOfPeriod(periodIndex: Int): Any = periodIndex
        override fun getFirstWindowIndex(shuffleModeEnabled: Boolean) = if (shuffleModeEnabled) order[0] else 0
        override fun getNextWindowIndex(windowIndex: Int, repeatMode: Int, shuffleModeEnabled: Boolean): Int {
            if (!shuffleModeEnabled) return if (windowIndex < 4) windowIndex + 1 else C.INDEX_UNSET
            val at = order.indexOf(windowIndex)
            return if (at < 4) order[at + 1] else C.INDEX_UNSET
        }
    }

    @Test fun shuffleOrderIsCopied() {
        assertArrayEquals(intArrayOf(2, 0, 4, 1, 3), Mix.shuffledOrder(Shuffled()))
        assertEquals(null, Mix.shuffledOrder(Timeline.EMPTY))
    }
}
