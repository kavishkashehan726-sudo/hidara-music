package com.nimaa.hidara.ui.player

import android.content.Context
import android.media.AudioManager
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nimaa.hidara.R
import com.nimaa.hidara.ui.components.formatTime
import com.nimaa.hidara.ui.theme.CoverColors
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

/** White at the strengths the player uses for text and tracks. */
internal object Ink {
    val full = Color.White
    val soft = Color.White.copy(alpha = 0.62f)
    val faint = Color.White.copy(alpha = 0.25f)
    val ghost = Color.White.copy(alpha = 0.12f)
}

/**
 * The thin seek bar: a hairline that thickens under the finger, the elapsed
 * time under its start and the time left under its end. [middle] sits
 * between the two (a problem, the source).
 */
private const val SHEEN_SWEEP_MS = 1_200
private const val SHEEN_BAND = 0.34f
private const val LOADING_MIN_MS = 500L
private const val SHEEN_MORPH_MS = 340

@Composable
fun ThinSlider(
    progress: Float,
    onSeek: (Float) -> Unit,
    left: String,
    right: String,
    modifier: Modifier = Modifier,
    marker: Float? = null,
    buffering: Boolean = false,
    middle: (@Composable () -> Unit)? = null,
) {
    var dragging by remember { mutableStateOf(false) }
    var dragAt by remember { mutableFloatStateOf(0f) }
    val shown = if (dragging) dragAt else progress
    val thick by animateDpAsState(if (dragging) 10.dp else 5.dp, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium), label = "thick")
    val haptics = LocalHapticFeedback.current
    // The sheen holds for a minimum beat so a quick buffer doesn't blink
    var sheenVisible by remember { mutableStateOf(buffering) }
    var sheenStart by remember { mutableStateOf(System.nanoTime()) }
    LaunchedEffect(buffering) {
        if (buffering) {
            sheenStart = System.nanoTime()
            sheenVisible = true
        } else {
            val remaining = LOADING_MIN_MS - (System.nanoTime() - sheenStart) / 1_000_000L
            if (remaining > 0) delay(remaining)
            sheenVisible = false
        }
    }
    val fillFactor by animateFloatAsState(if (sheenVisible) 0f else 1f, tween(SHEEN_MORPH_MS, easing = androidx.compose.animation.core.FastOutSlowInEasing), label = "fillFactor")
    Column(modifier) {
        BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .height(28.dp)
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { at ->
                            dragging = true
                            dragAt = (at.x / size.width).coerceIn(0f, 1f)
                        },
                        onDragEnd = {
                            onSeek(dragAt)
                            haptics.performHapticFeedback(HapticFeedbackType.GestureEnd)
                            dragging = false
                        },
                        onDragCancel = { dragging = false },
                        onHorizontalDrag = { change, _ -> dragAt = (change.position.x / size.width).coerceIn(0f, 1f) },
                    )
                }
                .pointerInput(Unit) { detectTapGestures { at -> onSeek((at.x / size.width).coerceIn(0f, 1f)) } },
            contentAlignment = Alignment.CenterStart,
        ) {
            val grow by animateFloatAsState(if (dragging) 1.02f else 1f, label = "grow")
            Box(
                Modifier.fillMaxWidth().height(thick).graphicsLayer { scaleX = grow }.clip(CircleShape).background(Ink.faint),
            ) {
                val filled = shown.coerceIn(0f, 1f) * fillFactor
                if (filled > 0f) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(filled).background(if (dragging) Ink.full else Ink.full.copy(alpha = 0.85f)))
                }
            }
            // Traveling sheen while buffering: a band of light sweeping the bar
            androidx.compose.animation.AnimatedVisibility(
                visible = sheenVisible,
                enter = fadeIn(tween(SHEEN_MORPH_MS, easing = androidx.compose.animation.core.FastOutSlowInEasing)) +
                    scaleIn(tween(SHEEN_MORPH_MS, easing = androidx.compose.animation.core.FastOutSlowInEasing), initialScale = 0f, transformOrigin = TransformOrigin(0f, 0.5f)),
                exit = fadeOut(tween(SHEEN_MORPH_MS, easing = androidx.compose.animation.core.FastOutSlowInEasing)),
            ) {
                BufferingSheen(thick)
            }
            // The Best Part: a small dot over the bar where the most-replayed bit starts
            if (marker != null && marker in 0f..1f) {
                val dot = 7.dp
                Box(
                    Modifier
                        .offset(x = (maxWidth - dot) * marker)
                        .size(dot)
                        .clip(CircleShape)
                        .background(if (shown >= marker) Ink.faint else Ink.full),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(left, style = MaterialTheme.typography.labelMedium, color = if (dragging) Ink.full else Ink.soft, modifier = Modifier.width(56.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { middle?.invoke() }
            Text(right, style = MaterialTheme.typography.labelMedium, color = if (dragging) Ink.full else Ink.soft, textAlign = TextAlign.End, modifier = Modifier.width(56.dp))
        }
    }
}

/** A band of light that travels the bar's full width while buffering. */
@Composable
private fun BufferingSheen(height: androidx.compose.ui.unit.Dp) {
    val transition = rememberInfiniteTransition(label = "sheen")
    val sweep by transition.animateFloat(
        initialValue = -SHEEN_BAND,
        targetValue = 1f + SHEEN_BAND,
        animationSpec = infiniteRepeatable(tween(SHEEN_SWEEP_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "sheenSweep",
    )
    Canvas(Modifier.fillMaxWidth().height(height).clip(CircleShape).clipToBounds()) {
        val w = size.width
        val band = w * SHEEN_BAND
        val center = w * sweep
        drawRect(
            Brush.horizontalGradient(
                0f to Color.Transparent,
                0.4f to Color.White.copy(alpha = 0.6f),
                0.5f to Color.White.copy(alpha = 0.72f),
                0.6f to Color.White.copy(alpha = 0.6f),
                1f to Color.Transparent,
                startX = center - band / 2,
                endX = center + band / 2,
            ),
        )
    }
}

/** "1:12" and "-2:31": time gone, and time left. */
fun times(position: Long, duration: Long): Pair<String, String> =
    formatTime(position) to "-" + formatTime((duration - position).coerceAtLeast(0))

/** The phone's media volume, between a quiet and a loud speaker; follows the volume keys too. */
@Composable
fun VolumeRow(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val audio = remember { context.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val max = remember { audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1) }
    var level by remember { mutableFloatStateOf(audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        while (true) {
            if (!dragging) level = audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()
            delay(400)
        }
    }
    fun set(f: Float) {
        level = f
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (f * max).toInt().coerceIn(0, max), 0)
    }
    val thick by animateDpAsState(if (dragging) 10.dp else 5.dp, label = "vthick")
    Row(modifier.fillMaxWidth().height(32.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ph_speaker_low_fill), null, tint = Ink.soft, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(12.dp))
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .pointerInput(Unit) {
                    detectHorizontalDragGestures(
                        onDragStart = { dragging = true; set((it.x / size.width).coerceIn(0f, 1f)) },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                        onHorizontalDrag = { change, _ -> set((change.position.x / size.width).coerceIn(0f, 1f)) },
                    )
                }
                .pointerInput(Unit) { detectTapGestures { set((it.x / size.width).coerceIn(0f, 1f)) } },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(thick).clip(CircleShape).background(Ink.faint)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(level.coerceIn(0f, 1f)).background(if (dragging) Ink.full else Ink.full.copy(alpha = 0.85f)))
            }
        }
        Spacer(Modifier.width(12.dp))
        Icon(painterResource(R.drawable.ph_speaker_high_fill), null, tint = Ink.soft, modifier = Modifier.size(18.dp))
    }
}

/** A round toggle for the bottom row and the queue: white disc and dark glyph when on. */
@Composable
fun PlayerToggle(icon: Int, label: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 40.dp, glow: Color? = null) {
    val fill by animateFloatAsState(if (on) 1f else 0f, tween(200), label = "fill")
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) 0.88f else 1f, spring(dampingRatio = 0.5f), label = "s")
    Box(
        modifier
            .size(size)
            .graphicsLayer { scaleX = s; scaleY = s }
            .then(
                // A soft halo around a switched-on toggle that stands for a mode (sound effects)
                if (glow != null && fill > 0f) Modifier.shadow(14.dp * fill, CircleShape, ambientColor = glow, spotColor = glow) else Modifier,
            )
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.92f * fill))
            .clickable(interaction, null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), label, tint = lerp(Ink.soft, Color.Black, fill), modifier = Modifier.size(size * 0.52f))
    }
}
