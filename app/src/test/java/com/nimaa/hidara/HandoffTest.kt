package com.nimaa.hidara

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nimaa.hidara.data.cloud.CloudAccount
import com.nimaa.hidara.data.cloud.CloudApi
import com.nimaa.hidara.data.cloud.Handoff
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** "Continue from your PC" shows only for another device's song, recent, not dismissed, and not while this phone plays. */
@RunWith(AndroidJUnit4::class)
class HandoffTest {
    private lateinit var handoff: Handoff
    private val now = 1_800_000_000_000L

    @Before
    fun make() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.getSharedPreferences("handoff", Context.MODE_PRIVATE).edit().clear().commit()
        val api = CloudApi(OkHttpClient())
        handoff = Handoff(context, CoroutineScope(Dispatchers.Unconfined), CloudAccount(context, api), api)
    }

    private fun remote(deviceId: String = "pc-1", at: Long = now - 60_000, title: String? = "Lucid Dreams") = buildJsonObject {
        put("device", buildJsonObject { put("id", deviceId); put("name", "NIMAA-PC"); put("kind", "desktop") })
        put("song", buildJsonObject {
            put("id", "abc123")
            put("data", buildJsonObject {
                if (title != null) put("title", title)
                put("artists", "Juice WRLD"); put("artistIds", "UC1")
                put("thumbnail", "https://example.com/c.jpg"); put("durationMs", 240_000); put("isVideo", false)
            })
        })
        put("positionMs", 61_000)
        put("playing", false)
        put("at", at)
    }

    @Test
    fun offersAnotherDevicesRecentSong() {
        val offer = handoff.parse(remote(), playingHere = false, now = now)
        assertNotNull(offer)
        offer!!
        assertEquals("NIMAA-PC", offer.deviceName)
        assertEquals("desktop", offer.kind)
        assertEquals("abc123", offer.song.id)
        assertEquals("Lucid Dreams", offer.song.title)
        assertEquals("Juice WRLD", offer.song.artistLine)
        assertEquals(61_000L, offer.positionMs)
    }

    @Test
    fun neverOffersItself() {
        assertNull(handoff.parse(remote(deviceId = handoff.deviceId), playingHere = false, now = now))
    }

    @Test
    fun oldSongsAndPlayingHereAreLeftAlone() {
        assertNull(handoff.parse(remote(at = now - 13 * 3_600_000L), playingHere = false, now = now))
        assertNull(handoff.parse(remote(), playingHere = true, now = now))
    }

    @Test
    fun brokenRowsAreIgnored() {
        assertNull(handoff.parse(remote(title = null), playingHere = false, now = now))
        assertNull(handoff.parse(JsonObject(emptyMap()), playingHere = false, now = now))
    }
}
