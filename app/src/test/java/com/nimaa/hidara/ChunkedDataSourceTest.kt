package com.nimaa.hidara

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nimaa.hidara.data.stream.StreamResolver
import com.nimaa.hidara.player.ChunkedDataSource
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.IOException

/** A server that answers byte ranges of [file], and can drop the connection once after [dropAfter] bytes. */
private class FakeRanges(private val file: ByteArray, var dropAfter: Long = -1) : DataSource {
    val opened = mutableListOf<Pair<Long, Long>>()
    private var position = 0L
    private var left = 0L
    private var sent = 0L
    private var spec: DataSpec? = null

    override fun open(dataSpec: DataSpec): Long {
        spec = dataSpec
        position = dataSpec.position
        val wanted = if (dataSpec.length == C.LENGTH_UNSET.toLong()) file.size - position else dataSpec.length
        left = minOf(wanted, file.size - position)
        opened += dataSpec.position to dataSpec.length
        return left
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (left == 0L) return C.RESULT_END_OF_INPUT
        if (dropAfter in 0..sent) {
            dropAfter = -1
            throw IOException("connection reset")
        }
        val n = minOf(length.toLong(), left, 7_000).toInt()
        System.arraycopy(file, position.toInt(), buffer, offset, n)
        position += n
        left -= n
        sent += n
        return n
    }

    override fun getUri(): Uri? = spec?.uri
    override fun getResponseHeaders(): Map<String, List<String>> = emptyMap()
    override fun close() {}
    override fun addTransferListener(transferListener: TransferListener) {}
}

@RunWith(AndroidJUnit4::class)
class ChunkedDataSourceTest {
    private val file = ByteArray(2_600_000) { (it * 31 % 251).toByte() }

    private fun readAll(source: DataSource, spec: DataSpec): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(32 * 1024)
        source.open(spec)
        while (true) {
            val n = source.read(buffer, 0, buffer.size)
            if (n == C.RESULT_END_OF_INPUT) break
            out.write(buffer, 0, n)
        }
        source.close()
        return out.toByteArray()
    }

    private fun address(client: String, clen: Boolean = true) = Uri.parse(
        "https://rr1---sn-abc.googlevideo.com/videoplayback?expire=1&c=$client" + if (clen) "&clen=${file.size}" else "",
    )

    @Test
    fun readsTheWholeFileInRanges() {
        val server = FakeRanges(file)
        val bytes = readAll(ChunkedDataSource(server), DataSpec(address("WEB_REMIX")))
        assertArrayEquals(file, bytes)
        assertEquals(3, server.opened.size)
        assertTrue(server.opened.all { it.second <= ChunkedDataSource.CHUNK })
    }

    @Test
    fun smallerRangesForThePickyClients() {
        val server = FakeRanges(file)
        assertArrayEquals(file, readAll(ChunkedDataSource(server), DataSpec(address("ANDROID_VR"))))
        assertTrue(server.opened.all { it.second <= ChunkedDataSource.SMALL_CHUNK })
    }

    @Test
    fun startsFromASeek() {
        val server = FakeRanges(file)
        val bytes = readAll(ChunkedDataSource(server), DataSpec.Builder().setUri(address("IOS")).setPosition(1_500_000).build())
        assertArrayEquals(file.copyOfRange(1_500_000, file.size), bytes)
    }

    @Test
    fun picksUpWhereADroppedRangeStopped() {
        val server = FakeRanges(file, dropAfter = 1_200_000)
        assertArrayEquals(file, readAll(ChunkedDataSource(server), DataSpec(address("WEB_REMIX"))))
    }

    @Test
    fun worksWithoutTheSizeInTheAddress() {
        val server = FakeRanges(file)
        assertArrayEquals(file, readAll(ChunkedDataSource(server), DataSpec(address("WEB_REMIX", clen = false))))
    }

    @Test
    fun leavesOtherAddressesAlone() {
        val server = FakeRanges(file)
        val bytes = readAll(ChunkedDataSource(server), DataSpec(Uri.parse("https://example.com/song.mp3")))
        assertArrayEquals(file, bytes)
        assertEquals(1, server.opened.size)
    }

    @Test
    fun headersMatchTheAppThatAskedForTheAddress() {
        val vr = StreamResolver.headersFor("https://x.googlevideo.com/videoplayback?c=ANDROID_VR&id=1")
        assertTrue(vr["User-Agent"]!!.startsWith("com.google.android.apps.youtube.vr"))
        val ios = StreamResolver.headersFor("https://x.googlevideo.com/videoplayback?id=1&c=IOS")
        assertTrue(ios["User-Agent"]!!.startsWith("com.google.ios.youtube/"))
        val music = StreamResolver.headersFor("https://x.googlevideo.com/videoplayback?c=WEB_REMIX")
        assertEquals("https://music.youtube.com", music["Origin"])
        val tv = StreamResolver.headersFor("https://x.googlevideo.com/videoplayback?c=TVHTML5_SIMPLY")
        assertEquals("https://www.youtube.com", tv["Origin"])
    }
}
