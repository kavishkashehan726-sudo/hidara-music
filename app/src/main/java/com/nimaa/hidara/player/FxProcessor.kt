package com.nimaa.hidara.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * The sound effects, the same chain as the desktop app's (features/player/fx.ts):
 * a 10-band equalizer (31 Hz to 16 kHz, shelves at the ends), a bass shelf at
 * 90 Hz, soft drive, and a reverb with a generated room. Android adds Space:
 * the stereo picture widened and slowly carried round the head. Speed and
 * pitch are done by Media3's own Sonic stage after this one.
 *
 * Works on 16-bit or float PCM (hi-res output), any channel count, in floating point inside.
 */
@UnstableApi
class FxProcessor : BaseAudioProcessor() {
    /** What the effects should be; read on the audio thread, written from anywhere. */
    @Volatile var settings: FxSettings = FxSettings.FLAT
        set(value) {
            field = value
            dirty = true
        }

    @Volatile private var dirty = true
    private var sampleRate = 44_100
    private var channels = 2
    private var eq: Array<Array<Biquad>> = emptyArray()
    private var bass: Array<Biquad> = emptyArray()
    private var reverb: Array<Reverb> = emptyArray()
    private var applied = FxSettings.FLAT

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        sampleRate = inputAudioFormat.sampleRate
        channels = inputAudioFormat.channelCount
        eq = Array(channels) { Array(BANDS.size) { Biquad() } }
        bass = Array(channels) { Biquad() }
        reverb = Array(channels) { ch -> Reverb(sampleRate, spread = ch * 23) }
        orbit = if (channels == 2) Orbit8D(sampleRate) else null
        dirty = true
    }

    override fun onReset() {
        eq = emptyArray()
        bass = emptyArray()
        reverb = emptyArray()
        orbit = null
    }

    private fun retune() {
        val s = settings
        applied = s
        for (ch in 0 until channels) {
            BANDS.forEachIndexed { i, hz ->
                val gain = s.eq.getOrElse(i) { 0f }
                val filter = eq[ch][i]
                when (i) {
                    0 -> filter.lowShelf(sampleRate, hz.toDouble(), gain.toDouble())
                    BANDS.lastIndex -> filter.highShelf(sampleRate, hz.toDouble(), gain.toDouble())
                    else -> filter.peaking(sampleRate, hz.toDouble(), gain.toDouble(), q = 1.1)
                }
            }
            bass[ch].lowShelf(sampleRate, 90.0, s.bass.toDouble())
            reverb[ch].room(s.reverb)
        }
        dirty = false
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        if (dirty && eq.isNotEmpty()) retune()
        val out = replaceOutputBuffer(bytes)
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val s = applied
        val passThrough = s.isFlat
        val eqOn = s.eq.any { it != 0f }
        val wet = s.reverb * 0.9f
        val dry = 1f - s.reverb * 0.35f
        // Drive: tanh soft clipping, gain matched so quiet parts stay level
        val driveGain = 1f + s.drive * 8f
        val driveNorm = if (s.drive > 0f) 1f / tanh(driveGain.toDouble()).toFloat() else 1f
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        out.order(ByteOrder.nativeOrder())
        val sampleBytes = if (float) 4 else 2
        val frameBytes = sampleBytes * channels
        val orbit = orbit
        val turning = orbit != null && (s.orbit > 0f || orbit.busy)
        orbit?.set(s)
        val frame = DoubleArray(channels)
        val room = DoubleArray(channels)
        if (passThrough && !turning) {
            while (input.remaining() >= sampleBytes) if (float) out.putFloat(input.float) else out.putShort(input.short)
        } else {
            while (input.remaining() >= frameBytes) {
                for (ch in 0 until channels) {
                    var x = if (float) input.float.toDouble() else input.short / 32768.0
                    if (eqOn) for (filter in eq[ch]) x = filter.process(x)
                    if (s.bass != 0f) x = bass[ch].process(x)
                    if (s.drive > 0f) x = tanh(x * driveGain) * driveNorm
                    // The reverb stays still around the song while 8D carries the song itself
                    room[ch] = if (s.reverb > 0f) reverb[ch].process(x) * wet else 0.0
                    frame[ch] = if (s.reverb > 0f) x * dry else x
                }
                if (turning) orbit?.process(frame)
                for (ch in 0 until channels) frame[ch] += room[ch]
                for (x in frame) {
                    if (float) {
                        out.putFloat(x.coerceIn(-1.0, 1.0).toFloat())
                    } else {
                        out.putShort((x * 32768.0).coerceIn(-32768.0, 32767.0).toInt().toShort())
                    }
                }
            }
            // A part frame left over (never in practice) goes through untouched
            while (input.remaining() >= sampleBytes) if (float) out.putFloat(input.float) else out.putShort(input.short)
        }
        out.flip()
    }

    /** 8D, made for stereo; built when the format is known. */
    private var orbit: Orbit8D? = null

    companion object {
        val BANDS = listOf(31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
    }
}

