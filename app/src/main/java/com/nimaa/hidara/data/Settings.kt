package com.nimaa.hidara.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.nimaa.hidara.data.stream.StreamQuality
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val Context.store by preferencesDataStore("settings")

/**
 * Where lyrics come from. Auto asks them all at once and takes the first timed
 * answer in this order (word-timed sources lead); the others ask one source.
 * [key] is how a source is named in the lyrics cache.
 */
enum class LyricsSource(val key: String, val label: String, val wordTimed: Boolean) {
    Auto("auto", "Auto", false),
    BetterLyrics("betterlyrics", "BetterLyrics", true),
    LyricsPlus("lyricsplus", "LyricsPlus", true),
    SimpMusic("simpmusic", "SimpMusic", true),
    Lrclib("lrclib", "LRCLIB", false),
    KuGou("kugou", "KuGou", false),
    Unison("unison", "Unison", true),
    YouTube("youtube", "YouTube Music", false),
    ;

    companion object {
        fun byKey(key: String): LyricsSource? = entries.firstOrNull { it.key == key }
    }
}

/**
 * How one song hands over to the next: [Fade] dips each song to silence at its ends,
 * [Crossfade] plays the next over the end of this one, and [AutoMix] picks the moment
 * from the music itself: when the outro fades, on a beat, and never inside an album.
 */
enum class Transition { Fade, Crossfade, AutoMix }

/** Everything the person can change, with the defaults a first run gets. */
data class Prefs(
    val qualityWifi: StreamQuality = StreamQuality.High,
    val qualityMobile: StreamQuality = StreamQuality.Low,
    val downloadQuality: StreamQuality = StreamQuality.High,
    val levelVolume: Boolean = true,
    val fadeSeconds: Int = 0,
    val transition: Transition = Transition.Fade,
    val autoplay: Boolean = true,
    val haptics: Boolean = false,
    val bassPulse: Boolean = true,
    val lyricsSource: LyricsSource = LyricsSource.Auto,
    /** A translation under each lyric line, into [lyricsTranslateTo] (blank: the phone's language). */
    val lyricsTranslate: Boolean = false,
    val lyricsTranslateTo: String = "",
    /** Lines in other scripts also shown in Latin letters. */
    val lyricsRomanise: Boolean = false,
    val coverColors: Boolean = true,
    val pureBlack: Boolean = false,
    /** "dark" (the default), "light", or "system" to follow the phone. */
    val appearance: String = "dark",
    /** The app's tint as ARGB; 0 keeps hidara's own orange. */
    val accentColor: Int = 0,
    val ytmReportPlays: Boolean = true,
    val ytmCountElsewhere: Boolean = true,
    val ytmSyncLikes: Boolean = true,
    /** The sound effects (equalizer, slowed, reverb...), as on desktop. */
    val fxOn: Boolean = false,
    /** A preset's name, or "Custom" once a control was moved. */
    val fxPreset: String = "Flat",
    /** FxSettings.encode() */
    val fx: String = "",
    /** Stereo widening, 0..100 */
    val widen: Int = 0,
    val onboarded: Boolean = false,
    val cacheMb: Int = 512,
    /** Liked songs download by themselves on Wi-Fi. */
    val autoDownloadLiked: Boolean = false,
    /** Website APK: download new versions on Wi-Fi and install them while nothing plays. */
    val autoUpdate: Boolean = true,
    /** How the cover sits in Now Playing: PlayerStyle's name. */
    val playerStyle: String = "Classic",
    /** Skip the silent parts of songs (long gaps, quiet intros). */
    val skipSilence: Boolean = false,
    /** Float output: 24-bit files keep their full resolution (speed, pitch and silence skipping are off). */
    val hiResOutput: Boolean = false,
    /** Play an album's moving cover in Now Playing when it has one. */
    val motionCovers: Boolean = true,
    /**
     * Lite mode, for phones that struggle: no blur or glass, no moving covers, no glow on the lyrics,
     * fewer animations. Starts on by itself on phones Android counts as low on memory.
     */
    val lowEnd: Boolean = false,
    /** The "sound effects are here" hint on Now Playing has been shown. */
    val fxHintSeen: Boolean = false,
)

