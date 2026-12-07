package com.nimaa.hidara.ui.player

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.lyrics.LyricLine
import com.nimaa.hidara.data.lyrics.Lyrics
import com.nimaa.hidara.ui.theme.Figtree
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The lyric lines' type: big, heavy, a little tight. */
val LyricStyle = TextStyle(
    fontFamily = Figtree,
    fontWeight = FontWeight(800),
    fontSize = 31.sp,
    lineHeight = 37.sp,
    letterSpacing = (-0.016).em,
    color = Color.White,
)

/** A line's romanisation or translation, under it: smaller, lighter, quieter. */
val ExtraStyle = TextStyle(
    fontFamily = Figtree,
    fontWeight = FontWeight(600),
    fontSize = 18.sp,
    lineHeight = 23.sp,
    color = Color.White.copy(alpha = 0.7f),
)

/** Something in the lyrics list: a sung line, or a break between lines. */
private sealed interface Item {
    val start: Long
    data class Line(val line: LyricLine, val index: Int) : Item { override val start get() = line.start }
    data class Break(override val start: Long, val end: Long) : Item
}

/** Lines, with a break wherever the singing stops for a while (and before a long intro). */
private fun items(lines: List<LyricLine>): List<Item> {
    val sung = lines.withIndex().filter { it.value.text.isNotBlank() && it.value.words.isNotEmpty() }
    val out = ArrayList<Item>(sung.size + 8)
    sung.firstOrNull()?.let { if (it.value.start > BREAK_MIN_MS) out += Item.Break(0, it.value.start) }
    sung.forEachIndexed { i, (index, line) ->
        out += Item.Line(line, index)
        val next = sung.getOrNull(i + 1)?.value ?: return@forEachIndexed
        val stops = line.words.last().end
        if (next.start - stops >= BREAK_MIN_MS) out += Item.Break(stops, next.start)
    }
    return out
}

/** The item playing at [t]: a line from just before it starts, a break once the singing has stopped. */
private fun focusAt(items: List<Item>, t: Long): Int {
    var found = -1
    for ((i, item) in items.withIndex()) {
        val from = when (item) {
            is Item.Line -> item.start - LEAD_MS
            is Item.Break -> item.start + 250
        }
        if (from <= t) found = i else break
    }
    return found
}

/**
 * How bright a line stands by its distance from the one being sung (index 0 is the sung line). The
 * next few stay easy to read ahead; only the far ones fall back.
 */
private val FALLOFF_AHEAD = floatArrayOf(1f, 0.74f, 0.6f, 0.48f, 0.4f, 0.34f)
private const val FALLOFF_BEHIND = 0.4f

/** How soft a line goes with distance, in dp of blur: a hint of depth, never a smear. */
private val FALLOFF_BLUR = floatArrayOf(0f, 1f, 1f, 1.7f, 2.4f)

/** The handover curve: a short gather, then away and settled well before the next line. */
private val Handover = CubicBezierEasing(0.41f, 0.0f, 0.12f, 0.99f)
private const val HANDOVER_MS = 400
private const val STAGGER_MS = 24L
private const val STAGGER_ROWS = 3
private const val LEAD_MS = 350L
private const val RESTING_SCALE = 0.98f
private const val BREAK_MIN_MS = 4_500L

/**
 * Synced lyrics, the way a music app should show them. The line being sung
 * sits a little below the top and lights up as it's sung ([SweptLine]); the
 * lines around it stay readable and the rest fall back and blur with distance.
 * When the singing moves on, the list doesn't slide as a block: each row sets
 * off a moment after the one above it, so the spacing opens as it leaves and
 * closes as it lands. Breaks in the singing open as three dots that fill as
 * the break passes and fold away as the voice comes back.
 *
 * Drag to read ahead or back; a few seconds after letting go it returns to
 * the singing. Tap a line to play from it.
 */