/** One equalizer filter (RBJ cookbook biquads), state kept per channel. */
private class Biquad {
    private var b0 = 1.0
    private var b1 = 0.0
    private var b2 = 0.0
    private var a1 = 0.0
    private var a2 = 0.0
    private var z1 = 0.0
    private var z2 = 0.0

    fun process(x: Double): Double {
        val y = b0 * x + z1
        z1 = b1 * x - a1 * y + z2
        z2 = b2 * x - a2 * y
        return y
    }

    private fun set(nb0: Double, nb1: Double, nb2: Double, na0: Double, na1: Double, na2: Double) {
        b0 = nb0 / na0; b1 = nb1 / na0; b2 = nb2 / na0; a1 = na1 / na0; a2 = na2 / na0
    }

    fun peaking(rate: Int, hz: Double, db: Double, q: Double) {
        val a = 10.0.pow(db / 40)
        val w = 2 * PI * hz.coerceAtMost(rate * 0.45) / rate
        val alpha = sin(w) / (2 * q)
        set(1 + alpha * a, -2 * cos(w), 1 - alpha * a, 1 + alpha / a, -2 * cos(w), 1 - alpha / a)
    }

    fun lowShelf(rate: Int, hz: Double, db: Double) = shelf(rate, hz, db, low = true)

    fun highShelf(rate: Int, hz: Double, db: Double) = shelf(rate, hz, db, low = false)

    private fun shelf(rate: Int, hz: Double, db: Double, low: Boolean) {
        val a = 10.0.pow(db / 40)
        val w = 2 * PI * hz.coerceAtMost(rate * 0.45) / rate
        val cw = cos(w)
        val alpha = sin(w) / 2 * sqrt(2.0)
        val s = 2 * sqrt(a) * alpha
        if (low) {
            set(
                a * ((a + 1) - (a - 1) * cw + s), 2 * a * ((a - 1) - (a + 1) * cw), a * ((a + 1) - (a - 1) * cw - s),
                (a + 1) + (a - 1) * cw + s, -2 * ((a - 1) + (a + 1) * cw), (a + 1) + (a - 1) * cw - s,
            )
        } else {
            set(
                a * ((a + 1) + (a - 1) * cw + s), -2 * a * ((a - 1) + (a + 1) * cw), a * ((a + 1) + (a - 1) * cw - s),
                (a + 1) - (a - 1) * cw + s, 2 * ((a - 1) - (a + 1) * cw), (a + 1) - (a - 1) * cw - s,
            )
        }
    }
}

/**
 * A small room (Freeverb's layout: eight damped combs into four all-passes).
 * [spread] detunes the right channel's delays so the room sounds wide.
 */
private class Reverb(rate: Int, spread: Int) {
    private val scale = rate / 44_100.0
    private val combs = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617).map { Comb(((it + spread) * scale).toInt()) }
    private val allPasses = intArrayOf(556, 441, 341, 225).map { AllPass(((it + spread) * scale).toInt()) }

    /** Bigger amounts give a longer, darker tail. */
    fun room(amount: Float) {
        val feedback = 0.7 + 0.28 * amount
        val damp = 0.2 + 0.3 * amount
        combs.forEach { it.feedback = feedback; it.damp = damp }
    }

    fun process(x: Double): Double {
        val input = x * 0.015
        var out = 0.0
        for (comb in combs) out += comb.process(input)
        for (pass in allPasses) out = pass.process(out)
        return out
    }

    private class Comb(size: Int) {
        private val buffer = DoubleArray(size.coerceAtLeast(1))
        private var index = 0
        private var store = 0.0
        var feedback = 0.84
        var damp = 0.2

        fun process(x: Double): Double {
            val out = buffer[index]
            store = out * (1 - damp) + store * damp
            buffer[index] = x + store * feedback
            index = (index + 1) % buffer.size
            return out
        }
    }

    private class AllPass(size: Int) {
        private val buffer = DoubleArray(size.coerceAtLeast(1))
        private var index = 0

        fun process(x: Double): Double {
            val delayed = buffer[index]
            val out = -x + delayed
            buffer[index] = x + delayed * 0.5
            index = (index + 1) % buffer.size
            return out
        }
    }
}