class Settings(private val context: Context, scope: CoroutineScope) {
    /** Android's own word on it, or under 3 GB of memory: Lite mode starts on, until the person says otherwise. */
    private val lowEndPhone: Boolean by lazy {
        val am = context.getSystemService(android.app.ActivityManager::class.java)
        val info = android.app.ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        am?.isLowRamDevice == true || (info.totalMem in 1 until 3L * 1024 * 1024 * 1024)
    }

    private object K {
        val qualityWifi = stringPreferencesKey("quality_wifi")
        val qualityMobile = stringPreferencesKey("quality_mobile")
        val downloadQuality = stringPreferencesKey("download_quality")
        val levelVolume = booleanPreferencesKey("level_volume")
        val fadeSeconds = intPreferencesKey("fade_seconds")
        val transition = stringPreferencesKey("transition")
        val autoplay = booleanPreferencesKey("autoplay")
        val haptics = booleanPreferencesKey("haptics")
        val bassPulse = booleanPreferencesKey("bass_pulse")
        val lyricsSource = stringPreferencesKey("lyrics_source")
        val lyricsTranslate = booleanPreferencesKey("lyrics_translate")
        val lyricsTranslateTo = stringPreferencesKey("lyrics_translate_to")
        val lyricsRomanise = booleanPreferencesKey("lyrics_romanise")
        val coverColors = booleanPreferencesKey("cover_colors")
        val pureBlack = booleanPreferencesKey("pure_black")
        val appearance = stringPreferencesKey("appearance")
        val accentColor = androidx.datastore.preferences.core.intPreferencesKey("accent_color")
        val ytmReportPlays = booleanPreferencesKey("ytm_report_plays")
        val ytmCountElsewhere = booleanPreferencesKey("ytm_count_elsewhere")
        val ytmSyncLikes = booleanPreferencesKey("ytm_sync_likes")
        val fxOn = booleanPreferencesKey("fx_on")
        val fxPreset = stringPreferencesKey("fx_preset")
        val fx = stringPreferencesKey("fx")
        val widen = intPreferencesKey("widen")
        val onboarded = booleanPreferencesKey("onboarded")
        val cacheMb = intPreferencesKey("cache_mb")
        val autoDownloadLiked = booleanPreferencesKey("auto_download_liked")
        val autoUpdate = booleanPreferencesKey("auto_update")
        val playerStyle = stringPreferencesKey("player_style")
        val skipSilence = booleanPreferencesKey("skip_silence")
        val hiResOutput = booleanPreferencesKey("hires_output")
        val motionCovers = booleanPreferencesKey("motion_covers")
        val lowEnd = booleanPreferencesKey("low_end")
        val fxHintSeen = booleanPreferencesKey("fx_hint_seen")
    }

    private inline fun <reified E : Enum<E>> Preferences.enum(key: Preferences.Key<String>, fallback: E): E =
        this[key]?.let { name -> enumValues<E>().firstOrNull { it.name == name } } ?: fallback

    private fun read(p: Preferences): Prefs {
        val d = Prefs()
        return Prefs(
            qualityWifi = StreamQuality.named(p[K.qualityWifi]) ?: d.qualityWifi,
            qualityMobile = StreamQuality.named(p[K.qualityMobile]) ?: d.qualityMobile,
            downloadQuality = StreamQuality.named(p[K.downloadQuality]) ?: d.downloadQuality,
            levelVolume = p[K.levelVolume] ?: d.levelVolume,
            fadeSeconds = p[K.fadeSeconds] ?: d.fadeSeconds,
            transition = p.enum(K.transition, d.transition),
            autoplay = p[K.autoplay] ?: d.autoplay,
            haptics = p[K.haptics] ?: d.haptics,
            bassPulse = p[K.bassPulse] ?: d.bassPulse,
            lyricsSource = p.enum(K.lyricsSource, d.lyricsSource),
            lyricsTranslate = p[K.lyricsTranslate] ?: d.lyricsTranslate,
            lyricsTranslateTo = p[K.lyricsTranslateTo] ?: d.lyricsTranslateTo,
            lyricsRomanise = p[K.lyricsRomanise] ?: d.lyricsRomanise,
            coverColors = p[K.coverColors] ?: d.coverColors,
            pureBlack = p[K.pureBlack] ?: d.pureBlack,
            appearance = p[K.appearance] ?: d.appearance,
            accentColor = p[K.accentColor] ?: d.accentColor,
            ytmReportPlays = p[K.ytmReportPlays] ?: d.ytmReportPlays,
            ytmCountElsewhere = p[K.ytmCountElsewhere] ?: d.ytmCountElsewhere,
            ytmSyncLikes = p[K.ytmSyncLikes] ?: d.ytmSyncLikes,
            fxOn = p[K.fxOn] ?: d.fxOn,
            fxPreset = (p[K.fxPreset] ?: d.fxPreset).let { if (it == "Spatial") "8D" else it },
            fx = p[K.fx] ?: d.fx,
            widen = p[K.widen] ?: d.widen,
            onboarded = p[K.onboarded] ?: d.onboarded,
            cacheMb = p[K.cacheMb] ?: d.cacheMb,
            autoDownloadLiked = p[K.autoDownloadLiked] ?: d.autoDownloadLiked,
            autoUpdate = p[K.autoUpdate] ?: d.autoUpdate,
            playerStyle = p[K.playerStyle] ?: d.playerStyle,
            skipSilence = p[K.skipSilence] ?: d.skipSilence,
            hiResOutput = p[K.hiResOutput] ?: d.hiResOutput,
            motionCovers = p[K.motionCovers] ?: d.motionCovers,
            lowEnd = p[K.lowEnd] ?: lowEndPhone,
            fxHintSeen = p[K.fxHintSeen] ?: d.fxHintSeen,
        )
    }

