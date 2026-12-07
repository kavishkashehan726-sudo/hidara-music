package com.nimaa.hidara.ui.player

import android.content.Context
import android.content.Intent
import android.media.MediaRouter2
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.moving
import com.nimaa.hidara.data.lyrics.Lrc
import com.nimaa.hidara.data.lyrics.Lyrics
import com.nimaa.hidara.data.model.Song
import com.nimaa.hidara.graph
import com.nimaa.hidara.player.PlayerHub
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.theme.hidara
import androidx.compose.foundation.layout.offset
import com.nimaa.hidara.ui.components.Cover
import com.nimaa.hidara.ui.components.ExplicitBadge
import com.nimaa.hidara.ui.components.MenuRow
import com.nimaa.hidara.ui.components.SongMenu
import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.components.formatTime
import com.nimaa.hidara.ui.components.setLiked
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The playing position, refreshed a few times a second for bars and times. */
@Composable
fun rememberPosition(intervalMs: Long = 250): Long {
    val player = LocalContext.current.graph.player
    var position by remember { mutableLongStateOf(player.position) }
    LaunchedEffect(Unit) {
        while (true) {
            position = player.position
            delay(intervalMs)
        }
    }
    return position
}

/** What fills Now Playing: the cover, the lyrics, or the queue. */
enum class PlayerMode { Cover, Lyrics, Queue }