@Composable
fun LyricsPanel(
    lyrics: Lyrics?,
    time: State<Long>,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    padding: PaddingValues = PaddingValues(),
    gutter: Dp = 26.dp,
    footer: (@Composable () -> Unit)? = null,
    onScrolled: () -> Unit = {},
    /** Under each line (by its place in the lyrics): its romanisation and translation, or null. */
    extras: List<String?> = emptyList(),
    /** A long press on a line: share it. */
    onShare: ((Int) -> Unit)? = null,
) {
    when (lyrics) {
        null -> Placeholder(stringResource(R.string.lyrics_loading), modifier, padding, gutter)
        is Lyrics.None -> Placeholder(stringResource(R.string.lyrics_none), modifier, padding, gutter)
        is Lyrics.Plain -> Column(
            modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding).padding(horizontal = gutter),
        ) {
            Spacer(Modifier.height(12.dp))
            if (extras.none { it != null }) {
                Text(lyrics.text, style = LyricStyle.copy(fontSize = 26.sp, lineHeight = 34.sp, color = Color.White.copy(alpha = 0.92f)))
            } else {
                lyrics.text.lines().forEachIndexed { i, line ->
                    Text(line, style = LyricStyle.copy(fontSize = 26.sp, lineHeight = 34.sp, color = Color.White.copy(alpha = 0.92f)))
                    extras.getOrNull(i)?.let { Text(it, style = ExtraStyle, modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)) }
                }
            }
            Spacer(Modifier.height(24.dp))
            footer?.invoke()
            Spacer(Modifier.height(48.dp))
        }
        is Lyrics.Synced -> Synced(lyrics, time, onSeek, modifier, padding, gutter, footer, onScrolled, extras, onShare)
    }
}

@Composable
private fun Placeholder(text: String, modifier: Modifier, padding: PaddingValues, gutter: Dp) {
    Box(modifier.fillMaxSize().padding(padding).padding(horizontal = gutter, vertical = 24.dp)) {
        Text(text, style = LyricStyle.copy(fontSize = 24.sp, lineHeight = 30.sp, color = Color.White.copy(alpha = 0.5f)))
    }
}

@Composable
private fun Synced(
    lyrics: Lyrics.Synced,
    time: State<Long>,
    onSeek: (Long) -> Unit,
    modifier: Modifier,
    padding: PaddingValues,
    gutter: Dp,
    footer: (@Composable () -> Unit)?,
    onScrolled: () -> Unit,
    extras: List<String?>,
    onShare: ((Int) -> Unit)?,
) {
    val list = remember(lyrics) { items(lyrics.lines) }
    val focus by remember(list) { derivedStateOf { focusAt(list, time.value) } }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val gap = with(density) { 15.dp.toPx() }
    // Each row's own scroll position, so rows can travel one behind another
    val rows = remember(list) { List(list.size + 1) { Animatable(0f) } }
    var target by remember(list) { mutableStateOf(0f) }
    var placed by remember(list) { mutableStateOf(false) }
    // Reading by hand: one scroll for all rows, until the follow comes back
    val manual = remember { Animatable(0f) }
    var reading by remember { mutableStateOf(false) }
    var touch by remember { mutableIntStateOf(0) }

    // Hand over to a new line: each row after the one above the new line leaves a beat later
    val settled = remember(list) { booleanArrayOf(false) }
    LaunchedEffect(target, reading, placed) {
        if (reading || !placed) return@LaunchedEffect
        if (!settled[0]) {
            // Opening: straight to the line being sung, nothing travels
            rows.forEach { it.snapTo(target) }
            settled[0] = true
            return@LaunchedEffect
        }
        rows.forEachIndexed { i, row ->
            val step = (i - (focus - 1)).coerceIn(0, STAGGER_ROWS)
            launch {
                delay(step * STAGGER_MS)
                row.animateTo(target, tween(HANDOVER_MS, easing = Handover))
            }
        }
    }
    // A while after the last touch, back to the singing, arriving the same way
    LaunchedEffect(touch) {
        if (!reading) return@LaunchedEffect
        delay(3_500)
        rows.forEach { it.snapTo(manual.value) }
        reading = false
    }

    val top = padding.calculateTopPadding()
    val bottom = padding.calculateBottomPadding()
    val tracker = remember { VelocityTracker() }
    Layout(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(list) {
                detectVerticalDragGestures(
                    onDragStart = {
                        tracker.resetTracking()
                        scope.launch { manual.snapTo(rows.getOrNull(focus.coerceAtLeast(0))?.value ?: target) }
                        reading = true
                        onScrolled()
                    },
                    onVerticalDrag = { change, dy ->
                        tracker.addPosition(change.uptimeMillis, change.position)
                        scope.launch { manual.snapTo(manual.value - dy) }
                    },
                    onDragEnd = {
                        val v = -tracker.calculateVelocity().y
                        scope.launch { manual.animateDecay(v, exponentialDecay(frictionMultiplier = 1.4f)) }
                        touch++
                    },
                    onDragCancel = { touch++ },
                )
            },
        content = {
            list.forEachIndexed { i, item ->
                val distance = if (focus < 0) i + 1 else i - focus
                when (item) {
                    is Item.Line -> LineRow(
                        item.line, extras.getOrNull(item.index), distance, reading, time, gutter,
                        onTap = { onSeek(item.line.start) },
                        onLongPress = onShare?.let { share -> { share(item.index) } },
                    )
                    is Item.Break -> BreakDots(item, i == focus, time, gutter)
                }
            }
            Box(Modifier.padding(horizontal = gutter, vertical = 20.dp)) { footer?.invoke() }
        },
    ) { measurables, constraints ->
        val width = constraints.maxWidth
        val placeables = measurables.map { it.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)) }
        val tops = FloatArray(placeables.size)
        var y = 0f
        placeables.forEachIndexed { i, p ->
            tops[i] = y
            y += p.height + if (p.height > 0) gap else 0f
        }
        val anchor = top.toPx() + 18.dp.toPx()
        val focusTop = if (focus >= 0) tops[focus] else 0f
        val wanted = focusTop - anchor
        if (wanted != target) target = wanted
        if (!placed) placed = true
        val viewport = constraints.maxHeight
        layout(width, viewport) {
            placeables.forEachIndexed { i, p ->
                val scroll = if (reading) manual.value else rows.getOrNull(i)?.value ?: target
                val at = tops[i] - scroll
                if (at + p.height > -200 && at < viewport + 200 + bottom.toPx()) p.place(0, at.toInt())
            }
        }
    }
}

