package com.nimaa.hidara.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nimaa.hidara.R
import com.nimaa.hidara.ui.theme.hidara
import kotlinx.coroutines.launch

/**
 * The press feedback everywhere: no ripple, the row lights up a little while
 * it's held and fades back after, as on iOS.
 */
object Highlight : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = HighlightNode(interactionSource)
    override fun equals(other: Any?) = other === this
    override fun hashCode() = 7
}

private class HighlightNode(private val source: InteractionSource) : androidx.compose.ui.Modifier.Node(), DrawModifierNode {
    private val level = Animatable(0f)

    override fun onAttach() {
        coroutineScope.launch {
            var held = 0
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        held++
                        launch { level.animateTo(1f, tween(40)) { invalidateDraw() } }
                    }
                    is PressInteraction.Release, is PressInteraction.Cancel -> {
                        held = (held - 1).coerceAtLeast(0)
                        if (held == 0) launch { level.animateTo(0f, tween(320)) { invalidateDraw() } }
                    }
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (level.value > 0f) drawRect(Color.White.copy(alpha = 0.09f * level.value))
    }
}

/** Shrinks a touch while pressed and springs back: buttons that feel pressed. */
fun Modifier.pressScale(interaction: MutableInteractionSource, scale: Float = 0.94f): Modifier = composed {
    val pressed by interaction.collectIsPressedAsState()
    val s by animateFloatAsState(if (pressed) scale else 1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium), label = "press")
    graphicsLayer { scaleX = s; scaleY = s }
}

/** Click with the press-scale and no highlight: for icons and buttons rather than rows. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.bounceClick(enabled: Boolean = true, scale: Float = 0.9f, onLongClick: (() -> Unit)? = null, onClick: () -> Unit): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed = this.pressScale(interaction, scale)
    if (onLongClick == null) pressed.clickable(interaction, indication = null, enabled = enabled, onClick = onClick)
    else pressed.combinedClickable(interaction, indication = null, enabled = enabled, onLongClick = onLongClick, onClick = onClick)
}

/** iOS switch: a white knob on a pill, the pill in the tint when on. */
@Composable
fun IosSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val haptics = LocalHapticFeedback.current
    val track by animateColorAsState(if (checked) hidara.accent else hidara.bg3, tween(220), label = "track")
    val knob by animateDpAsState(if (checked) 22.dp else 2.dp, spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMedium), label = "knob")
    Box(
        modifier
            .size(51.dp, 31.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .clip(CircleShape)
            .background(track)
            .clickable(remember { MutableInteractionSource() }, indication = null, enabled = enabled) {
                haptics.performHapticFeedback(HapticFeedbackType.ToggleOn)
                onCheckedChange(!checked)
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .offset(x = knob)
                .size(27.dp)
                .shadow(3.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

/** The Play and Shuffle buttons under a page's header: grey fill, tinted icon and word. */
@Composable
fun TintPill(icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = hidara.accent) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier
            .height(48.dp)
            .pressScale(interaction, 0.97f)
            .clip(RoundedCornerShape(12.dp))
            .background(hidara.bg1)
            .clickable(interaction, Highlight, onClick = onClick),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(icon), null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(label, style = MaterialTheme.typography.titleSmall.copy(fontSize = MaterialTheme.typography.titleSmall.fontSize * 1.07f), color = tint)
    }
}

/** A round glass button: back, more, share, over artwork or the page. */
@Composable
fun GlassButton(
    icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    backdrop: GlassBackdrop? = null,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
    tint: Color = com.nimaa.hidara.ui.theme.hidara.fg0,
) {
    Box(
        modifier
            .size(size)
            .bounceClick(onClick = onClick)
            .glass(backdrop, CircleShape, GlassStyle.Button),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), label, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/** "Recently played ›": a section heading, tappable when there's more behind it. */
@Composable
fun SectionHeader(title: String, modifier: Modifier = Modifier, subtitle: String? = null, onMore: (() -> Unit)? = null) {
    Column(
        modifier
            .fillMaxWidth()
            .then(if (onMore != null) Modifier.clickable(remember { MutableInteractionSource() }, null, onClick = onMore) else Modifier)
            .padding(horizontal = PageGutter),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (onMore != null) {
                Icon(painterResource(R.drawable.ph_caret_right), null, tint = hidara.fg2, modifier = Modifier.padding(start = 4.dp).size(18.dp))
            }
        }
        subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = hidara.fg2, maxLines = 1) }
    }
}

