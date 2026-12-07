package com.nimaa.hidara

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nimaa.hidara.data.db.HidaraDb
import com.nimaa.hidara.data.db.PlayEntity
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Wrapped counts the same listen once, whether it was seen in hidara, in YouTube Music's history, or both. */
@RunWith(AndroidJUnit4::class)
class WrappedCountTest {
    private lateinit var db: HidaraDb

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), HidaraDb::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    private fun at(day: Int, hour: Int) =
        LocalDateTime.of(2026, 12, day, hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private suspend fun play(song: String, day: Int, hour: Int, source: String, ms: Long = 180_000) =
        db.plays().insert(PlayEntity(songId = song, playedAt = at(day, hour), msPlayed = ms, skipped = false, source = source))

    @Test
    fun historyPlaysOfASongPlayedInHidaraThatDayAreLeftOut() = runTest {
        play("a", 1, 10, "phone")
        play("a", 1, 22, "ytmusic") // the same listen, seen in history
        play("a", 2, 9, "ytmusic") // another day: counts
        play("b", 1, 11, "ytmusic") // never played in hidara: counts
        play("c", 1, 12, "hidara") // the PC
        play("c", 1, 13, "ytmusic") // the PC's listen in history
        val stats = db.plays().songStats(0, Long.MAX_VALUE).associate { it.songId to it.plays }
        assertEquals(mapOf("a" to 2, "b" to 1, "c" to 1), stats)
        assertEquals(2, db.plays().countFrom("ytmusic", 0, Long.MAX_VALUE))
    }

    @Test
    fun minutesSplitByDevice() = runTest {
        play("a", 1, 10, "phone", 120_000)
        play("b", 1, 11, "hidara", 300_000)
        play("b", 1, 12, "ytmusic", 300_000)
        val minutes = db.plays().bySource(0, Long.MAX_VALUE).associate { it.source to it.ms / 60_000 }
        assertEquals(2L, minutes["phone"])
        assertEquals(5L, minutes["hidara"])
        assertEquals(null, minutes["ytmusic"])
    }
}
