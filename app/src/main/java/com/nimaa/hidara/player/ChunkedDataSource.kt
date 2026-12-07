package com.nimaa.hidara.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.IOException
import java.io.InterruptedIOException

/**
 * Reads YouTube's audio files in small ranges instead of one long request.
 *
 * YouTube slows a single open-ended download down to about the speed of playback, and a
 * long request is the first thing to break on a weak link or a tunnel. Asking for 1 MB at a
 * time (512 KB for the clients that are pickier about it) keeps every request short and
 * fast. When a range drops halfway, it is asked again from the byte where it stopped, up to
 * a few times, so a hiccup costs a moment instead of the song.
 *
 * Anything that isn't a YouTube audio address passes straight through.
 */
@UnstableApi
class ChunkedDataSource(private val upstream: DataSource) : DataSource {
    private var spec: DataSpec? = null
    private var passthrough = false
    private var chunk = 0L

    /** The next byte to fetch, counted from the start of the file. */
    private var position = 0L

    /** Where the wanted bytes end (exclusive), or -1 when not known yet. */
    private var end = -1L
    private var opened = false
    private var readInChunk = 0L
    private var askedInChunk = 0L
    private var retries = 0

    override fun open(dataSpec: DataSpec): Long {
        val size = chunkFor(dataSpec.uri)
        if (size <= 0) {
            passthrough = true
            return upstream.open(dataSpec)
        }
        passthrough = false
        spec = dataSpec
        chunk = size
        retries = 0
        position = dataSpec.position
        val total = dataSpec.uri.getQueryParameter("clen")?.toLongOrNull()
        end = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> position + dataSpec.length
            total != null -> total
            else -> -1
        }
        if (end in 0..position) return 0
        openChunk()
        if (end < 0) end = totalFromHeaders() ?: -1
        return if (end >= 0) end - dataSpec.position else C.LENGTH_UNSET.toLong()
    }

    private fun openChunk() {
        val base = spec ?: error("open first")
        val length = if (end >= 0) minOf(chunk, end - position) else chunk
        askedInChunk = length
        readInChunk = 0
        upstream.open(base.buildUpon().setPosition(position).setLength(length).build())
        opened = true
    }

    /** The file's size from a "Content-Range: bytes 0-1048575/4123456" answer. */
    private fun totalFromHeaders(): Long? = upstream.responseHeaders.entries
        .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
        ?.value?.firstOrNull()?.substringAfterLast('/')?.trim()?.toLongOrNull()

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (passthrough) return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        if (end in 0..position) return C.RESULT_END_OF_INPUT
        if (!opened) openChunk()
        val n = try {
            upstream.read(buffer, offset, length)
        } catch (e: InterruptedIOException) {
            throw e
        } catch (e: IOException) {
            // The connection dropped mid-range: ask again from where it stopped
            if (retries >= MAX_RETRIES) throw e
            retries++
            closeQuietly()
            openChunk()
            return read(buffer, offset, length)
        }
        if (n == C.RESULT_END_OF_INPUT) {
            closeQuietly()
            // A range that came back shorter than asked means the file ended there
            val short = readInChunk < askedInChunk
            if (readInChunk == 0L || (end < 0 && short)) return C.RESULT_END_OF_INPUT
            if (short && end >= 0) end = position
            if (end in 0..position) return C.RESULT_END_OF_INPUT
            openChunk()
            return read(buffer, offset, length)
        }
        position += n
        readInChunk += n
        retries = 0
        return n
    }

    private fun closeQuietly() {
        if (!opened) return
        opened = false
        runCatching { upstream.close() }
    }

    override fun getUri(): Uri? = if (passthrough) upstream.uri else spec?.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        if (passthrough) {
            upstream.close()
            return
        }
        spec = null
        if (opened) {
            opened = false
            upstream.close()
        }
    }

    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    companion object {
        private const val MAX_RETRIES = 3
        const val CHUNK = 1L shl 20
        const val SMALL_CHUNK = 512L shl 10

        /** How big each range is for this address, or 0 when it isn't a YouTube audio address. */
        fun chunkFor(uri: Uri): Long {
            val host = uri.host ?: return 0
            if (!host.endsWith(".googlevideo.com")) return 0
            return when (uri.getQueryParameter("c")?.uppercase()) {
                "ANDROID_VR", "TVHTML5_SIMPLY" -> SMALL_CHUNK
                else -> CHUNK
            }
        }

        class Factory(private val upstream: DataSource.Factory) : DataSource.Factory {
            override fun createDataSource(): DataSource = ChunkedDataSource(upstream.createDataSource())
        }
    }
}
