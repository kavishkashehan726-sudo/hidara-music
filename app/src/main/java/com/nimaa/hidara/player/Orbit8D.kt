package com.nimaa.hidara.player

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Where the 8D sound is right now, for the dial in the sound sheet. Written on the audio thread. */
object OrbitMotion {
    /** Radians, 0 straight ahead, positive to the right. */
    @Volatile var azimuth = 0f
    /** Radians, positive above the ears. */
    @Volatile var elevation = 0f
    /** When the audio thread last moved it, so the dial can tell a paused song from a playing one. */
    @Volatile var at = 0L
}

/**
 * 8D: the song carried round the listener's head, built on a spherical head
 * (Brown and Duda's model) so it is heard outside the head rather than as a pan:
 *
 * - The two channels become two sources a third of a turn apart that move together.
 * - Each ear hears each source late by the real travel time round a head (up to
 *   0.66 ms) and through a head-shadow filter: the near ear brighter, the far ear duller.
 * - Sound behind is a little darker than sound in front, which is how the ear
 *   tells the two apart; height moves a pinna notch between about 5 and 10 kHz.
 * - Bass under 120 Hz can stay in the middle (on by default), the way an engineer
 *   would mix it: the beat keeps its weight while everything above it travels.
 * - A small fixed room of early echoes stays still while the song moves, which is
 *   what makes it sound like it's in the room and not inside your head.
 *
 * Paths: round the head, or ear to ear through the front. Height lifts and dips it
 * twice a turn. Everything moves smoothly, so changes while it plays never click.
 */
class Orbit8D(private val rate: Int) {
    // Settings, set from the processor
    var amount = 0.0
    var rpm = 6.0
    var pendulum = false
    var height = 0.0
    var anchorBass = true
    var reverse = false
    var room = 0.5

    private var phase = 0.0
    private var mixNow = 0.0
    private var heightNow = 0.0
    private var roomNow = 0.0
    private var anchorNow = 1.0

    // Smoothed direction, unit vector (x right, y up, z ahead)
    private var dx = 0.0
    private var dy = 0.0
    private var dz = 1.0

    private val lowL = Crossover(rate, CROSSOVER_HZ)
    private val lowR = Crossover(rate, CROSSOVER_HZ)
    private val sources = Array(2) { Source(rate) }
    private val earlyBuf = DoubleArray((rate * 0.04).toInt() + 2)
    private var earlyAt = 0
    private val earlyTapsL = EARLY_L.map { (ms, g) -> (ms * rate / 1000.0).toInt() to g }
    private val earlyTapsR = EARLY_R.map { (ms, g) -> (ms * rate / 1000.0).toInt() to g }
    private var earlyToneL = 0.0
    private var earlyToneR = 0.0
    private val earlyCoef = exp(-2 * PI * 4500.0 / rate)

    private var block = 0

    /** Smoothing per control block (every [BLOCK] samples) and per sample. */
    private val blockSmooth = 1 - exp(-BLOCK / (0.06 * rate))
    private val sampleSmooth = 1 - exp(-1 / (0.05 * rate))

    /** Still fading out after being switched off. */
    val busy: Boolean get() = mixNow > 1e-4

    fun set(s: FxSettings) {
        amount = s.orbit.toDouble()
        rpm = s.orbitRpm.toDouble()
        pendulum = s.orbitPath == 1
        height = s.orbitHeight.toDouble()
        anchorBass = s.orbitBass
        reverse = s.orbitReverse
        room = s.orbitRoom.toDouble()
    }

