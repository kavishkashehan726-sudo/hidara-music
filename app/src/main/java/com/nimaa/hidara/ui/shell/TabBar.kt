package com.nimaa.hidara.ui.shell

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.model.Song
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.components.Cover
import com.nimaa.hidara.ui.components.GlassBackdrop
import com.nimaa.hidara.ui.components.GlassStyle
import com.nimaa.hidara.ui.components.Glyphs
import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.components.glass
import com.nimaa.hidara.ui.theme.hidara
import kotlin.math.abs
import kotlin.math.roundToInt

/** Heights of the bar's pieces, expanded and folded. */
private val TabsTall = 60.dp
private val Folded = 50.dp
private val PlayerTall = 56.dp
private val RowGap = 8.dp
private val Side = 14.dp

/** How much of the screen bottom the bar can cover, for the pages' last rows to clear. */
fun tabBarReach(hasSong: Boolean): Dp = (if (hasSong) PlayerTall + RowGap + TabsTall else TabsTall) + 10.dp

/**
 * The tab bar, as a floating piece of glass. Open: the playing song sits full
 * width over a pill of tabs, with Search as its own circle beside them.
 * Scrolling down a page folds it into one row: the chosen tab as a circle,
 * the song in the middle, Search at the end. Scrolling up opens it again.
 * The selection glides from tab to tab and stretches on the way.
 */
@Composable
fun TabBar(
    current: Tab?,
    onSelect: (Tab) -> Unit,
    song: Song?,
    folded: Boolean,
    backdrop: GlassBackdrop?,
    onOpenPlayer: () -> Unit,
    modifier: Modifier = Modifier,
    /** Tabs with something new behind them: a small dot on the icon. */
    badges: Set<Tab> = emptySet(),
) {
    val fold by animateFloatAsState(if (folded) 1f else 0f, spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow), label = "fold")
    val tabs = Tab.entries.filter { it != Tab.Search }
    Box(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.55f)))
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = Side, end = Side, bottom = 8.dp, top = 6.dp),
    ) {
        Layout(
            content = {
                // 0: the tab pill
                TabPill(tabs, current, fold, backdrop, onSelect, badges)
                // 1: Search
                SearchCircle(current == Tab.Search, backdrop) { onSelect(Tab.Search) }
                // 2: the song
                if (song != null) PlayerPill(song, fold, backdrop, onOpenPlayer)
            },
        ) { measurables, constraints ->
            val width = constraints.maxWidth
            val f = fold
            val tall = lerp(TabsTall.toPx(), Folded.toPx(), f)
            val gap = RowGap.toPx()
            val hasSong = measurables.size > 2
            val playerH = lerp(PlayerTall.toPx(), Folded.toPx(), f)
            val height = (if (hasSong) lerp(PlayerTall.toPx() + gap + TabsTall.toPx(), Folded.toPx(), f) else tall).roundToInt()
            val circle = tall
            // Open: the pill takes all but Search; folded: a circle
            val pillW = lerp(width - circle - gap, circle, if (hasSong) f else 0f)
            val pill = measurables[0].measure(Constraints.fixed(pillW.roundToInt(), tall.roundToInt()))
            val search = measurables[1].measure(Constraints.fixed(circle.roundToInt(), circle.roundToInt()))
            val playerW = lerp(width.toFloat(), width - 2 * circle - 2 * gap, f)
            val player = if (hasSong) measurables[2].measure(Constraints.fixed(playerW.roundToInt(), playerH.roundToInt())) else null
            layout(width, height) {
                pill.place(0, height - pill.height)
                search.place(width - search.width, height - search.height)
                player?.place(lerp(0f, circle + gap, f).roundToInt(), lerp(0f, (height - playerH), f).roundToInt())
            }
        }
    }
}

@Composable
private fun TabPill(tabs: List<Tab>, current: Tab?, fold: Float, backdrop: GlassBackdrop?, onSelect: (Tab) -> Unit, badges: Set<Tab> = emptySet()) {
    val haptics = LocalHapticFeedback.current
    val selected = tabs.indexOf(current)
    BoxWithConstraints(Modifier.fillMaxSize().glass(backdrop, CircleShape, GlassStyle.Bar)) {
        val slot = maxWidth / tabs.size
        // Open: the selection lens glides between slots
        if (selected >= 0) {
            val x by animateDpAsState(slot * selected, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow), label = "lens")
            val stretch = (abs((x - slot * selected).value) / slot.value).coerceAtMost(1f)
            Box(
                Modifier
                    .offset(x = x + 4.dp - slot * 0.12f * stretch)
                    .padding(vertical = 4.dp)
                    .width(slot - 8.dp + slot * 0.24f * stretch)
                    .fillMaxHeight()
                    .graphicsLayer { alpha = 1f - fold }
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.11f)),
            )
        }
        Row(Modifier.fillMaxSize().graphicsLayer { alpha = (1f - fold * 2f).coerceIn(0f, 1f) }) {
            tabs.forEach { tab ->
                val on = tab == current
                val lift by animateFloatAsState(if (on) 1f else 0f, spring(dampingRatio = 0.5f), label = "lift")
                Column(
                    Modifier
                        .width(slot)
                        .fillMaxHeight()
                        .clickable(remember { MutableInteractionSource() }, indication = null, enabled = fold < 0.5f) {
                            if (!on) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                            onSelect(tab)
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box {
                        Icon(
                            painterResource(tab.icon), stringResource(tab.label),
                            tint = if (on) hidara.accent else hidara.fg0,
                            modifier = Modifier.size(24.dp).graphicsLayer { val s = 1f + 0.08f * lift; scaleX = s; scaleY = s },
                        )
                        if (tab in badges) Box(Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-1).dp).size(8.dp).clip(CircleShape).background(hidara.accent))
                    }
                    Spacer(Modifier.size(2.dp))
                    Text(
                        stringResource(tab.label),
                        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = MaterialTheme.typography.labelMedium.letterSpacing),
                        color = if (on) hidara.accent else hidara.fg0,
                        maxLines = 1,
                    )
                }
            }
        }
        // Folded: just the chosen tab's glyph, a tap opens the bar back up on that tab
        if (fold > 0.5f) {
            val tab = current?.takeIf { it != Tab.Search } ?: tabs.first()
            Box(
                Modifier.fillMaxSize().graphicsLayer { alpha = (fold * 2f - 1f).coerceIn(0f, 1f) }.clickable(remember { MutableInteractionSource() }, null) { onSelect(tab) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(tab.icon), stringResource(tab.label), tint = hidara.accent, modifier = Modifier.size(22.dp))
            }
        }
    }
}

