package com.nimaa.hidara.ui.player

import android.os.Build
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.nimaa.hidara.data.lyrics.LyricLine
import kotlin.math.max
import kotlin.math.min

/** Where one word of a measured line sits, and when it's sung. */
private class WordBox(
    val start: Long,
    val end: Long,
    val row: Int,
    val left: Float,
    val right: Float,
) {
    /** Held long enough to glow and swell as it's sung. */
    val held: Boolean get() = end - start >= HELD_MS
}

/** A line measured once for its width: the text, and each word's box on it. */
private class Measured(val layout: TextLayoutResult, val words: List<WordBox>)

private fun measure(layout: TextLayoutResult, line: LyricLine): Measured {
    val boxes = ArrayList<WordBox>(line.words.size)
    var at = 0
    val length = layout.layoutInput.text.length
    for (word in line.words) {
        val from = at.coerceAtMost(length - 1).coerceAtLeast(0)
        val to = (at + word.text.length - 1).coerceIn(from, (length - 1).coerceAtLeast(0))
        if (length > 0) {
            val first = layout.getBoundingBox(from)
            val last = layout.getBoundingBox(to)
            val row = layout.getLineForOffset(from)
            // A word broken across rows is treated as sitting on its first one
            val right = if (layout.getLineForOffset(to) == row) last.right else layout.getLineRight(row)
            boxes += WordBox(word.start, word.end, row, first.left, max(right, first.left))
        }
        at += word.text.length + 1
    }
    return Measured(layout, boxes)
}

private fun smooth(x: Float): Float {
    val t = x.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** How far a word is lifted off the line: up while it's sung, settling after. */
private fun liftOf(word: WordBox, t: Long): Float = when {
    t < word.start - 60 -> 0f
    t < word.end -> smooth((t - word.start + 60) / 180f)
    else -> 1f - smooth((t - word.end) / 420f)
}

/** How bright a held note glows: building through the note, fading after it. */
private fun glowOf(word: WordBox, t: Long): Float {
    if (!word.held || t < word.start) return 0f
    val build = smooth((t - word.start) / min(700f, (word.end - word.start) * 0.8f))
    val fade = if (t > word.end) 1f - smooth((t - word.end) / 500f) else 1f
    return build * fade
}

/**
 * One line of lyrics. Not playing, it's plain white text (the list sets how
 * bright). Playing, it's two copies: a dim one, and a bright one revealed in
 * time with the singing. Within each word the edge moves at a steady rate
 * across the word's width, and it's feathered over a character or so, so it
 * reads as the words lighting up rather than a bar sliding along. The word
 * being sung lifts a couple of pixels off the line and settles back after;
 * a held note swells a touch and gives off a soft glow (Android 12 and up).
 *
 * [time] is read only while drawing, so playback ticks redraw this line
 * alone and recompose nothing.
 */
@Composable
fun SweptLine(
    line: LyricLine,
    time: State<Long>,
    playing: Boolean,
    style: TextStyle,
    modifier: Modifier = Modifier,
    unsung: Float = 0.36f,
) {
    val measurer = rememberTextMeasurer(cacheSize = 2)
    val density = LocalDensity.current
    val glowLayer = rememberGraphicsLayer()
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val width = constraints.maxWidth
        val measured = remember(line, width, style) {
            measure(measurer.measure(line.text, style, constraints = Constraints(maxWidth = width)), line)
        }
        val layout = measured.layout
        val room = with(density) { ROOM.toPx() }
        val heightDp = with(density) { (layout.size.height + room * 2).toDp() }
        val rise = with(density) { RISE.toPx() }
        val feather = with(density) { style.fontSize.toPx() * 0.9f }
        val glowRadius = with(density) { 6.dp.toPx() }
        Canvas(Modifier.fillMaxWidth().height(heightDp)) {
            translate(0f, room) {
                if (!playing) {
                    drawText(layout, color = Color.White)
                    return@translate
                }
                val t = time.value
                val words = measured.words
                // The edge: on which row, and how far across it
                var row = 0
                var edge = -feather
                var everything = false
                if (words.isNotEmpty() && t >= words.last().end) {
                    everything = true
                } else {
                    for (w in words) {
                        if (t < w.start) break
                        row = w.row
                        edge = if (t >= w.end) w.right else w.left + (w.right - w.left) * ((t - w.start).toFloat() / (w.end - w.start).coerceAtLeast(1))
                    }
                }

                // Glow first, under the letters
                if (Build.VERSION.SDK_INT >= 31 && !com.nimaa.hidara.ui.theme.Lite.on) {
                    val glowing = words.filter { glowOf(it, t) > 0.01f }
                    if (glowing.isNotEmpty()) {
                        glowLayer.renderEffect = BlurEffect(glowRadius, glowRadius, TileMode.Decal)
                        glowLayer.alpha = 0.62f * glowing.maxOf { glowOf(it, t) }
                        glowLayer.record(size = androidx.compose.ui.unit.IntSize(size.width.toInt(), (size.height).toInt())) {
                            translate(0f, room) {
                                for (w in glowing) {
                                    val top = layout.getLineTop(w.row)
                                    val bottom = layout.getLineBottom(w.row)
                                    val right = if (w.row < row || everything) w.right else min(w.right, edge)
                                    if (right <= w.left) continue
                                    clipRect(w.left, top, right, bottom) {
                                        translate(0f, -rise * liftOf(w, t)) { drawText(layout, color = Color.White) }
                                    }
                                }
                            }
                        }
                        translate(0f, -room) { drawLayer(glowLayer) }
                    }
                }

                // The line in pieces: whole rows, with lifted words cut out and drawn on their own
                for (r in 0 until layout.lineCount) {
                    // Each row owns its band and no more: overlapping bands drew the row above twice
                    val top = if (r == 0) -room else layout.getLineTop(r)
                    val bottom = if (r == layout.lineCount - 1) layout.size.height + room else layout.getLineBottom(r)
                    var x = 0f
                    for (w in words) {
                        if (w.row != r) continue
                        val lift = liftOf(w, t)
                        val glow = glowOf(w, t)
                        if (lift < 0.02f && glow < 0.02f) continue
                        val pad = SPACE_SHARE * style.fontSize.toPx()
                        val left = max(x, w.left - pad)
                        if (left > x) piece(layout, Rect(x, top, left, bottom), 0f, 1f, row, edge, everything, unsung, feather)
                        val swell = 1f + SWELL * glow
                        val pivot = Offset((w.left + w.right) / 2, (layout.getLineTop(r) + layout.getLineBottom(r)) / 2)
                        piece(layout, Rect(left, top, w.right + pad, bottom), -rise * lift, swell, row, edge, everything, unsung, feather, pivot)
                        x = w.right + pad
                    }
                    piece(layout, Rect(x, top, size.width, bottom), 0f, 1f, row, edge, everything, unsung, feather)
                }
            }
        }
    }
}