    /** Processes one stereo frame in place. */
    fun process(frame: DoubleArray) {
        if (block == 0) control()
        block = (block + 1) % BLOCK
        mixNow += (amount - mixNow) * sampleSmooth
        roomNow += (room - roomNow) * sampleSmooth
        anchorNow += ((if (anchorBass) 1.0 else 0.0) - anchorNow) * sampleSmooth

        val inL = frame[0]
        val inR = frame[1]
        // Bass in the middle: split each side at 120 Hz (Linkwitz-Riley, which adds back flat)
        val lowLeft = lowL.low(inL)
        val highLeft = lowL.high(inL)
        val lowRight = lowR.low(inR)
        val highRight = lowR.high(inR)
        val sendL = highLeft + lowLeft * (1 - anchorNow)
        val sendR = highRight + lowRight * (1 - anchorNow)
        val keep = (lowLeft + lowRight) * 0.5 * anchorNow

        var earL = 0.0
        var earR = 0.0
        sources[0].process(sendL)
        sources[1].process(sendR)
        for (s in sources) {
            earL += s.outL
            earR += s.outR
        }

        // The still room: a few side-wall echoes of what's moving, slightly duller, each ear its own
        val mono = (sendL + sendR) * 0.5
        earlyBuf[earlyAt] = mono
        var echoL = 0.0
        var echoR = 0.0
        for ((d, g) in earlyTapsL) echoL += earlyBuf[(earlyAt - d + earlyBuf.size) % earlyBuf.size] * g
        for ((d, g) in earlyTapsR) echoR += earlyBuf[(earlyAt - d + earlyBuf.size) % earlyBuf.size] * g
        earlyAt = (earlyAt + 1) % earlyBuf.size
        earlyToneL = echoL * (1 - earlyCoef) + earlyToneL * earlyCoef
        earlyToneR = echoR * (1 - earlyCoef) + earlyToneR * earlyCoef
        val roomGain = roomNow * 0.55

        val wetL = (earL * TRIM + earlyToneL * roomGain) / (1 + roomNow * 0.18) + keep
        val wetR = (earR * TRIM + earlyToneR * roomGain) / (1 + roomNow * 0.18) + keep
        // Equal power between the song as it was and the song going round
        val w = sin(mixNow * PI / 2)
        val d = cos(mixNow * PI / 2)
        // With bass in the middle the song as it was goes through the same split and back
        // together, so halfway amounts don't cancel round 120 Hz
        val dryL = inL * (1 - anchorNow) + (lowLeft + highLeft) * anchorNow
        val dryR = inR * (1 - anchorNow) + (lowRight + highRight) * anchorNow
        frame[0] = dryL * d + wetL * w
        frame[1] = dryR * d + wetR * w
    }

    /** Moves the sources on, every few samples. */
    private fun control() {
        val step = 2 * PI * rpm / 60.0 * BLOCK / rate
        phase += if (reverse) -step else step
        if (phase > 2 * PI) phase -= 2 * PI
        if (phase < 0) phase += 2 * PI
        heightNow += (height - heightNow) * blockSmooth
        val azimuth = if (pendulum) PI / 2 * sin(phase) else phase
        val elevation = heightNow * (PI / 4) * sin(2 * phase)
        // Smooth the direction itself, so switching path or direction glides instead of jumping
        val tx = sin(azimuth) * cos(elevation)
        val ty = sin(elevation)
        val tz = cos(azimuth) * cos(elevation)
        dx += (tx - dx) * blockSmooth
        dy += (ty - dy) * blockSmooth
        dz += (tz - dz) * blockSmooth
        val n = sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(1e-6)
        dx /= n; dy /= n; dz /= n
        val az = kotlin.math.atan2(dx, dz)
        val el = kotlin.math.asin(dy.coerceIn(-1.0, 1.0))
        OrbitMotion.azimuth = az.toFloat()
        OrbitMotion.elevation = el.toFloat()
        OrbitMotion.at = System.nanoTime()
        sources[0].aim(az - SPREAD, el)
        sources[1].aim(az + SPREAD, el)
    }

    /** One moving source and what each ear hears of it. */
    private class Source(private val rate: Int) {
        private val buf = DoubleArray(64)
        private var at = 0
        private val shadowL = Shadow(rate)
        private val shadowR = Shadow(rate)
        private val notch = Biquad2()
        private var rear = 0.0
        private var rearTarget = 0.0
        private var rearLow = 0.0
        private val rearCoef = exp(-2 * PI * 3000.0 / rate)
        private var delayL = 0.0
        private var delayR = 0.0
        private var delayLTarget = 0.0
        private var delayRTarget = 0.0
        var outL = 0.0
        var outR = 0.0

        fun aim(azimuth: Double, elevation: Double) {
            val x = sin(azimuth) * cos(elevation)
            val z = cos(azimuth) * cos(elevation)
            // Angle from each ear's axis to the source
            val toRight = acos(x.coerceIn(-1.0, 1.0))
            val toLeft = acos((-x).coerceIn(-1.0, 1.0))
            shadowR.aim(alpha(toRight))
            shadowL.aim(alpha(toLeft))
            delayRTarget = travel(toRight) * rate
            delayLTarget = travel(toLeft) * rate
            rearTarget = (-z).coerceAtLeast(0.0) * 0.45
            // Pinna: a notch that climbs with the source, from about 5.5 kHz below to 10 kHz above
            val up = (elevation / (PI / 2)).coerceIn(-1.0, 1.0)
            notch.peaking(rate, 7500.0 + up * 2500.0, -4.0 * (0.4 + 0.6 * abs(up)), 2.0)
        }