@Composable
private fun SearchCircle(on: Boolean, backdrop: GlassBackdrop?, onClick: () -> Unit) {
    Box(
        Modifier.fillMaxSize().bounceClick(onClick = onClick).glass(backdrop, CircleShape, GlassStyle.Bar),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painterResource(R.drawable.ph_magnifying_glass), stringResource(R.string.tab_search),
            tint = if (on) hidara.accent else hidara.fg0, modifier = Modifier.size(24.dp),
        )
    }
}

/** The playing song in the bar: tap or pull up to open Now Playing, swipe sideways to skip. */
@Composable
private fun PlayerPill(song: Song, fold: Float, backdrop: GlassBackdrop?, onOpen: () -> Unit) {
    val sheet = com.nimaa.hidara.ui.player.LocalPlayerSheet.current
    val dock = com.nimaa.hidara.ui.player.LocalPlayerDock.current
    val graph = LocalContext.current.graph
    val player = graph.player
    val playing by player.isPlaying.collectAsState()
    val density = LocalDensity.current
    var drag by remember { mutableFloatStateOf(0f) }
    val shift by animateFloatAsState(drag, spring(stiffness = Spring.StiffnessMediumLow), label = "shift")
    Box(
        Modifier
            .fillMaxSize()
            .glass(backdrop, CircleShape, GlassStyle.Bar)
            .clip(CircleShape)
            .clickable(onClick = onOpen)
            .pointerInput(song.id) {
                detectHorizontalDragGestures(
                    onDragEnd = {
                        val limit = with(density) { 70.dp.toPx() }
                        if (drag < -limit) player.next() else if (drag > limit) player.previous()
                        drag = 0f
                    },
                    onDragCancel = { drag = 0f },
                    onHorizontalDrag = { _, amount -> drag += amount },
                )
            }
            .pointerInput(Unit) {
                // Pulling up moves Now Playing with the finger; letting go finishes the move
                val tracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                detectVerticalDragGestures(
                    onDragStart = { tracker.resetTracking() },
                    onDragEnd = { sheet?.release(tracker.calculateVelocity().y) ?: onOpen() },
                    onDragCancel = { sheet?.release(0f) },
                    onVerticalDrag = { change, dy ->
                        tracker.addPosition(change.uptimeMillis, change.position)
                        change.consume()
                        sheet?.dragBy(dy)
                    },
                )
            },
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = lerp(8.dp, 7.dp, fold), end = 6.dp).graphicsLayer { translationX = shift * 0.35f },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val art = lerp(40.dp, 36.dp, fold)
            Cover(
                song.thumbnail,
                Modifier
                    .size(art)
                    .onGloballyPositioned { dock.rect = it.boundsInRoot() }
                    // While Now Playing is out its cover is this one, in flight
                    .graphicsLayer { alpha = if ((sheet?.offset ?: 1f) < 0.999f) 0f else 1f },
                shape = RoundedCornerShape(lerp(10.dp, 18.dp, fold)),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(song.title, style = MaterialTheme.typography.titleSmall, color = hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (fold < 0.6f) {
                    Text(
                        song.artistLine, style = MaterialTheme.typography.bodySmall, color = hidara.fg1, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.graphicsLayer { alpha = 1f - fold / 0.6f },
                    )
                }
            }
            Box(Modifier.size(40.dp).bounceClick { player.toggle() }, contentAlignment = Alignment.Center) {
                Icon(
                    if (playing) Glyphs.Pause else Glyphs.Play,
                    stringResource(if (playing) R.string.pause else R.string.play),
                    tint = hidara.fg0, modifier = Modifier.size(22.dp),
                )
            }
            if (fold < 0.5f) {
                Box(Modifier.size(40.dp).graphicsLayer { alpha = 1f - fold * 2f }.bounceClick { player.next() }, contentAlignment = Alignment.Center) {
                    Icon(Glyphs.Forward, stringResource(R.string.next), tint = hidara.fg0, modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}

private fun lerp(a: Dp, b: Dp, t: Float): Dp = a + (b - a) * t

/**
 * Watches the page's scrolling: down folds the bar, up opens it.
 * [onFold] gets true or false; small wobbles are ignored.
 */
class FoldScroll(private val onFold: (Boolean) -> Unit) : NestedScrollConnection {
    private var travel = 0f

    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        val dy = available.y
        if (dy == 0f) return Offset.Zero
        travel = if ((travel < 0) == (dy < 0)) travel + dy else dy
        when {
            travel < -40f -> onFold(true)
            travel > 40f -> onFold(false)
        }
        return Offset.Zero
    }
}