/** Part of the line: the dim copy, then the bright copy with whatever isn't sung yet erased. */
private fun DrawScope.piece(
    layout: TextLayoutResult,
    clip: Rect,
    dy: Float,
    scale: Float,
    edgeRow: Int,
    edge: Float,
    everything: Boolean,
    unsung: Float,
    feather: Float,
    pivot: Offset = Offset.Zero,
) {
    if (clip.width <= 0f) return
    clipRect(clip.left, clip.top, clip.right, clip.bottom) {
        withTransform({
            translate(0f, dy)
            if (scale != 1f) scale(scale, scale, pivot)
        }) {
            drawText(layout, color = Color.White.copy(alpha = unsung))
            val bounds = Rect(0f, -clip.height, size.width, layout.size.height + clip.height)
            drawContext.canvas.saveLayer(bounds, Paint())
            drawText(layout, color = Color.White)
            if (!everything) {
                for (r in 0 until layout.lineCount) {
                    if (r < edgeRow) continue
                    val top = if (r == 0) -clip.height else layout.getLineTop(r)
                    val bottom = if (r == layout.lineCount - 1) layout.size.height + clip.height else layout.getLineBottom(r)
                    if (r > edgeRow) {
                        drawRect(Color.Black, Offset(0f, top), Size(size.width, bottom - top), blendMode = BlendMode.DstOut)
                    } else {
                        // Feathered: clear ahead of the edge, fading in behind it
                        val from = edge - feather / 2
                        drawRect(
                            Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = from, endX = from + feather),
                            Offset(from, top), Size(feather, bottom - top), blendMode = BlendMode.DstOut,
                        )
                        val clear = from + feather
                        if (clear < size.width) drawRect(Color.Black, Offset(clear, top), Size(size.width - clear, bottom - top), blendMode = BlendMode.DstOut)
                    }
                }
            }
            drawContext.canvas.restore()
        }
    }
}

/** Room above and below the text for a lifted word, a swelled letter and the glow. */
private val ROOM = 10.dp
private val RISE = 2.dp
private const val SWELL = 0.04f
private const val SPACE_SHARE = 0.14f
private const val HELD_MS = 950L
