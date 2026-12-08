package com.nimaa.hidara

import com.nimaa.hidara.data.stream.selectBestSaavnStream
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which JioSaavn rendition is streamed: the best for High, no more than the quality allows otherwise. */
class SaavnRenditionTest {
    private val url = "https://aac.saavncdn.com/123/abc_160.mp4"

    @Test
    fun theBestWhenThereIsNoCeiling() {
        val stream = selectBestSaavnStream(url, supports320 = true)!!
        assertEquals("https://aac.saavncdn.com/123/abc_320.mp4", stream.url)
        assertEquals(320, stream.kbps)
        assertEquals(160, selectBestSaavnStream(url, supports320 = false)!!.kbps)
    }

    @Test
    fun aLowCeilingStillGetsAudioThatSoundsRight() {
        // Low is 64 kbps; JioSaavn's least usable rendition is 96
        val stream = selectBestSaavnStream(url, supports320 = true, maxKbps = 64)!!
        assertEquals("https://aac.saavncdn.com/123/abc_96.mp4", stream.url)
        assertEquals(96, stream.kbps)
    }

    @Test
    fun aCeilingBetweenRenditionsTakesTheOneUnderIt() {
        assertEquals(160, selectBestSaavnStream(url, supports320 = true, maxKbps = 200)!!.kbps)
        assertEquals(url, selectBestSaavnStream(url, supports320 = true, maxKbps = 200)!!.url)
    }
}