/** The phone's own output picker (speakers, headphones, Bluetooth, casting). */
fun openOutputPicker(context: Context) {
    if (Build.VERSION.SDK_INT >= 34 && runCatching { MediaRouter2.getInstance(context).showSystemOutputSwitcher() }.getOrDefault(false)) return
    val panel = Intent("com.android.settings.panel.action.MEDIA_OUTPUT")
        .putExtra("com.android.settings.panel.extra.PACKAGE_NAME", context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(panel) }.onFailure {
        runCatching { context.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/**
 * Now Playing. The cover runs edge to edge across the top and melts into its
 * own colours, which carry on down the screen behind the song's name, a line
 * of the lyrics, the seek bar, the transport and the volume. Lyrics and Up
 * next open in place: the cover flies into the corner of a header and the
 * cover's blur takes the background.
 *
 * It's a sheet over the app ([PlayerSheetState]): it follows a finger up from
 * the mini player and back down, and while it moves the cover travels between
 * here and the mini player's own cover, so the two read as one picture.
 */
@Composable
fun NowPlaying(song: Song, sheet: PlayerSheetState) {
    val context = LocalContext.current
    val graph = context.graph
    val nav = LocalNav.current
    val dock = LocalPlayerDock.current
    val player = graph.player
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val prefs by graph.settings.prefs.collectAsState()
    val playing by player.isPlaying.collectAsState()
    val buffering by player.buffering.collectAsState()
    val duration by player.duration.collectAsState()
    val source by PlayerHub.source.collectAsState()
    val problem by PlayerHub.problem.collectAsState()
    val needsAccount by PlayerHub.problemNeedsAccount.collectAsState()
    val canRetry by PlayerHub.problemCanRetry.collectAsState()
    val sleepAt by PlayerHub.sleepAt.collectAsState()
    val sleepAtEnd by PlayerHub.sleepAtSongEnd.collectAsState()
    val liked by graph.library.likedIds.collectAsState(emptySet())
    val style = PlayerStyle.of(prefs.playerStyle)
    val look = rememberArtworkLook(song.thumbnail)

    var mode by rememberSaveable { mutableStateOf(PlayerMode.Cover) }
    val sub = animateFloatAsState(if (mode == PlayerMode.Cover) 0f else 1f, tween(440, easing = FastOutSlowInEasing), label = "sub")
    val subShown by remember { derivedStateOf { sub.value > 0.01f } }
    var showSleep by remember { mutableStateOf(false) }
    var showEffects by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    var showSources by remember { mutableStateOf(false) }
    var showLyricOptions by remember { mutableStateOf(false) }
    var shareFrom by remember { mutableStateOf<Int?>(null) }
    var lyrics by remember(song.id) { mutableStateOf<Lyrics?>(null) }
    var offset by remember(song.id) { mutableLongStateOf(0L) }
    LaunchedEffect(song.id) {
        val found = runCatching { graph.lyrics.get(song, prefs.lyricsSource) }.getOrNull()
        lyrics = found?.lyrics ?: Lyrics.None()
        offset = found?.offsetMs ?: 0
    }
    // The album's moving cover, when it has one
    var motion by remember(song.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(song.id, prefs.moving, style) {
        motion = if (prefs.moving && style != PlayerStyle.Vinyl) {
            graph.motion.forSong(song)?.square ?: graph.spotifyAccount.canvas(song)
        } else {
            null
        }
    }
    // Romanisation and translation under the lines, when asked for
    var extras by remember(song.id) { mutableStateOf<List<String?>>(emptyList()) }
    LaunchedEffect(lyrics, prefs.lyricsTranslate, prefs.lyricsTranslateTo, prefs.lyricsRomanise) {
        extras = lyricExtras(context, song, lyrics, prefs)
    }
    val time = rememberLyricTime({ player.position }, { player.isPlaying.value }, { player.speed }, { player.jumps }, offset)

    // In the lyrics the controls stand down after a few seconds; a touch brings them back
    var touched by remember { mutableIntStateOf(0) }
    var controlsShown by remember { mutableStateOf(true) }
    LaunchedEffect(mode, touched, lyrics) {
        controlsShown = true
        if (mode == PlayerMode.Lyrics && lyrics is Lyrics.Synced) {
            delay(5_000)
            controlsShown = false
        }
    }
    val deckAlpha by animateFloatAsState(if (mode != PlayerMode.Lyrics || controlsShown) 1f else 0f, tween(if (controlsShown) 260 else 700), label = "deck")

    // Lyrics and the queue first step back to the cover; from the cover, back is a gesture that the player follows
    BackHandler(enabled = sheet.target == 0f && mode != PlayerMode.Cover) { mode = PlayerMode.Cover }
    androidx.activity.compose.PredictiveBackHandler(enabled = sheet.target == 0f && mode == PlayerMode.Cover) { progress ->
        try {
            progress.collect { sheet.scrub(it.progress) }
            sheet.close()
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            sheet.open()
            throw e
        }
    }
    if (showSleep) SleepSheet { showSleep = false }
    if (showEffects) com.nimaa.hidara.ui.settings.EffectsSheet { showEffects = false }
    if (showMenu) {
        SongMenu(song, onDismiss = { showMenu = false }) { close ->
            MenuRow(R.drawable.ph_moon, stringResource(R.string.sleep_title)) { close(); showSleep = true }
            MenuRow(R.drawable.ph_equalizer, stringResource(R.string.set_equalizer)) { close(); showEffects = true }
            MenuRow(R.drawable.ph_quotes, stringResource(R.string.lyrics_sources), divider = false) { close(); showSources = true }
        }
    }
    if (showLyricOptions) {
        LyricsOptionsSheet(
            onShare = { showLyricOptions = false; shareFrom = -1 },
            onDismiss = { showLyricOptions = false },
        )
    }
    shareFrom?.let { from ->
        LyricShareSheet(song, lyrics, extras, from, onDismiss = { shareFrom = null })
    }
    if (showSources) {
        LyricsSourceSheet(
            song, lyrics?.source, offset,
            onLyrics = { lyrics = it },
            onOffset = { value -> offset = value; scope.launch { graph.lyrics.setOffset(song.id, value) } },
            onDismiss = { showSources = false },
        )
    }

    // A finger pulling down closes the sheet; pulling up from the cover opens Up next
    val tracker = remember { VelocityTracker() }
    val skip = remember { Animatable(0f) }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .onSizeChanged { sheet.height = it.height.toFloat() }
            .graphicsLayer {
                translationY = sheet.offset * size.height
                val c = sheet.offset
                shape = RoundedCornerShape((c * 40).coerceAtMost(28f).dp)
                clip = c > 0f
            }
            .pointerInput(mode) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    tracker.resetTracking()
                    var travel = 0f
                    var mine: Boolean? = null
                    verticalDrag(down.id) { change ->
                        val dy = change.positionChange().y
                        if (change.isConsumed) return@verticalDrag
                        travel += dy
                        if (mine == null && abs(travel) > 6f) mine = travel > 0 || mode == PlayerMode.Cover
                        if (mine == true) {
                            tracker.addPosition(change.uptimeMillis, change.position)
                            if (travel > 0 || sheet.offset > 0f) sheet.dragBy(dy)
                            change.consume()
                        }
                    }
                    if (mine == true) {
                        if (travel < -80f && mode == PlayerMode.Cover && sheet.offset < 0.02f) {
                            mode = PlayerMode.Queue
                            sheet.open()
                        } else {
                            sheet.release(tracker.calculateVelocity().y)
                        }
                    }
                }
            },
    ) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val status = WindowInsets.statusBars.getTop(density).toFloat()
        val px = { v: androidx.compose.ui.unit.Dp -> with(density) { v.toPx() } }
        // The cover's two places, and the mini player's
        val hero = when (style) {
            PlayerStyle.Full -> Rect(0f, 0f, width, width)
            else -> {
                val side = minOf(width - px(56.dp), height - status - px(430.dp)).coerceAtLeast(px(160.dp))
                val top = status + px(56.dp) + ((height - status - px(56.dp) - px(400.dp) - side) / 2).coerceAtLeast(0f)
                Rect((width - side) / 2, top, (width + side) / 2, top + side)
            }
        }
        val thumb = Rect(px(20.dp), status + px(22.dp), px(20.dp) + px(56.dp), status + px(22.dp) + px(56.dp))
        val heroRadius = if (style == PlayerStyle.Full) 0f else px(12.dp)
        // Opaque for most of the travel, fading out as the cover lands in the mini player
        val fade = { ((1f - sheet.offset - 0.12f) / 0.4f).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) } }

        // What it all stands on: the cover's colours under the cover, its blur under lyrics and queue
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = fade() }) {
            // The colours start where the cover begins to melt, so there's no line where they meet
            MeshBehind(look, seam = { if (style == PlayerStyle.Full) hero.top + hero.height * 0.6f else 0f })
            BlurredCover(look, Modifier.graphicsLayer { alpha = sub.value })
        }

        // Lyrics or Up next, under the header
        if (subShown) {
            val panelTop = with(density) { (thumb.bottom + px(16.dp)).toDp() }
            // The deck without the song's name: seek bar, transport, volume, toggles and the system bar
            val deckDp = DeckHeight + with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
            val deckPx = with(density) { deckDp.toPx() }
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = sub.value * fade()
                        translationY = (1f - sub.value) * 60.dp.toPx()
                    },
            ) {
                when (mode) {
                    PlayerMode.Lyrics -> Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { touched++ }) {
                        LyricsPanel(
                            lyrics = lyrics,
                            time = time,
                            onSeek = { player.seekTo((it - offset).coerceAtLeast(0)); touched++ },
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                .drawWithContent {
                                    drawContent()
                                    val h = size.height
                                    val top = (panelTop.toPx() - 4.dp.toPx()) / h
                                    val fadeIn = (panelTop.toPx() + 30.dp.toPx()) / h
                                    val bottom = ((h - deckPx * deckAlpha) / h).coerceIn(fadeIn + 0.05f, 1f)
                                    drawRect(
                                        Brush.verticalGradient(
                                            0f to Color.Transparent,
                                            top to Color.Transparent,
                                            fadeIn to Color.Black,
                                            (bottom - 0.1f).coerceAtLeast(fadeIn) to Color.Black,
                                            bottom to Color.Transparent,
                                            1f to Color.Transparent,
                                        ),
                                        blendMode = BlendMode.DstIn,
                                    )
                                },
                            padding = PaddingValues(top = panelTop, bottom = deckDp + 20.dp),
                            footer = {
                                lyrics?.source?.takeIf { it != "none" }?.let { from ->
                                    Text(
                                        stringResource(R.string.lyrics_source, sourceName(from)),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Ink.soft,
                                        modifier = Modifier.clickable { showSources = true },
                                    )
                                }
                            },
                            onScrolled = { touched++ },
                            extras = extras,
                            onShare = { shareFrom = it },
                        )
                    }
                    PlayerMode.Queue -> QueuePanel(
                        Modifier
                            .fillMaxSize()
                            .padding(top = panelTop, bottom = deckDp)
                            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                            .drawWithContent {
                                drawContent()
                                val edge = 1f - 36.dp.toPx() / size.height
                                drawRect(Brush.verticalGradient(edge to Color.Black, 1f to Color.Transparent), blendMode = BlendMode.DstIn)
                            },
                    )
                    PlayerMode.Cover -> Unit
                }
            }
        }

        // The header beside the small cover
        if (subShown) {
            Row(
                Modifier
                    .padding(start = with(density) { (thumb.right + px(14.dp)).toDp() }, end = 16.dp, top = with(density) { thumb.top.toDp() })
                    .height(56.dp)
                    .graphicsLayer { alpha = ((sub.value - 0.45f) / 0.55f).coerceIn(0f, 1f) * fade() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(song.title, style = MaterialTheme.typography.titleSmall, color = Ink.full, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(song.artistLine, style = MaterialTheme.typography.bodySmall, color = Ink.soft, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (mode == PlayerMode.Lyrics && (lyrics is Lyrics.Synced || lyrics is Lyrics.Plain)) {
                    CircleButton(R.drawable.ph_translate_fill, stringResource(R.string.lyrics_options), filled = prefs.lyricsTranslate || prefs.lyricsRomanise) { showLyricOptions = true }
                    Spacer(Modifier.width(8.dp))
                }
                LikeButton(song, song.id in liked)
                Spacer(Modifier.width(8.dp))
                CircleButton(R.drawable.ph_dots_three_fill, stringResource(R.string.more)) { showMenu = true }
            }
        }

        // The cover, wherever it is: full width, a card, the header's corner, or on its way to the mini player
        val cover = @Composable {
            HeroArt(
                song = song,
                motion = motion,
                style = style,
                playing = playing,
                pulse = playing && prefs.bassPulse,
                fadeBottom = { if (style == PlayerStyle.Full) (1f - sub.value) * (1f - sheet.offset) else 0f },
                // Shade over its top for the status bar, the grabber and the caption to read on
                topShade = { if (style == PlayerStyle.Full) (1f - sub.value) * (1f - sheet.offset) else 0f },
                shadeHeight = status + px(120.dp),
                radius = {
                    val r = lerp(heroRadius, px(7.dp), sub.value)
                    lerp(r, px(8.dp), sheet.offset)
                },
                skip = { skip.value },
                gestures = mode == PlayerMode.Cover,
                onSkipDrag = { dx -> scope.launch { skip.snapTo(skip.value + dx) } },
                onSkipEnd = {
                    val limit = px(96.dp)
                    if (skip.value < -limit) player.next() else if (skip.value > limit) player.previous()
                    scope.launch { skip.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow)) }
                },
                onSeekBy = { by -> player.seekTo((player.position + by).coerceAtLeast(0)) },
                onTap = { if (mode != PlayerMode.Cover) mode = PlayerMode.Cover },
            )
        }
        Box(
            Modifier.layout { measurable, _ ->
                val c = sheet.offset
                val base = lerpRect(hero, thumb, sub.value)
                val docked = dock.rect?.let { lerpRect(base, it.translate(0f, -c * height), dockShare(c)) } ?: base
                val w = docked.width.toInt().coerceAtLeast(1)
                val h = docked.height.toInt().coerceAtLeast(1)
                val placeable = measurable.measure(Constraints.fixed(w, h))
                layout(constraints.maxWidth, constraints.maxHeight) { placeable.place(docked.left.toInt(), docked.top.toInt()) }
            },
        ) { cover() }

        // The grabber and where the music is playing from
        Column(
            Modifier.fillMaxWidth().padding(top = with(density) { (status + px(8.dp)).toDp() }).graphicsLayer { alpha = (1f - sub.value) * fade() },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(38.dp, 5.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.45f)).clickable { sheet.close() })
            source?.let {
                Text(
                    stringResource(R.string.playing_from, it), style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight(600)),
                    color = Color.White.copy(alpha = 0.85f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp, start = 60.dp, end = 60.dp),
                )
            }
        }

        // The deck: song, lyric line, seek, transport, volume, toggles
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .graphicsLayer {
                    alpha = deckAlpha * fade()
                    translationY = (1f - deckAlpha) * 40.dp.toPx() + (1f - fade()) * 60.dp.toPx()
                }
                .padding(bottom = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() })
                .padding(horizontal = 28.dp),
        ) {
            AnimatedVisibility(
                visible = mode == PlayerMode.Cover,
                enter = fadeIn(tween(300, delayMillis = 140)) + expandVertically(tween(420, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(140)) + shrinkVertically(tween(420, easing = FastOutSlowInEasing)),
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    song.title,
                                    style = MaterialTheme.typography.headlineSmall.copy(fontSize = 22.sp, lineHeight = 27.sp),
                                    color = Ink.full,
                                    maxLines = 1,
                                    modifier = Modifier.weight(1f, fill = false).basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 2_500),
                                )
                                if (song.explicit) ExplicitBadge(Modifier.padding(start = 6.dp))
                            }
                            Text(
                                song.artistLine,
                                style = MaterialTheme.typography.headlineSmall.copy(fontSize = 20.sp, lineHeight = 25.sp, fontWeight = FontWeight(500)),
                                color = Ink.soft,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.clickable(enabled = song.artists.any { it.id != null }) {
                                    song.artists.firstOrNull { it.id != null }?.id?.let { sheet.close(); nav.artist(it) }
                                },
                            )
                        }
                        LikeButton(song, song.id in liked)
                        Spacer(Modifier.width(10.dp))
                        CircleButton(R.drawable.ph_dots_three_fill, stringResource(R.string.more)) { showMenu = true }
                    }
                    LyricStrip(lyrics, time) { mode = PlayerMode.Lyrics }
                    problem?.let { text ->
                        Text(text, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFF8A80), maxLines = 3, modifier = Modifier.padding(top = 8.dp))
                        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (canRetry) Pill(stringResource(R.string.retry)) { player.retry() }
                            if (needsAccount) Pill(stringResource(R.string.connect_ytm)) { sheet.close(); nav.signIn() }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
            Box {
            Deck(
                position = { player.position },
                duration = duration,
                playing = playing,
                buffering = buffering,
                sleepLabel = when {
                    sleepAt != null -> stringResource(R.string.sleep_in, formatTime(sleepAt!! - System.currentTimeMillis()))
                    sleepAtEnd -> stringResource(R.string.sleep_end_of_song)
                    else -> null
                },
                mode = mode,
                onMode = { mode = if (mode == it) PlayerMode.Cover else it },
                onTouch = { touched++ },
            )
            // Stood down in the lyrics: a tap here brings the controls back rather than pressing one
            if (deckAlpha < 0.5f) {
                Box(Modifier.matchParentSize().pointerInput(Unit) { detectTapGestures { touched++ } })
            }
            }
        }
    }
}

