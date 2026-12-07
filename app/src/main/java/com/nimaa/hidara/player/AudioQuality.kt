package com.nimaa.hidara.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes

/** What's really playing, for the badge on Now Playing. Every field is what the player saw, never guessed. */
data class AudioQuality(
    val codec: String,
    val kbps: Int? = null,
    val sampleRate: Int? = null,
    val bits: Int? = null,
    val spatial: Boolean = false,
    val atmos: Boolean = false,
) {
    /** "OPUS · 141 kbps · 48 kHz", "FLAC · 24-bit · 96 kHz", with "Atmos" or "Spatial" at the end. */
    val label: String get() = buildList {
        add(codec)
        if (bits != null) add("$bits-bit")
        else if (kbps != null && kbps > 0) add("$kbps kbps")
        sampleRate?.takeIf { it > 0 }?.let { add(khz(it)) }
        if (atmos) add("Atmos") else if (spatial) add("Spatial")
    }.joinToString(" · ")

    companion object {
        /**
         * From the format the decoder got and what reached the speaker: a 24-bit file played
         * without hi-res output says 16-bit, because that's what you hear.
         */
        fun of(input: Format, outputEncoding: Int?, outputRate: Int?, knownKbps: Int?, spatial: Boolean): AudioQuality {
            val mime = input.sampleMimeType.orEmpty()
            val atmos = mime == MimeTypes.AUDIO_E_AC3_JOC
            val sourceBits = bitsOf(input.pcmEncoding)
            val outBits = when (outputEncoding) {
                null, Format.NO_VALUE -> null
                C.ENCODING_PCM_FLOAT -> 24
                else -> bitsOf(outputEncoding)
            }
            val bits = when {
                sourceBits == null -> null
                outBits == null -> sourceBits
                else -> minOf(sourceBits, outBits)
            }
            val rate = input.averageBitrate.takeIf { it > 0 } ?: input.bitrate.takeIf { it > 0 }
            return AudioQuality(
                codec = codecName(mime),
                kbps = rate?.let { it / 1000 } ?: knownKbps,
                sampleRate = (outputRate?.takeIf { it > 0 } ?: input.sampleRate.takeIf { it > 0 }),
                bits = bits,
                spatial = spatial,
                atmos = atmos,
            )
        }

        fun bitsOf(encoding: Int): Int? = when (encoding) {
            C.ENCODING_PCM_8BIT -> 8
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> 16
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 24
            C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN, C.ENCODING_PCM_FLOAT -> 32
            else -> null
        }

        fun codecName(mime: String): String = when (mime) {
            MimeTypes.AUDIO_OPUS -> "OPUS"
            MimeTypes.AUDIO_AAC -> "AAC"
            MimeTypes.AUDIO_FLAC -> "FLAC"
            MimeTypes.AUDIO_ALAC -> "ALAC"
            MimeTypes.AUDIO_RAW -> "PCM"
            MimeTypes.AUDIO_MPEG -> "MP3"
            MimeTypes.AUDIO_VORBIS -> "VORBIS"
            MimeTypes.AUDIO_E_AC3_JOC -> "E-AC-3"
            MimeTypes.AUDIO_E_AC3 -> "E-AC-3"
            MimeTypes.AUDIO_AC3 -> "AC-3"
            MimeTypes.AUDIO_AC4 -> "AC-4"
            else -> mime.substringAfter('/').uppercase().ifBlank { "AUDIO" }
        }

        private fun khz(hz: Int): String {
            val k = hz / 1000.0
            return if (hz % 1000 == 0) "${hz / 1000} kHz" else "%.1f kHz".format(java.util.Locale.ROOT, k)
        }
    }
}