/** The effect settings, the same fields and ranges as the desktop's. */
data class FxSettings(
    /** Ten band gains in dB, -12..12. */
    val eq: List<Float> = List(10) { 0f },
    /** Slowed or sped up, pitch following like a record: 0.5..1.5. */
    val rate: Float = 1f,
    /** Tempo with the pitch kept: 0.5..2. */
    val speed: Float = 1f,
    /** Semitones, -12..12. */
    val pitch: Float = 0f,
    /** 0..1 */
    val reverb: Float = 0f,
    /** Bass shelf in dB, 0..15. */
    val bass: Float = 0f,
    /** Soft distortion, 0..1. */
    val drive: Float = 0f,
    /** 8D: how much of the song goes round the head, 0..1. */
    val orbit: Float = 0f,
    /** 8D: turns a minute, 2..15. */
    val orbitRpm: Float = 6f,
    /** 8D: 0 round the head, 1 ear to ear through the front. */
    val orbitPath: Int = 0,
    /** 8D: how far it rises and dips, 0..1. */
    val orbitHeight: Float = 0f,
    /** 8D: bass under 120 Hz stays in the middle. */
    val orbitBass: Boolean = true,
    /** 8D: turns the other way. */
    val orbitReverse: Boolean = false,
    /** 8D: the still room it moves in, 0..1. */
    val orbitRoom: Float = 0.5f,
) {
    val isFlat: Boolean get() = eq.all { it == 0f } && reverb == 0f && bass == 0f && drive == 0f && orbit == 0f

    /** Media3 speed and pitch: a rate change resamples (pitch follows), speed keeps pitch. */
    val playbackSpeed: Float get() = speed * rate
    val playbackPitch: Float get() = rate * 2f.pow(pitch / 12f)

    /** Slot 16 was the old Space amount; it stays so older builds still read the rest. */
    fun encode(): String = (
        eq + listOf(
            rate, speed, pitch, reverb, bass, drive, 0f,
            orbit, orbitRpm, orbitPath.toFloat(), orbitHeight, if (orbitBass) 1f else 0f, if (orbitReverse) 1f else 0f, orbitRoom,
        )
        ).joinToString(",")

    companion object {
        val FLAT = FxSettings()

        fun decode(text: String): FxSettings {
            val v = text.split(',').mapNotNull { it.trim().toFloatOrNull() }
            if (v.size < 16) return FLAT
            val base = FxSettings(v.take(10), v[10], v[11], v[12], v[13], v[14], v[15])
            if (v.size < 24) {
                // Before 8D: the old Space effect becomes 8D at the same amount
                return base.copy(orbit = v.getOrElse(16) { 0f }.coerceIn(0f, 1f))
            }
            return base.copy(
                orbit = v[17].coerceIn(0f, 1f),
                orbitRpm = v[18].coerceIn(2f, 15f),
                orbitPath = v[19].toInt().coerceIn(0, 1),
                orbitHeight = v[20].coerceIn(0f, 1f),
                orbitBass = v[21] != 0f,
                orbitReverse = v[22] != 0f,
                orbitRoom = v[23].coerceIn(0f, 1f),
            )
        }
    }
}

/** The desktop's presets, with the same names and values. */
enum class FxPreset(val label: String, val settings: FxSettings) {
    Flat("Flat", FxSettings.FLAT),
    Bass("Bass boost", FxSettings(eq = listOf(6f, 5f, 4f, 2f, 0f, 0f, 0f, 0f, 0f, 0f), bass = 4f)),
    Slowed("Slowed + reverb", FxSettings(rate = 0.85f, reverb = 0.45f, eq = listOf(2f, 2f, 1f, 0f, 0f, 0f, -1f, -2f, -3f, -4f))),
    Nightcore("Nightcore", FxSettings(rate = 1.25f, eq = listOf(1f, 1f, 0f, 0f, 0f, 0f, 1f, 2f, 2f, 1f))),
    Vocals("Vocals", FxSettings(eq = listOf(-2f, -2f, -1f, 1f, 3f, 4f, 3f, 1f, 0f, -1f))),
    Electronic("Electronic", FxSettings(eq = listOf(5f, 4f, 1f, 0f, -2f, 1f, 0f, 1f, 4f, 5f))),
    Rock("Rock", FxSettings(eq = listOf(4f, 3f, 2f, 0f, -1f, -1f, 0f, 2f, 3f, 4f))),
    LoFi("Lo-fi", FxSettings(rate = 0.95f, drive = 0.12f, eq = listOf(2f, 2f, 1f, 0f, -1f, -2f, -4f, -6f, -8f, -10f))),
    Hall("Concert hall", FxSettings(reverb = 0.7f, eq = listOf(1f, 1f, 0f, 0f, 0f, 0f, 0f, 1f, 1f, 0f))),
    EightD("8D", FxSettings(orbit = 1f, orbitHeight = 0.3f, reverb = 0.14f, eq = listOf(1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 1f))),
}