/** One sung line in the list, falling off with [distance] from the one being sung. */
@Composable
private fun LineRow(
    line: LyricLine,
    extra: String?,
    distance: Int,
    reading: Boolean,
    time: State<Long>,
    gutter: Dp,
    onTap: () -> Unit,
    onLongPress: (() -> Unit)?,
) {
    val alphaTarget = when {
        reading -> if (distance == 0) 1f else 0.62f
        distance < 0 -> FALLOFF_BEHIND
        else -> FALLOFF_AHEAD[distance.coerceAtMost(FALLOFF_AHEAD.lastIndex)]
    }
    val alpha by animateFloatAsState(alphaTarget, tween(HANDOVER_MS, easing = Handover), label = "alpha")
    val blurTarget = if (reading) 0f else FALLOFF_BLUR[abs(distance).coerceAtMost(FALLOFF_BLUR.lastIndex)]
    val blur by animateFloatAsState(blurTarget, tween(HANDOVER_MS, easing = Handover), label = "blur")
    val scale by animateFloatAsState(if (distance == 0) 1f else RESTING_SCALE, tween(HANDOVER_MS, easing = Handover), label = "scale")
    Box(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                this.alpha = alpha
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0.5f)
                if (Build.VERSION.SDK_INT >= 31 && blur > 0.2f && !com.nimaa.hidara.ui.theme.Lite.on) {
                    val px = blur.dp.toPx()
                    renderEffect = BlurEffect(px, px, TileMode.Decal)
                }
            }
            .combinedClickable(remember { MutableInteractionSource() }, null, onLongClick = onLongPress, onClick = onTap)
            .padding(horizontal = gutter),
    ) {
        Column {
            SweptLine(line, time, playing = distance == 0 && !reading, style = LyricStyle)
            if (extra != null) Text(extra, style = ExtraStyle, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

/** A break in the singing: three dots that open, fill as it passes, breathe, and fold away. */
@Composable
private fun BreakDots(item: Item.Break, focused: Boolean, time: State<Long>, gutter: Dp) {
    val height by animateDpAsState(if (focused) 58.dp else 0.dp, tween(520, easing = Handover), label = "break")
    if (height <= 0.5.dp) {
        Spacer(Modifier.height(0.dp))
        return
    }
    Canvas(Modifier.fillMaxWidth().height(height).padding(horizontal = gutter)) {
        val t = time.value
        val span = (item.end - item.start).coerceAtLeast(1)
        val p = ((t - item.start).toFloat() / span).coerceIn(0f, 1f)
        // Breathing while it waits, folding away in the last moments
        val closing = ((item.end - t) / 450f).coerceIn(0f, 1f)
        val breathe = 1f + 0.08f * sin((t % 2_000) / 2_000f * 2 * PI).toFloat()
        val r = 7.dp.toPx() * breathe * closing * (size.height / 58.dp.toPx())
        for (k in 0..2) {
            val lit = (p * 3 - k).coerceIn(0f, 1f)
            drawCircle(
                Color.White.copy(alpha = 0.3f + 0.7f * lit),
                radius = r,
                center = Offset(8.dp.toPx() + k * 26.dp.toPx(), size.height / 2),
            )
        }
    }
}
