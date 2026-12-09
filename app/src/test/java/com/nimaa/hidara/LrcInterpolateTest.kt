package com.nimaa.hidara

import com.nimaa.hidara.data.lyrics.Lrc
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LrcInterpolateTest {
    @Test
    fun aLineFillsItsSlotRatherThanRacingAhead() {
        // A Sinhala line timed only as a whole, five seconds until the next
        val words = Lrc.interpolate("මම ඔයාට ආදරය කරනවා", 10_000, 15_000)
        assertEquals(4, words.size)
        // The last word ends just before the next line, not two seconds early
        assertTrue("ended at ${words.last().end}", words.last().end in 14_500..15_000)
    }

    @Test
    fun aLongGapAfterIsNotCrawledAcross() {
        val words = Lrc.interpolate("Oh", 10_000, 30_000)
        assertTrue("ended at ${words.last().end}", words.last().end < 12_000)
    }

    @Test
    fun otherScriptsCountTheirSyllables() {
        assertEquals(4, Lrc.syllables("ආදරය"))
        assertEquals(2, Lrc.syllables("любовь"))
        assertEquals(2, Lrc.syllables("hello"))
    }
}