/** How much of the way to the mini player the cover is, for a sheet [c] of the way closed: ahead of the sheet, so it lands first. */
private fun dockShare(c: Float): Float = (c / 0.9f).coerceIn(0f, 1f)

private fun lerpRect(a: Rect, b: Rect, t: Float) = Rect(
    lerp(a.left, b.left, t), lerp(a.top, b.top, t), lerp(a.right, b.right, t), lerp(a.bottom, b.bottom, t),
)

/** Seek bar, transport, volume and toggles, for the panels to leave room for. */
private val DeckHeight = 236.dp

/**
 * The cover in the player. Crossfades between songs; across the top it melts
 * into the colours below; as a card it sinks back a little while paused; as a
 * record it turns. A sideways drag skips, a double-tap on either half goes
 * back or ahead ten seconds.
 */
@Composable
private fun HeroArt(
    song: Song,
    motion: String?,
    style: PlayerStyle,
    playing: Boolean,
    pulse: Boolean,
    fadeBottom: () -> Float,
    topShade: () -> Float,
    shadeHeight: Float,
    radius: () -> Float,
    skip: () -> Float,
    gestures: Boolean,
    onSkipDrag: (Float) -> Unit,
    onSkipEnd: () -> Unit,
    onSeekBy: (Long) -> Unit,
    onTap: () -> Unit,
) {
    val beat by PlayerHub.pulse.collectAsState()
    val hit = remember { Animatable(0f) }
    LaunchedEffect(beat, pulse) {
        if (!pulse || android.os.SystemClock.elapsedRealtime() - beat > 200) return@LaunchedEffect
        hit.snapTo(1f)
        hit.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessLow))
    }
    val rest by animateFloatAsState(
        if (playing || style == PlayerStyle.Full) 1f else 0.88f,
        tween(500, easing = androidx.compose.animation.core.CubicBezierEasing(0.215f, 0.61f, 0.355f, 1f)),
        label = "rest",
    )
    val spin = remember { Animatable(0f) }
    LaunchedEffect(playing, style) {
        if (!playing || style != PlayerStyle.Vinyl) return@LaunchedEffect
        while (true) spin.animateTo(spin.value + 360f, tween(9_000, easing = LinearEasing))
    }
    var hint by remember { mutableIntStateOf(0) }
    var hintKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(hintKey) {
        if (hintKey == 0) return@LaunchedEffect
        delay(650)
        hint = 0
    }
    val round = style == PlayerStyle.Vinyl
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val s = rest * (1f + 0.02f * hit.value) * (1f - (abs(skip()) / 4000f).coerceAtMost(0.06f))
                scaleX = s
                scaleY = s
                translationX = skip() * 0.85f
                rotationZ = if (round) spin.value % 360f else skip() / 90f
                shape = if (round) CircleShape else RoundedCornerShape(radius())
                clip = true
                shadowElevation = if (style == PlayerStyle.Full) 0f else 24.dp.toPx() * rest
                compositingStrategy = CompositingStrategy.Offscreen
            }
            .drawWithContent {
                drawContent()
                val f = fadeBottom()
                if (f > 0.01f) {
                    // The bottom of the cover melts into the colours under it
                    drawRect(
                        Brush.verticalGradient(0f to Color.Black, 0.6f to Color.Black, 0.82f to Color.Black.copy(alpha = 1f - 0.7f * f), 1f to Color.Black.copy(alpha = 1f - f)),
                        blendMode = BlendMode.DstIn,
                    )
                }
                val shade = topShade()
                if (shade > 0.01f) {
                    drawRect(
                        Brush.verticalGradient(
                            0f to Color.Black.copy(alpha = 0.5f * shade),
                            0.55f to Color.Black.copy(alpha = 0.2f * shade),
                            1f to Color.Transparent,
                            endY = shadeHeight,
                        ),
                        size = androidx.compose.ui.geometry.Size(size.width, shadeHeight),
                    )
                }
            }
            .then(
                if (!gestures) Modifier.clickable(remember { MutableInteractionSource() }, null, onClick = onTap) else Modifier
                    .pointerInput(song.id) {
                        detectHorizontalDragGestures(
                            onDragEnd = onSkipEnd,
                            onDragCancel = onSkipEnd,
                            onHorizontalDrag = { change, dx -> change.consume(); onSkipDrag(dx) },
                        )
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = { at ->
                            val ahead = at.x > size.width / 2
                            onSeekBy(if (ahead) 10_000 else -10_000)
                            hint = if (ahead) 1 else -1
                            hintKey++
                        })
                    },
            ),
    ) {
        val context = LocalContext.current
        Crossfade(song.thumbnail, animationSpec = tween(500), label = "cover") { url ->
            // Asked for at full size: laid out first at the mini player's size, it would load that small
            val request = remember(url) {
                coil3.request.ImageRequest.Builder(context).data(url?.let { com.nimaa.hidara.data.innertube.Parse.upscale(it, 1200) }).size(1200).build()
            }
            Box(Modifier.fillMaxSize().background(Color(0xFF2C2C2E))) {
                coil3.compose.AsyncImage(request, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            }
        }
        motion?.let { MotionVideo(it, playing, Modifier.fillMaxSize()) }
        if (round) VinylGrooves()
        if (hint != 0) {
            Box(Modifier.fillMaxSize(), contentAlignment = if (hint < 0) Alignment.CenterStart else Alignment.CenterEnd) {
                Text(
                    if (hint < 0) "−10 s" else "+10 s",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White,
                    modifier = Modifier.padding(24.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.5f)).padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/** Seek bar, transport, volume and the row of toggles. */
@Composable
private fun Deck(
    position: () -> Long,
    duration: Long,
    playing: Boolean,
    buffering: Boolean = false,
    sleepLabel: String?,
    mode: PlayerMode,
    onMode: (PlayerMode) -> Unit,
    onTouch: () -> Unit,
) {
    val context = LocalContext.current
    val graph = context.graph
    val player = graph.player
    val prefs by graph.settings.prefs.collectAsState()
    var effects by remember { mutableStateOf(false) }
    if (effects) EffectsQuickSheet(onDismiss = { effects = false })
    val now = rememberPosition(250)
    val song by player.current.collectAsState()
    var bestPart by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(song?.id) {
        bestPart = null
        song?.let { bestPart = graph.bestParts.of(it) }
    }
    val best = bestPart?.takeIf { duration > 0 && it < duration - 5_000 }
    Column(Modifier.clickable(remember { MutableInteractionSource() }, null, onClick = onTouch)) {
        val (left, right) = times(now, duration)
        ThinSlider(
            progress = if (duration > 0) now.toFloat() / duration else 0f,
            onSeek = { player.seekTo((it * duration).toLong()); onTouch() },
            left = left,
            right = right,
            marker = best?.let { it.toFloat() / duration },
            buffering = buffering,
            middle = {
                if (sleepLabel != null) {
                    Text(sleepLabel, style = MaterialTheme.typography.labelMedium, color = Ink.soft, maxLines = 1)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        QualityBadge()
                        if (best != null) BestPartButton { player.seekTo(best); onTouch() }
                    }
                }
            },
        )
        Row(
            Modifier.fillMaxWidth().padding(vertical = 2.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SkipButton(false, 34.dp, stringResource(R.string.previous)) { player.previous(); onTouch() }
            PlayPauseButton(playing, 46.dp, stringResource(if (playing) R.string.pause else R.string.play), { player.toggle(); onTouch() }, busy = buffering)
            SkipButton(true, 34.dp, stringResource(R.string.next)) { player.next(); onTouch() }
        }
        VolumeRow(Modifier.padding(horizontal = 4.dp))
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp, start = 18.dp, end = 18.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerToggle(R.drawable.ph_quotes_fill, stringResource(R.string.lyrics), mode == PlayerMode.Lyrics, { onMode(PlayerMode.Lyrics) })
            Box(contentAlignment = Alignment.Center) {
                PlayerToggle(
                    R.drawable.ph_sliders_horizontal_fill, stringResource(R.string.fx_title), prefs.fxOn,
                    { effects = true; graph.settings.update { copy(fxHintSeen = true) }; onTouch() },
                    glow = hidara.accent,
                )
                if (!prefs.fxHintSeen) FxHint(onSeen = { graph.settings.update { copy(fxHintSeen = true) } })
            }
            PlayerToggle(R.drawable.ph_broadcast, stringResource(R.string.output_picker), false, { openOutputPicker(context) })
            PlayerToggle(R.drawable.ph_list_bullets, stringResource(R.string.queue), mode == PlayerMode.Queue, { onMode(PlayerMode.Queue) })
        }
    }
}

/** The line being sung, swept, under the song's name; tap for the full lyrics. */
@Composable
private fun LyricStrip(lyrics: Lyrics?, time: androidx.compose.runtime.State<Long>, onOpen: () -> Unit) {
    val synced = lyrics as? Lyrics.Synced ?: return
    val sung = remember(synced) { synced.lines.filter { it.text.isNotBlank() } }
    val index by remember(sung) { derivedStateOf { Lrc.activeLine(sung, time.value + 200).coerceAtLeast(0) } }
    val line = sung.getOrNull(index) ?: return
    // Room for two rows whether the line needs one or two, so the title above doesn't bob with every line
    val twoRows = with(LocalDensity.current) { 44.sp.toDp() }
    Box(
        Modifier.padding(top = 10.dp).fillMaxWidth().heightIn(min = twoRows).clip(RoundedCornerShape(8.dp)).clickable(onClick = onOpen),
    ) {
        Crossfade(line, animationSpec = tween(320), label = "strip") { shown ->
            SweptLine(
                shown, time, playing = true,
                style = LyricStyle.copy(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight(700)),
                unsung = 0.45f,
            )
        }
    }
}

/** Like, with a burst of hearts when it's switched on. */
@Composable
private fun LikeButton(song: Song, isLiked: Boolean) {
    val context = LocalContext.current
    val graph = context.graph
    var burst by remember { mutableIntStateOf(0) }
    Box(contentAlignment = Alignment.Center) {
        HeartBurst(burst, Color.White)
        CircleButton(
            if (isLiked) R.drawable.ph_heart_fill else R.drawable.ph_heart,
            stringResource(if (isLiked) R.string.unlike else R.string.like),
            filled = isLiked,
        ) {
            if (!isLiked) burst++
            graph.scope.launch { setLiked(context, song, !isLiked) }
        }
    }
}

/** A small round translucent button on the player. */
@Composable
private fun CircleButton(icon: Int, label: String, filled: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.size(34.dp).clip(CircleShape).background(if (filled) Color.White.copy(alpha = 0.3f) else Ink.ghost).bounceClick(scale = 0.86f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), label, tint = Color.White, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun Pill(text: String, onClick: () -> Unit) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, color = Color.Black,
        modifier = Modifier.clip(CircleShape).background(Color.White.copy(alpha = 0.9f)).bounceClick(onClick = onClick).padding(horizontal = 14.dp, vertical = 7.dp),
    )
}

/** "Sound effects are here": once, over the button, fading away by itself after a few seconds or when it's tapped. */
@Composable
private fun FxHint(onSeen: () -> Unit) {
    val appear = remember { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(700)
        appear.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessLow))
        kotlinx.coroutines.delay(5_500)
        appear.animateTo(0f, tween(400))
        onSeen()
    }
    Box(
        Modifier
            .offset(y = (-52).dp)
            .graphicsLayer { alpha = appear.value; translationY = (1f - appear.value) * 10.dp.toPx(); scaleX = 0.9f + 0.1f * appear.value; scaleY = 0.9f + 0.1f * appear.value }
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.94f))
            .clickable(remember { MutableInteractionSource() }, null, onClick = onSeen)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(stringResource(R.string.fx_hint), style = MaterialTheme.typography.labelMedium, color = Color.Black, maxLines = 1, softWrap = false)
    }
}

/** Jumps to the part of the song people replay most. */
@Composable
private fun BestPartButton(onClick: () -> Unit) {
    Row(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .border(0.5.dp, Ink.faint, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(painterResource(R.drawable.ph_sparkle_fill), null, tint = Ink.full, modifier = Modifier.size(11.dp))
        Text(stringResource(R.string.best_part), style = MaterialTheme.typography.labelSmall, color = Ink.full, maxLines = 1)
    }
}

/** The real format playing: codec, bitrate or bit depth, sample rate, and Atmos or Spatial when true. */
@Composable
private fun QualityBadge() {
    val quality by com.nimaa.hidara.player.PlayerHub.quality.collectAsState()
    val label = quality?.label ?: return
    val special = quality?.let { it.atmos || it.spatial || (it.bits ?: 0) > 16 } == true
    Text(
        label,
        style = MaterialTheme.typography.labelSmall.copy(letterSpacing = androidx.compose.ui.unit.TextUnit(0.6f, androidx.compose.ui.unit.TextUnitType.Sp)),
        color = if (special) Ink.full else Ink.soft,
        maxLines = 1,
        modifier = Modifier
            .border(0.5.dp, if (special) Ink.soft else Ink.faint, RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
