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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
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
    fun spatialWorksOnFloatAnd16Bit() {
        for (float in listOf(true, false)) {
            val fx = FxProcessor()
            fx.settings = FxPreset.Spatial.settings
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

    @Test
    fun spaceSurvivesSavingAndOldSettingsStillLoad() {
        val s = FxSettings(space = 0.6f, reverb = 0.2f)
        assertEquals(s, FxSettings.decode(s.encode()))
        val old = (List(10) { "0" } + listOf("1", "1", "0", "0.3", "0", "0")).joinToString(",")
        assertEquals(0f, FxSettings.decode(old).space)
        assertEquals(0.3f, FxSettings.decode(old).reverb)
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
