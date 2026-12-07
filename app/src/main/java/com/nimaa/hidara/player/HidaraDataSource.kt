package com.nimaa.hidara.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.nimaa.hidara.data.download.Downloads
import com.nimaa.hidara.data.stream.StreamResolver
import okhttp3.OkHttpClient

/**
 * Where a song's bytes come from. hidara://yt/<id> plays the downloaded file
 * when there is one, else the stream through a disk cache keyed by the id (so
 * a replay or a seek back costs nothing even after the URL changed). Phone
 * files and anything else go straight to Android's own data source.
 */
@UnstableApi
class HidaraDataSourceFactory(
    context: Context,
    http: OkHttpClient,
    cache: Cache,
    private val resolver: StreamResolver,
    private val downloads: Downloads,
) : DataSource.Factory {
    private val local = DefaultDataSource.Factory(context)
    private val remote = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(ChunkedDataSource.Companion.Factory(OkHttpDataSource.Factory(http)))
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    /**
     * Downloads the first [bytes] of a song into the cache, under the same key playback uses, so that when it
     * is played the start is already there. Blocks; run it off the main thread and cancel the job to stop.
     */
    fun warm(videoId: String, bytes: Long, onWriter: (androidx.media3.datasource.cache.CacheWriter) -> Unit = {}) {
        if (downloads.fileFor(videoId) != null) return
        val stream = resolver.resolveBlocking(videoId)
        val spec = DataSpec.Builder()
            .setUri(stream.url)
            .setKey(stream.cacheKey)
            .setPosition(0)
            .setLength(bytes)
            .setHttpRequestHeaders(stream.headers)
            .build()
        val writer = androidx.media3.datasource.cache.CacheWriter(remote.createDataSource(), spec, ByteArray(64 * 1024), null)
        onWriter(writer)
        try {
            writer.cache()
        } catch (e: java.io.InterruptedIOException) {
            // Cancelled: the song changed
        }
    }

    override fun createDataSource(): DataSource =
        Routing(local.createDataSource(), remote.createDataSource(), resolver, downloads)

    private class Routing(
        private val local: DataSource,
        private val remote: DataSource,
        private val resolver: StreamResolver,
        private val downloads: Downloads,
    ) : DataSource {
        private var active: DataSource? = null

        override fun open(dataSpec: DataSpec): Long {
            val uri = dataSpec.uri
            if (uri.scheme == MediaItems.SCHEME) {
                val id = uri.lastPathSegment ?: error("No song id in $uri")
                downloads.fileFor(id)?.let { file ->
                    active = local
                    return local.open(dataSpec.withUri(Uri.fromFile(file)))
                }
                val stream = resolver.resolveBlocking(id)
                resolver.playing(id)
                android.util.Log.i("hidara", "stream $id via ${stream.via} (${stream.mimeType}, ${stream.bitrate} kbps)")
                active = remote
                return remote.open(
                    dataSpec.buildUpon()
                        .setUri(stream.url)
                        .setKey(stream.cacheKey)
                        .setHttpRequestHeaders(dataSpec.httpRequestHeaders + stream.headers)
                        .build(),
                )
            }
            active = local
            return local.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            active?.read(buffer, offset, length) ?: error("read before open")

        override fun getUri(): Uri? = active?.uri

        override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders.orEmpty()

        override fun close() {
            active?.close()
            active = null
        }

        override fun addTransferListener(transferListener: TransferListener) {
            local.addTransferListener(transferListener)
            remote.addTransferListener(transferListener)
        }
    }
}
