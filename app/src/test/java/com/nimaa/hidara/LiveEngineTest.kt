package com.nimaa.hidara

import com.nimaa.hidara.data.innertube.InnerTube
import com.nimaa.hidara.data.innertube.YouTubeMusic
import com.nimaa.hidara.data.model.AlbumItem
import com.nimaa.hidara.data.model.SearchFilter
import com.nimaa.hidara.data.model.Song
import com.nimaa.hidara.data.stream.StreamResolver
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Talks to the real YouTube Music, so it needs a connection; it is skipped
 * unless run with -Plive (gradlew testDebugUnitTest -Plive). It's how a
 * change on YouTube's side shows up before it reaches a phone.
 */
class LiveEngineTest {
    private val http = OkHttpClient.Builder().readTimeout(30, TimeUnit.SECONDS).build()
    private val music = YouTubeMusic(InnerTube(http, locale = Locale.US))

    private fun live() = assumeTrue("set -Plive to run", System.getProperty("hidara.live") == "true")

    @Test
    fun searchFindsSongsWithArtistsAlbumsAndLength() = runBlocking {
        live()
        val page = music.search("Blinding Lights The Weeknd", SearchFilter.Songs)
        val songs = page.shelves.flatMap { it.items }.filterIsInstance<Song>()
        println("songs: " + songs.take(3).joinToString { "${it.title} / ${it.artistLine} / ${it.album?.title} / ${it.durationMs}" })
        assertTrue(songs.isNotEmpty())
        val first = songs.first()
        assertTrue(first.artists.isNotEmpty())
        assertNotNull(first.album)
        assertNotNull(first.durationMs)
        assertNotNull(first.thumbnail)
    }

    @Test
    fun unfilteredSearchHasATopResultAndShelves() = runBlocking {
        live()
        val page = music.search("Juice WRLD")
        println("top: ${page.top}; shelves: ${page.shelves.map { it.title + " (" + it.items.size + ")" }}")
        assertNotNull(page.top)
        assertTrue(page.shelves.size >= 2)
    }

    @Test
    fun homeHasShelves() = runBlocking {
        live()
        val shelves = music.home()
        println("home: ${shelves.map { it.title + " (" + it.items.size + ")" }}")
        assertTrue(shelves.isNotEmpty())
    }

    @Test
    fun albumArtistPlaylistAndNextParse() = runBlocking {
        live()
        val song = music.search("Lucid Dreams Juice WRLD", SearchFilter.Songs).shelves.flatMap { it.items }
            .filterIsInstance<Song>().first()
        val album = music.album(song.album!!.id)
        println("album: ${album.album.title} by ${album.album.artistLine}, ${album.songs.size} songs, year ${album.album.year}")
        assertTrue(album.songs.isNotEmpty())
        assertTrue(album.album.title.isNotBlank())

        val artist = music.artist(song.artists.first { it.id != null }.id!!)
        println("artist: ${artist.artist.title}; shelves ${artist.shelves.map { it.title }}; radio ${artist.radioId}")
        assertTrue(artist.artist.title.isNotBlank())
        assertTrue(artist.shelves.isNotEmpty())

        val next = music.next(song.id)
        println("next: ${next.songs.size} songs, lyrics ${next.lyricsBrowseId}, related ${next.relatedBrowseId}")
        assertTrue(next.songs.size > 5)

        next.lyricsBrowseId?.let { id ->
            val lyrics = music.lyrics(id)
            println("lyrics: ${lyrics?.first?.take(60)} / ${lyrics?.second}")
        }

        val playlistId = music.search("lofi hip hop", SearchFilter.Playlists).shelves.flatMap { it.items }.first().id
        val playlist = music.playlist(playlistId, maxSongs = 150)
        println("playlist: ${playlist.playlist.title}, ${playlist.songs.size} songs")
        assertTrue(playlist.songs.isNotEmpty())
        assertTrue(album.otherVersions.all { it is AlbumItem })
    }

    @Test
    fun streamResolvesAndServesAudio() = runBlocking {
        live()
        val resolver = StreamResolver(http)
        val stream = resolver.resolve("4NRXx6U8ABQ")
        println("stream: ${stream.mimeType} ${stream.bitrate} kbps, ${stream.durationMs} ms")
        val response = http.newCall(
            Request.Builder().url(stream.url).header("Range", "bytes=0-1023")
                .apply { stream.headers.forEach { (k, v) -> header(k, v) } }.build(),
        ).execute()
        response.use {
            println("range fetch: ${it.code} ${it.header("Content-Type")}")
            assertEquals(206, it.code)
            assertTrue(it.header("Content-Type").orEmpty().startsWith("audio/"))
        }
    }

    /** How long a song takes to find, by the usual route and by the extractor, and what each quality gets. */
    @Test
    fun aSongIsFoundQuicklyAtEveryQuality() = runBlocking {
        live()
        val songs = listOf("4NRXx6U8ABQ", "mzB1VGEGcSU", "kTJczUoc26U")
        val warm = StreamResolver(http)
        warm.warmUp(unmetered = false)
        for (id in songs) {
            val started = System.nanoTime()
            val stream = warm.resolve(id)
            val usual = (System.nanoTime() - started) / 1_000_000
            val again = System.nanoTime()
            val extractor = runCatching { warm.viaRoute(StreamResolver.Route.NewPipe, id) }
            val slow = (System.nanoTime() - again) / 1_000_000
            println("$id: usual ${usual} ms via ${stream.via} (${stream.mimeType} ${stream.bitrate} kbps, key ${stream.cacheKey}); extractor ${slow} ms ${extractor.exceptionOrNull()?.message.orEmpty()}")
            assertTrue(stream.url.startsWith("https://"))
        }
        for (quality in com.nimaa.hidara.data.stream.StreamQuality.entries) {
            val resolver = StreamResolver(http, quality = { quality })
            val stream = resolver.resolve(songs.first())
            println("$quality: ${stream.mimeType} ${stream.bitrate} kbps via ${stream.via}")
            assertTrue(stream.bitrate <= quality.maxKbps || quality == com.nimaa.hidara.data.stream.StreamQuality.Low)
        }
    }
}
