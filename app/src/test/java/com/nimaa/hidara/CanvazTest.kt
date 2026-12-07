package com.nimaa.hidara.data.spotify

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CanvazTest {
    private fun field(number: Int, bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write((number shl 3) or 2)
        out.write(bytes.size)
        out.write(bytes)
        return out.toByteArray()
    }

    private fun varint(number: Int, value: Int) = byteArrayOf(((number shl 3) or 0).toByte(), value.toByte())

    private fun canvas(url: String, kind: Int) =
        field(1, field(1, "id".toByteArray()) + field(2, url.toByteArray()) + varint(4, kind) + field(5, "spotify:track:x".toByteArray()))

    @Test fun requestNamesTheTrack() {
        val uri = "spotify:track:4uLU6hMCjMI75M1A2tKUQC"
        val bytes = Canvaz.request(uri)
        assertArrayEquals(field(1, field(1, uri.toByteArray())), bytes)
    }

    @Test fun readsTheLoopingClip() {
        val answer = canvas("https://canvaz.scdn.co/upload/still.jpg", 0) +
            canvas("https://canvaz.scdn.co/upload/licensor/loop.cnvs.mp4", 2) +
            varint(2, 60)
        assertEquals("https://canvaz.scdn.co/upload/licensor/loop.cnvs.mp4", Canvaz.firstVideo(answer))
    }

    @Test fun noClipForStillsOrNothing() {
        assertNull(Canvaz.firstVideo(canvas("https://canvaz.scdn.co/upload/still.jpg", 0)))
        assertNull(Canvaz.firstVideo(ByteArray(0)))
        // Cut short: never a crash
        assertNull(Canvaz.firstVideo(canvas("https://canvaz.scdn.co/a.mp4", 2).copyOf(9)))
    }
}
