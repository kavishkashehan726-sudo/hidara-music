package com.nimaa.hidara.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.os.Build
import com.nimaa.hidara.data.Prefs

/**
 * The two effects that come from Android itself, on the player's audio
 * session: stereo widening, and the loudness boost volume levelling uses for
 * quiet songs. Equalizer, bass, drive and reverb are hidara's own
 * ([FxProcessor]), so they sound the same on every phone and as on desktop.
 * Phones differ in what they offer, so a failure only switches that effect off.
 *
 * Each effect is attached only while it's doing something, and never while the
 * sound goes to Bluetooth: on some phones (Samsung among them) an effect on the
 * session leaves Bluetooth headphones silent while the song plays on. When the
 * output changes, the effects are let go and attached afresh to the new route.
 */
class AudioEffects(context: Context, private val sessionId: Int) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var widen: Virtualizer? = null
    private var loudness: LoudnessEnhancer? = null
    private var widenPercent = 0
    private var boostMillibels = 0

    fun apply(prefs: Prefs) {
        widenPercent = prefs.widen
        refresh()
    }

    /** Boost for volume levelling, in millibels; 0 switches it off. */
    fun boost(millibels: Int) {
        boostMillibels = millibels.coerceAtLeast(0)
        refresh()
    }

    /** The output changed (Bluetooth connected, headphones out): start again on the new route. */
    fun rerouted() {
        drop()
        refresh()
    }

    fun release() = drop()

    private fun refresh() {
        val bluetooth = toBluetooth()
        if (widenPercent > 0 && !bluetooth) {
            val v = widen ?: create { Virtualizer(0, sessionId) }?.also { widen = it }
            v?.let {
                runCatching {
                    if (it.strengthSupported) it.setStrength((widenPercent * 10).toShort())
                    it.enabled = true
                }
            }
        } else {
            widen = free(widen)
        }
        if (boostMillibels > 0 && !bluetooth) {
            val l = loudness ?: create { LoudnessEnhancer(sessionId) }?.also { loudness = it }
            l?.let {
                runCatching {
                    it.setTargetGain(boostMillibels)
                    it.enabled = true
                }
            }
        } else {
            loudness = free(loudness)
        }
    }

    private fun drop() {
        widen = free(widen)
        loudness = free(loudness)
    }

    private fun <T : AudioEffect> create(make: () -> T): T? = runCatching(make).getOrNull()

    private fun <T : AudioEffect> free(effect: T?): T? {
        effect?.let {
            runCatching { it.enabled = false }
            runCatching { it.release() }
        }
        return null
    }

    /** Whether music is going to Bluetooth now (or, on older Android, whether Bluetooth audio is connected). */
    private fun toBluetooth(): Boolean {
        val manager = audio ?: return false
        val routed = if (Build.VERSION.SDK_INT >= 33) {
            runCatching { manager.getAudioDevicesForAttributes(MUSIC).map { it.type } }.getOrNull()
        } else {
            null
        }
        // Where the route can't be read, any Bluetooth audio connected counts: better no effect than no sound
        val types = routed ?: runCatching { manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type } }.getOrDefault(emptyList())
        return types.any { it in BLUETOOTH }
    }

    companion object {
        private val MUSIC: AudioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        private val BLUETOOTH: Set<Int> = buildSet {
            add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            add(AudioDeviceInfo.TYPE_BLUETOOTH_SCO)
            if (Build.VERSION.SDK_INT >= 31) {
                add(AudioDeviceInfo.TYPE_BLE_HEADSET)
                add(AudioDeviceInfo.TYPE_BLE_SPEAKER)
            }
            if (Build.VERSION.SDK_INT >= 33) add(AudioDeviceInfo.TYPE_BLE_BROADCAST)
        }
    }
}
