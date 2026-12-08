package com.nimaa.hidara.ui.social

import android.content.Context
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.social.Voice
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.theme.hidara
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Voice messages stop here, as the server allows. */
const val VOICE_MAX_MS = 60_000L

/**
 * Records a voice message: AAC at 64 kbps, mono, 44.1 kHz in an .m4a. Clear speech at about
 * 480 KB a minute, and every hidara (and the desktop app) plays it.
 */
class VoiceRecorder(private val context: Context) {
    private var recorder: MediaRecorder? = null
    private var started = 0L
    var file: File? = null
        private set

    fun start(): Boolean {
        stopQuietly()
        val out = File(context.cacheDir, "voice-" + System.currentTimeMillis() + ".m4a")
        val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else @Suppress("DEPRECATION") MediaRecorder()
        return try {
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioEncodingBitRate(64_000)
            r.setAudioSamplingRate(44_100)
            r.setAudioChannels(1)
            r.setMaxDuration(VOICE_MAX_MS.toInt() + 2_000)
            r.setOutputFile(out.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            file = out
            started = System.currentTimeMillis()
            true
        } catch (e: Exception) {
            r.release()
            out.delete()
            false
        }
    }

    val elapsed: Long get() = if (recorder == null) 0 else (System.currentTimeMillis() - started).coerceAtMost(VOICE_MAX_MS)

    /** Stops and answers the recording and its length, or null when it was too short to keep. */
    fun finish(): Pair<File, Long>? {
        val ms = elapsed
        val r = recorder ?: return null
        recorder = null
        val ok = runCatching { r.stop() }.isSuccess
        r.release()
        val out = file ?: return null
        file = null
        if (!ok || ms < 700) {
            out.delete()
            return null
        }
        return out to ms
    }

    fun cancel() {
        stopQuietly()
        file?.delete()
        file = null
    }

    private fun stopQuietly() {
        recorder?.let { runCatching { it.stop() }; it.release() }
        recorder = null
    }
}

/** One voice message playing at a time, across every chat. Pauses the music while it speaks. */
object VoicePlayback {
    val playing = MutableStateFlow<String?>(null)
    private var player: MediaPlayer? = null
    private var resumeMusic: (() -> Unit)? = null

    fun position(): Int = runCatching { player?.currentPosition ?: 0 }.getOrDefault(0)

    fun play(key: String, file: File, pauseMusic: () -> Boolean, resume: () -> Unit) {
        stop()
        val p = MediaPlayer()
        try {
            p.setDataSource(file.absolutePath)
            p.setOnCompletionListener { stop() }
            p.prepare()
            if (pauseMusic()) resumeMusic = resume
            p.start()
            player = p
            playing.value = key
        } catch (e: Exception) {
            p.release()
        }
    }

    fun stop() {
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        playing.value = null
        resumeMusic?.invoke()
        resumeMusic = null
    }
}

fun clock(ms: Long): String {
    val s = (ms / 1000).toInt()
    return "%d:%02d".format(s / 60, s % 60)
}

/** A voice message inside its bubble: play or pause, how far along, how long. */
@Composable
fun VoiceBubble(voice: Voice, id: String, mine: Boolean) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    val toast = com.nimaa.hidara.ui.components.LocalToast.current
    val failed = stringResource(R.string.soc_voice_failed)
    val now by VoicePlayback.playing.collectAsState()
    val on = now == id
    var progress by remember { mutableFloatStateOf(0f) }
    var loading by remember { mutableLongStateOf(0L) }
    LaunchedEffect(on) {
        progress = 0f
        while (on) {
            progress = (VoicePlayback.position().toFloat() / voice.ms.coerceAtLeast(1)).coerceIn(0f, 1f)
            delay(80)
        }
    }
    val tint = if (mine) Color.White else hidara.accent
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
        Icon(
            painterResource(if (on) R.drawable.ph_pause_fill else R.drawable.ph_play_fill),
            stringResource(if (on) R.string.soc_voice_pause else R.string.soc_voice_play),
            tint = if (mine) hidara.accent else Color.White,
            modifier = Modifier.size(38.dp).clip(CircleShape).background(if (mine) Color.White else hidara.accent)
                .bounceClick {
                    if (on) VoicePlayback.stop()
                    else if (loading == 0L) scope.launch {
                        loading = System.currentTimeMillis()
                        val file = graph.social.voiceFile(voice)
                        loading = 0L
                        if (file == null) toast.showSnackbar(failed)
                        else VoicePlayback.play(
                            id, file,
                            pauseMusic = { graph.player.isPlaying.value.also { if (it) graph.player.pause() } },
                            resume = { if (!graph.player.isPlaying.value) graph.player.toggle() },
                        )
                    }
                }.padding(10.dp),
        )
        Column(Modifier.padding(start = 10.dp).width(150.dp)) {
            // A simple level line: filled as it plays
            Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(tint.copy(alpha = 0.3f))) {
                Box(Modifier.fillMaxWidth(progress).fillMaxHeight().clip(CircleShape).background(tint))
            }
            Row(Modifier.fillMaxWidth().padding(top = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    if (on) clock((progress * voice.ms).toLong()) else clock(voice.ms),
                    style = MaterialTheme.typography.labelSmall, color = if (mine) Color.White.copy(alpha = 0.85f) else hidara.fg2,
                )
                Icon(painterResource(R.drawable.ph_microphone_fill), null, tint = tint.copy(alpha = 0.8f), modifier = Modifier.size(14.dp))
            }
        }
    }
}

/** In place of the composer while recording: a red dot, the time, delete, send. */
@Composable
fun RecordingBar(elapsed: Long, onCancel: () -> Unit, onSend: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painterResource(R.drawable.ph_trash), stringResource(R.string.soc_voice_cancel), tint = hidara.danger,
            modifier = Modifier.size(46.dp).clip(CircleShape).bounceClick(onClick = onCancel).padding(11.dp),
        )
        Row(
            Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(22.dp)).background(hidara.bg1).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val pulse by androidx.compose.animation.core.rememberInfiniteTransition(label = "rec").animateFloat(
                initialValue = 1f,
                targetValue = 0.25f,
                animationSpec = androidx.compose.animation.core.infiniteRepeatable<Float>(androidx.compose.animation.core.tween(700), androidx.compose.animation.core.RepeatMode.Reverse),
                label = "dot",
            )
            Box(Modifier.size(10.dp).clip(CircleShape).background(hidara.danger.copy(alpha = pulse)))
            Text(clock(elapsed), style = MaterialTheme.typography.titleSmall, color = hidara.fg0, modifier = Modifier.padding(start = 10.dp))
            Text(
                if (elapsed >= VOICE_MAX_MS) stringResource(R.string.soc_voice_limit) else " / " + clock(VOICE_MAX_MS),
                style = MaterialTheme.typography.labelMedium, color = hidara.fg2, modifier = Modifier.padding(start = 6.dp),
            )
        }
        Icon(
            painterResource(R.drawable.ph_paper_plane_right_fill), stringResource(R.string.soc_voice_send), tint = Color.White,
            modifier = Modifier.padding(start = 6.dp).size(46.dp).clip(CircleShape).background(hidara.accent).bounceClick(onClick = onSend).padding(12.dp),
        )
    }
}