/** Pills to pick one of: search filters, library sorts. */
@Composable
fun <T> SegmentPills(options: List<T>, selected: T, label: @Composable (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val haptics = LocalHapticFeedback.current
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(horizontal = PageGutter),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { option ->
            val on = option == selected
            val fill by animateColorAsState(if (on) hidara.fg0 else hidara.bg1, tween(180), label = "pill")
            val ink by animateColorAsState(if (on) hidara.bg0 else hidara.fg0, tween(180), label = "ink")
            Text(
                label(option),
                style = MaterialTheme.typography.labelLarge,
                color = ink,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(fill)
                    .bounceClick(scale = 0.95f) {
                        if (!on) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        onSelect(option)
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

/** A group of rows on a rounded card, with an optional caption over and under it: iOS Settings. */
@Composable
fun GroupedSection(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        header?.let {
            Text(
                it.uppercase(),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = androidx.compose.ui.text.font.FontWeight(500)),
                color = hidara.fg2,
                modifier = Modifier.padding(start = 16.dp, bottom = 7.dp),
            )
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(hidara.bg1), content = content)
        footer?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = hidara.fg2, modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 7.dp))
        }
    }
}

/** A coloured rounded square holding a white glyph, at the start of a settings row. */
@Composable
fun IconSquare(icon: Int, color: Color, modifier: Modifier = Modifier) {
    Box(modifier.size(29.dp).clip(RoundedCornerShape(7.dp)).background(color), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), null, tint = Color.White, modifier = Modifier.size(18.dp))
    }
}

/**
 * One row in a [GroupedSection]: icon, title (and a line under it), then a value,
 * a chevron or whatever [trailing] puts there. [divider] draws the hairline
 * under it, inset to where the text starts.
 */
@Composable
fun GroupRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: Int? = null,
    iconColor: Color = hidara.accent,
    subtitle: String? = null,
    value: String? = null,
    chevron: Boolean = false,
    divider: Boolean = true,
    titleColor: Color = hidara.fg0,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    Column(modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(start = 16.dp, end = 14.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                IconSquare(icon, iconColor)
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor)
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = hidara.fg2) }
            }
            value?.let {
                Text(it, style = MaterialTheme.typography.bodyLarge, color = hidara.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
            }
            trailing?.invoke(this)
            if (chevron) {
                Icon(painterResource(R.drawable.ph_caret_right), null, tint = hidara.fg3, modifier = Modifier.padding(start = 6.dp).size(16.dp))
            }
        }
        if (divider) HorizontalDivider(Modifier.padding(start = if (icon != null) 59.dp else 16.dp), thickness = 0.5.dp, color = hidara.line)
    }
}

/**
 * An iOS slider: a thin track filled in the tint up to a round white knob.
 * [steps] snaps it to that many points between the ends, as Material's does.
 */
@Composable
fun IosSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
) {
    val haptics = LocalHapticFeedback.current
    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    fun pick(x: Float, width: Int) {
        var f = (x / width).coerceIn(0f, 1f)
        if (steps > 0) {
            val parts = steps + 1
            f = kotlin.math.round(f * parts) / parts
        }
        val v = valueRange.start + f * span
        if (v != value) {
            if (steps > 0) haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
            onValueChange(v)
        }
    }
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(36.dp)
            .sliderInput { width, x -> pick(x, width) },
        contentAlignment = Alignment.CenterStart,
    ) {
        val knob = 26.dp
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(hidara.bg3)) {
            Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(hidara.accent))
        }
        Box(
            Modifier
                .offset(x = (maxWidth - knob) * fraction)
                .size(knob)
                .shadow(4.dp, CircleShape)
                .clip(CircleShape)
                .background(Color.White),
        )
    }
}

/** Taps and drags along a slider, as (width, x). */
private fun Modifier.sliderInput(onAt: (Int, Float) -> Unit): Modifier = this
    .pointerInput(Unit) {
        detectTapGestures { onAt(size.width, it.x) }
    }
    .pointerInput(Unit) {
        detectHorizontalDragGestures { change, _ -> onAt(size.width, change.position.x) }
    }

/** Space between grouped sections. */
@Composable
fun GroupGap() = Spacer(Modifier.height(28.dp))

val SheetPadding = PaddingValues(horizontal = 16.dp)