    private val _ready = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** True once the settings file has been read, so a returning person never sees the first-run screens. */
    val ready: StateFlow<Boolean> = _ready

    /** Current settings; starts at the defaults until the file is read. */
    val prefs: StateFlow<Prefs> = context.store.data
        .map { read(it).also { _ready.value = true } }
        .stateIn(scope, SharingStarted.Eagerly, Prefs())

    private val writer = scope

    fun update(change: Prefs.() -> Prefs) {
        writer.launch {
            context.store.edit { p ->
                val next = read(p).change()
                p[K.qualityWifi] = next.qualityWifi.name
                p[K.qualityMobile] = next.qualityMobile.name
                p[K.downloadQuality] = next.downloadQuality.name
                p[K.levelVolume] = next.levelVolume
                p[K.fadeSeconds] = next.fadeSeconds
                p[K.transition] = next.transition.name
                p[K.autoplay] = next.autoplay
                p[K.haptics] = next.haptics
                p[K.bassPulse] = next.bassPulse
                p[K.lyricsSource] = next.lyricsSource.name
                p[K.lyricsTranslate] = next.lyricsTranslate
                p[K.lyricsTranslateTo] = next.lyricsTranslateTo
                p[K.lyricsRomanise] = next.lyricsRomanise
                p[K.coverColors] = next.coverColors
                p[K.pureBlack] = next.pureBlack
                p[K.appearance] = next.appearance
                p[K.accentColor] = next.accentColor
                p[K.ytmReportPlays] = next.ytmReportPlays
                p[K.ytmCountElsewhere] = next.ytmCountElsewhere
                p[K.ytmSyncLikes] = next.ytmSyncLikes
                p[K.fxOn] = next.fxOn
                p[K.fxPreset] = next.fxPreset
                p[K.fx] = next.fx
                p[K.widen] = next.widen
                p[K.onboarded] = next.onboarded
                p[K.cacheMb] = next.cacheMb
                p[K.autoDownloadLiked] = next.autoDownloadLiked
                p[K.autoUpdate] = next.autoUpdate
                p[K.playerStyle] = next.playerStyle
                p[K.skipSilence] = next.skipSilence
                p[K.hiResOutput] = next.hiResOutput
                p[K.motionCovers] = next.motionCovers
                p[K.lowEnd] = next.lowEnd
                p[K.fxHintSeen] = next.fxHintSeen
            }
        }
    }

    /** Small values that aren't settings: the YouTube Music history snapshot, the saved queue. */
    suspend fun putRaw(key: String, value: String?) {
        context.store.edit { p ->
            val k = stringPreferencesKey("raw_$key")
            if (value == null) p.remove(k) else p[k] = value
        }
    }

    suspend fun getRaw(key: String): String? = context.store.data.first()[stringPreferencesKey("raw_$key")]
}

/** Moving covers are on, and the phone isn't in Lite mode. */
val Prefs.moving: Boolean get() = motionCovers && !lowEnd
