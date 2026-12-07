package com.nimaa.hidara.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Turns 8, 24 and 32-bit PCM (WAV files, hi-res decoders) into 32-bit float before the
 * effects, so they see one of the two formats they work in and no bit of the source is lost.
 * 16-bit and float go straight through.
 */
@UnstableApi
class HiResInput : BaseAudioProcessor() {
    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat = when (inputAudioFormat.encoding) {
        C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> AudioProcessor.AudioFormat.NOT_SET
        C.ENCODING_PCM_8BIT, C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN,
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN ->
            AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, C.ENCODING_PCM_FLOAT)
        else -> throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val encoding = inputAudioFormat.encoding
        val inBytes = when (encoding) {
            C.ENCODING_PCM_8BIT -> 1
            C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> 3
            else -> 4
        }
        val frames = inputBuffer.remaining() / inBytes
        if (frames == 0) return
        val out = replaceOutputBuffer(frames * 4).order(ByteOrder.nativeOrder())
        val position = inputBuffer.position()
        val limit = position + frames * inBytes
        var i = position
        while (i < limit) {
            out.putFloat(sample(inputBuffer, i, encoding))
            i += inBytes
        }
        inputBuffer.position(inputBuffer.limit())
        out.flip()
    }

    companion object {
        /** One sample at [at] as -1..1. Little-endian unless the encoding says otherwise. */
        fun sample(b: ByteBuffer, at: Int, encoding: Int): Float = when (encoding) {
            C.ENCODING_PCM_8BIT -> ((b.get(at).toInt() and 0xFF) - 128) / 128f
            C.ENCODING_PCM_24BIT ->
                (((b.get(at).toInt() and 0xFF) or ((b.get(at + 1).toInt() and 0xFF) shl 8) or (b.get(at + 2).toInt() shl 16))) / 8_388_608f
            C.ENCODING_PCM_24BIT_BIG_ENDIAN ->
                (((b.get(at + 2).toInt() and 0xFF) or ((b.get(at + 1).toInt() and 0xFF) shl 8) or (b.get(at).toInt() shl 16))) / 8_388_608f
            C.ENCODING_PCM_32BIT ->
                (((b.get(at).toInt() and 0xFF) or ((b.get(at + 1).toInt() and 0xFF) shl 8) or ((b.get(at + 2).toInt() and 0xFF) shl 16) or (b.get(at + 3).toInt() shl 24)) / 2_147_483_648.0).toFloat()
            C.ENCODING_PCM_32BIT_BIG_ENDIAN ->
                (((b.get(at + 3).toInt() and 0xFF) or ((b.get(at + 2).toInt() and 0xFF) shl 8) or ((b.get(at + 1).toInt() and 0xFF) shl 16) or (b.get(at).toInt() shl 24)) / 2_147_483_648.0).toFloat()
            else -> 0f
        }
    }
}