        fun process(x: Double) {
            // Behind is darker: take some of the highs off as it goes round the back
            rear += (rearTarget - rear) * 0.002
            rearLow = x * (1 - rearCoef) + rearLow * rearCoef
            var s = x - (x - rearLow) * rear
            s = notch.process(s)
            buf[at] = s
            delayL += (delayLTarget - delayL) * 0.002
            delayR += (delayRTarget - delayR) * 0.002
            outL = shadowL.process(read(delayL))
            outR = shadowR.process(read(delayR))
            at = (at + 1) % buf.size
        }

        private fun read(delay: Double): Double {
            var pos = at - delay
            while (pos < 0) pos += buf.size
            val i = pos.toInt()
            val f = pos - i
            val a = buf[i % buf.size]
            val b = buf[(i + 1) % buf.size]
            return a + (b - a) * f
        }
    }

    /**
     * Brown and Duda's head shadow: one pole fixed at the head's own frequency, one zero
     * that moves with the angle. Near ear (angle 0) gets up to +6 dB of highs, the far
     * side is dulled. Bilinear transform, coefficient glided per sample.
     */
    private class Shadow(rate: Int) {
        private val k = 2.0 * rate
        private val beta = 2 * SOUND / HEAD
        private var alpha = 1.0
        private var alphaTarget = 1.0
        private var x1 = 0.0
        private var y1 = 0.0

        fun aim(a: Double) { alphaTarget = a }

        fun process(x: Double): Double {
            alpha += (alphaTarget - alpha) * 0.002
            val norm = beta + k
            val b0 = (beta + alpha * k) / norm
            val b1 = (beta - alpha * k) / norm
            val a1 = (beta - k) / norm
            val y = b0 * x + b1 * x1 - a1 * y1
            x1 = x
            y1 = y
            return y
        }
    }

    /** Linkwitz-Riley 4th order split: two Butterworth stages each side. */
    private class Crossover(rate: Int, hz: Double) {
        private val lp1 = Biquad2().also { it.lowpass(rate, hz) }
        private val lp2 = Biquad2().also { it.lowpass(rate, hz) }
        private val hp1 = Biquad2().also { it.highpass(rate, hz) }
        private val hp2 = Biquad2().also { it.highpass(rate, hz) }
        fun low(x: Double) = lp2.process(lp1.process(x))
        // Fourth-order bands are in phase with each other, so low + high is the whole song again
        fun high(x: Double) = hp2.process(hp1.process(x))
    }

    private class Biquad2 {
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

        fun lowpass(rate: Int, hz: Double) {
            val w = 2 * PI * hz / rate
            val alpha = sin(w) / (2 * SQRT_HALF)
            val c = cos(w)
            set((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + alpha, -2 * c, 1 - alpha)
        }

        fun highpass(rate: Int, hz: Double) {
            val w = 2 * PI * hz / rate
            val alpha = sin(w) / (2 * SQRT_HALF)
            val c = cos(w)
            set((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + alpha, -2 * c, 1 - alpha)
        }

        fun peaking(rate: Int, hz: Double, db: Double, q: Double) {
            val a = 10.0.pow(db / 40)
            val w = 2 * PI * hz.coerceAtMost(rate * 0.45) / rate
            val alpha = sin(w) / (2 * q)
            set(1 + alpha * a, -2 * cos(w), 1 - alpha * a, 1 + alpha / a, -2 * cos(w), 1 - alpha / a)
        }
    }

    companion object {
        /** Samples between moves: about 0.7 ms, far finer than the ear follows. */
        private const val BLOCK = 32
        private const val CROSSOVER_HZ = 120.0
        /** Each channel sits this far either side of where the song is. */
        private const val SPREAD = PI / 6
        private const val HEAD = 0.0875
        private const val SOUND = 343.0
        private const val SQRT_HALF = 0.7071067811865476
        /** Keeps the turning song as loud as the song standing still (measured on noise). */
        private const val TRIM = 0.96

        /** Head shadow strength at [angle] from an ear: 2 facing it, about 0.3 on the far side. */
        fun alpha(angle: Double): Double {
            val min = 0.1
            val at = 5 * PI / 6
            return (1 + min / 2) + (1 - min / 2) * cos(angle / at * PI)
        }

        /** Seconds the sound takes to reach an ear at [angle] from it, going round the head. */
        fun travel(angle: Double): Double =
            if (angle < PI / 2) HEAD / SOUND * (1 - cos(angle)) else HEAD / SOUND * (1 + angle - PI / 2)

        private val EARLY_L = listOf(7.1 to 0.42, 11.9 to 0.33, 17.3 to 0.27, 23.8 to 0.21, 31.1 to 0.15)
        private val EARLY_R = listOf(8.4 to 0.40, 13.6 to 0.31, 19.7 to 0.25, 26.2 to 0.19, 33.5 to 0.14)
    }
}
