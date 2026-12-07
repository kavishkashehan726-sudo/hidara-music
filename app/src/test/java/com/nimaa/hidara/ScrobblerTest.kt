package com.nimaa.hidara

import com.nimaa.hidara.data.model.ArtistRef
import com.nimaa.hidara.data.model.Song
import com.nimaa.hidara.data.scrobble.Listen
import com.nimaa.hidara.data.scrobble.Scrobbler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScrobblerTest {
    @Test
    fun signsLikeLastfm() {
        // md5("api_keyxxmethodauth.getSessiontokenyy" + "secret"); format is never signed
        val sig = Scrobbler.lastfmSignature(
            mapOf("method" to "auth.getSession", "token" to "yy", "api_key" to "xx", "format" to "json"),
            "secret",
        )
        val expected = java.security.MessageDigest.getInstance("MD5")
            .digest("api_keyxxmethodauth.getSessiontokenyysecret".toByteArray()).joinToString("") { "%02x".format(it) }
        assertEquals(expected, sig)
    }

    @Test
    fun countsHalfOrFourMinutes() {
        assertFalse(Scrobbler.countsAsScrobble(200_000, 90_000))
        assertTrue(Scrobbler.countsAsScrobble(200_000, 100_000))
        assertTrue(Scrobbler.countsAsScrobble(900_000, 240_000))
        assertFalse(Scrobbler.countsAsScrobble(25_000, 25_000))
        assertFalse(Scrobbler.countsAsScrobble(null, 200_000))
        assertTrue(Scrobbler.countsAsScrobble(null, 240_000))
    }

    @Test
    fun namesFromSongsAndUploads() {
        val song = Song("a", "Lucid Dreams (Official Video)", listOf(ArtistRef("Juice WRLD - Topic", "UC1")))
        assertEquals("Juice WRLD" to "Lucid Dreams", Scrobbler.scrobbleNames(song))
        val upload = Song("b", "TV Girl - Lovers Rock", listOf(ArtistRef("some channel", "UC2")), isVideo = true)
        assertEquals("TV Girl" to "Lovers Rock", Scrobbler.scrobbleNames(upload))
    }

    @Test
    fun queuedListensSurviveJson() {
        val listen = Listen("Juice WRLD", "Lucid Dreams", "Goodbye & Good Riddance", 240, 1_800_000_000, "abc")
        assertEquals(listen, Listen.fromJson(listen.toJson()))
        val bare = Listen("A", "B", playedAt = 5)
        assertEquals(bare, Listen.fromJson(bare.toJson()))
    }
}
