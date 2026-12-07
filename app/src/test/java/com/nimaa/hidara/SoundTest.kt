package com.nimaa.hidara

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.audio.AudioProcessor
import com.nimaa.hidara.player.AudioQuality
import com.nimaa.hidara.player.FxPreset
import com.nimaa.hidara.player.FxProcessor
import com.nimaa.hidara.player.FxSettings
import com.nimaa.hidara.player.HiResInput
import com.nimaa.hidara.player.Orbit8D
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundTest {
    private fun drain(p: AudioProcessor, input: ByteBuffer): ByteBuffer {
        p.queueInput(input)
        return p.output
    }

    @Test
    fun hiResInputKeepsEvery24BitSample() {
        val p = HiResInput()
        p.configure(AudioProcessor.AudioFormat(96_000, 2, C.ENCODING_PCM_24BIT))
        p.flush(AudioProcessor.StreamMetadata.DEFAULT)
        val values = intArrayOf(0, 1, -1, 8_388_607, -8_388_608, 4_194_304)
        val bytes = ByteBuffer.allocateDirect(values.size * 3)
        for (v in values) { bytes.put((v and 0xFF).toByte()); bytes.put((v shr 8 and 0xFF).toByte()); bytes.put((v shr 16 and 0xFF).toByte()) }
        bytes.flip()
        val out = drain(p, bytes).order(ByteOrder.nativeOrder())
        for (v in values) {
            val back = Math.round(out.float * 8_388_608.0).toInt()
            assertEquals(v, back)
        }
    }

    @Test
    fun hiResInputLeaves16BitAlone() {
        val p = HiResInput()
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, runCatching { p.configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT)) }.getOrNull())
    }

    private fun tone(frames: Int, float: Boolean): ByteBuffer {
        val b = ByteBuffer.allocateDirect(frames * 2 * if (float) 4 else 2).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val x = 0.5 * sin(i * 2 * Math.PI * 440 / 48_000)
            repeat(2) { if (float) b.putFloat(x.toFloat()) else b.putShort((x * 32767).toInt().toShort()) }
        }
        b.flip()
        return b
    }

    @Test
    fun eightDWorksOnFloatAnd16Bit() {
        for (float in listOf(true, false)) {
            val fx = FxProcessor()
            fx.settings = FxPreset.EightD.settings
            fx.configure(AudioProcessor.AudioFormat(48_000, 2, if (float) C.ENCODING_PCM_FLOAT else C.ENCODING_PCM_16BIT))
            fx.flush(AudioProcessor.StreamMetadata.DEFAULT)
            val frames = 48_000
            val out = drain(fx, tone(frames, float))
            assertEquals(frames * 2 * if (float) 4 else 2, out.remaining())
            var peak = 0.0
            var differs = false
            while (out.hasRemaining()) {
                val l = if (float) out.float.toDouble() else out.short / 32768.0
                val r = if (float) out.float.toDouble() else out.short / 32768.0
                assertTrue(l.isFinite() && r.isFinite())
                peak = maxOf(peak, abs(l), abs(r))
                if (abs(l - r) > 0.01) differs = true
            }
            // Never clips on a half-scale tone, and the two ears really do hear different things
            assertTrue("peak $peak", peak < 0.99)
            assertTrue(differs)
        }
    }

    /** Song-like stereo noise through 8D turns, at the same loudness it went in at (within 1.5 dB). */
    @Test
    fun eightDKeepsTheLevel() {
        val rate = 48_000
        val orbit = Orbit8D(rate)
        orbit.set(FxSettings(orbit = 1f, orbitRpm = 15f, orbitHeight = 0.5f))
        val random = java.util.Random(7)
        var inPower = 0.0
        var outPower = 0.0
        var inHigh = 0.0
        var outHigh = 0.0
        var lastInL = 0.0
        var lastOutL = 0.0
        val frame = DoubleArray(2)
        for (i in 0 until rate * 6) {
            // Like a real mix: mostly in the middle, some to the sides
            val mid = random.nextGaussian() * 0.1
            val side = random.nextGaussian() * 0.04
            val l = mid + side
            val r = mid - side
            frame[0] = l; frame[1] = r
            orbit.process(frame)
            // Highs above about 4 kHz, by a first difference: the tone shouldn't tilt bright or dull
            val hiIn = l - lastInL
            val hiOut = frame[0] - lastOutL
            lastInL = l
            lastOutL = frame[0]
            if (i > rate) {
                inPower += l * l + r * r
                outPower += frame[0] * frame[0] + frame[1] * frame[1]
                inHigh += hiIn * hiIn
                outHigh += hiOut * hiOut
            }
        }
        val db = 10 * log10(outPower / inPower)
        val tilt = 10 * log10(outHigh / inHigh) - 10 * log10(outPower / inPower) + 3
        println("8D level change: $db dB, highs vs whole: $tilt dB")
        assertTrue("tilt $tilt dB", abs(tilt) < 3)
        assertTrue("level change $db dB", abs(db) < 1.5)
    }

    /** With "bass in the middle", a 50 Hz tone on one side only comes out the same in both ears. */
    @Test
    fun eightDKeepsBassInTheMiddle() {
        val rate = 48_000
        val orbit = Orbit8D(rate)
        orbit.set(FxSettings(orbit = 1f, orbitRoom = 0f))
        val frame = DoubleArray(2)
        var diff = 0.0
        var level = 0.0
        for (i in 0 until rate * 3) {
            frame[0] = 0.5 * sin(i * 2 * Math.PI * 50 / rate)
            frame[1] = 0.0
            orbit.process(frame)
            if (i > rate) {
                diff += abs(frame[0] - frame[1])
                level += abs(frame[0]) + abs(frame[1])
            }
        }
        assertTrue("left and right differ by ${diff / level}", diff / level < 0.12)
    }

    @Test
    fun headModelMatchesTheBook() {
        // Facing an ear: +6 dB of highs; the far side about 0.3; the longest way round 0.66 ms
        assertEquals(2.0, Orbit8D.alpha(0.0), 0.01)
        assertTrue(Orbit8D.alpha(Math.PI) < 0.35)
        assertEquals(0.000656, Orbit8D.travel(Math.PI), 0.00001)
        assertEquals(0.0, Orbit8D.travel(0.0), 1e-9)
    }

    @Test
    fun eightDSurvivesSavingAndOldSpaceBecomes8D() {
        val s = FxSettings(orbit = 0.6f, orbitRpm = 9f, orbitPath = 1, orbitHeight = 0.4f, orbitBass = false, orbitReverse = true, orbitRoom = 0.2f, reverb = 0.2f)
        assertEquals(s, FxSettings.decode(s.encode()))
        val old = (List(10) { "0" } + listOf("1", "1", "0", "0.3", "0", "0")).joinToString(",")
        assertEquals(0f, FxSettings.decode(old).orbit)
        assertEquals(0.3f, FxSettings.decode(old).reverb)
        val withSpace = (List(10) { "0" } + listOf("1", "1", "0", "0.2", "0", "0", "0.8")).joinToString(",")
        assertEquals(0.8f, FxSettings.decode(withSpace).orbit)
    }
    @Test
    fun badgeSaysWhatIsHeard() {
        val flac = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_FLAC).setSampleRate(96_000).setPcmEncoding(C.ENCODING_PCM_24BIT).build()
        assertEquals("FLAC · 24-bit · 96 kHz", AudioQuality.of(flac, C.ENCODING_PCM_FLOAT, 96_000, null, false).label)
        assertEquals("FLAC · 16-bit · 96 kHz", AudioQuality.of(flac, C.ENCODING_PCM_16BIT, 96_000, null, false).label)
        val opus = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_OPUS).setSampleRate(48_000).build()
        assertEquals("OPUS · 141 kbps · 48 kHz", AudioQuality.of(opus, C.ENCODING_PCM_16BIT, 48_000, 141, false).label)
        assertEquals("OPUS · 141 kbps · 48 kHz · Spatial", AudioQuality.of(opus, C.ENCODING_PCM_16BIT, 48_000, 141, true).label)
        val aac = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_AAC).setSampleRate(44_100).setAverageBitrate(256_000).build()
        assertEquals("AAC · 256 kbps · 44.1 kHz", AudioQuality.of(aac, C.ENCODING_PCM_16BIT, 44_100, 128, false).label)
        val atmos = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_E_AC3_JOC).setSampleRate(48_000).setChannelCount(6).build()
        assertTrue(AudioQuality.of(atmos, null, null, null, false).label.endsWith("Atmos"))
    }
}
