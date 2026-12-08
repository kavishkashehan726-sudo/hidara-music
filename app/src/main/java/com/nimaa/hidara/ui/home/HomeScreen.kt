package com.nimaa.hidara.ui.home

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.gestures.snapping.SnapPosition
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.platform.LocalDensity
import com.nimaa.hidara.ui.player.LocalPlayerSheet
import com.nimaa.hidara.ui.player.MotionVideo
import kotlin.math.abs
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nimaa.hidara.R
import com.nimaa.hidara.data.moving
import com.nimaa.hidara.data.mix.Mix
import com.nimaa.hidara.data.model.AlbumItem
import com.nimaa.hidara.data.model.ArtistItem
import com.nimaa.hidara.data.model.MusicItem
import com.nimaa.hidara.data.model.PlaylistItem
import com.nimaa.hidara.data.model.Shelf
import com.nimaa.hidara.data.model.Song
import com.nimaa.hidara.graph
import com.nimaa.hidara.player.PlayerConnection
import com.nimaa.hidara.ui.Load
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.Nav
import com.nimaa.hidara.ui.components.Cover
import com.nimaa.hidara.ui.components.EmptyState
import com.nimaa.hidara.ui.components.ErrorState
import com.nimaa.hidara.ui.components.ItemCard
import com.nimaa.hidara.ui.components.Mark
import com.nimaa.hidara.ui.components.PageGutter
import com.nimaa.hidara.ui.components.PrimaryPill
import com.nimaa.hidara.ui.components.SectionHeader
import com.nimaa.hidara.ui.components.ShelfRow
import com.nimaa.hidara.ui.components.SkeletonShelf
import com.nimaa.hidara.ui.components.SongMenu
import com.nimaa.hidara.ui.components.TabPage
import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.mix.MixCover
import com.nimaa.hidara.ui.mix.NewMixDialog
import com.nimaa.hidara.ui.rememberLoad
import com.nimaa.hidara.ui.theme.WordmarkStyle
import com.nimaa.hidara.ui.theme.Lite
import com.nimaa.hidara.ui.theme.hidara
import com.nimaa.hidara.ui.theme.rememberCoverColors
import com.nimaa.hidara.ui.update.UpdateBanner

/** What a tap on a card does: songs play (and become a radio), the rest open their page. */
fun openItem(item: MusicItem, nav: Nav, player: PlayerConnection, source: String? = null) = when (item) {
    is Song -> player.play(listOf(item), source = source)
    is AlbumItem -> nav.album(item.id)
    is ArtistItem -> nav.artist(item.id)
    is PlaylistItem -> nav.playlist(item.id)
}

/**
 * Home: the greeting as the page's big title, Top Picks (the mixes, as tall
 * cards), what was played lately, then YouTube Music's own shelves.
 */
@Composable
fun HomeScreen(onSearch: () -> Unit) {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val account by graph.account.info.collectAsState()
    val recent by graph.library.recent(16).collectAsState(emptyList())
    val mixes by graph.mixes.mixes.collectAsState()
    val home = rememberLoad(account?.name) { graph.music.home() }
    var menuFor by remember { mutableStateOf<Song?>(null) }
    var asking by remember { mutableStateOf(false) }
    menuFor?.let { SongMenu(it, onDismiss = { menuFor = null }) }
    if (asking) NewMixDialog(onDismiss = { asking = false })
    LaunchedEffect(Unit) { graph.mixes.refreshIfStale() }
    // Pull down to refresh: YouTube Music's shelves and the mixes
    var refreshing by remember { mutableStateOf(false) }
    LaunchedEffect(home.state) { if (home.state !is Load.Loading) refreshing = false }

    TabPage(
        title = greeting(account?.name),
        refreshing = refreshing,
        onRefresh = {
            refreshing = true
            home.retry()
            graph.mixes.refreshIfStale(force = true)
        },
        above = {
            Row(Modifier.padding(start = PageGutter, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Mark(size = 15.dp)
                Spacer(Modifier.width(6.dp))
                Text("hidara", style = WordmarkStyle.copy(fontSize = WordmarkStyle.fontSize * 0.62f), color = hidara.fg2)
            }
        },
    ) {
        item(key = "update") { UpdateBanner(Modifier.padding(bottom = 16.dp)) }
        item(key = "handoff") { HandoffCard(Modifier.padding(bottom = 16.dp)) }
        // Always there, even before any mix is built: "Make a mix" is the first card then
        run {
            item(key = "picks") {
                Column(if (Lite.on) Modifier else Modifier.animateItem()) {
                    SectionHeader(stringResource(R.string.home_top_picks), Modifier.padding(top = 4.dp))
                    Spacer(Modifier.height(12.dp))
                    TopPicks(mixes, onMix = { nav.mix(it.id) }, onNew = { asking = true })
                    Spacer(Modifier.height(30.dp))
                }
            }
        }
        if (recent.isNotEmpty()) {
            item(key = "recent") {
                Column(if (Lite.on) Modifier else Modifier.animateItem()) {
                SectionHeader(stringResource(R.string.home_recently_played), onMore = { nav.history() })
                Spacer(Modifier.height(10.dp))
                LazyRow(contentPadding = PaddingValues(horizontal = PageGutter), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(recent, key = { it.id }) { song ->
                        ItemCard(song, onClick = { graph.player.play(recent, recent.indexOf(song)) }, width = 140.dp, onLongClick = { menuFor = song })
                    }
                }
                Spacer(Modifier.height(30.dp))
                }
            }
        }
        when (val state = home.state) {
            is Load.Loading -> item { Column(verticalArrangement = Arrangement.spacedBy(28.dp)) { repeat(3) { SkeletonShelf() } } }
            is Load.Failed -> item {
                Spacer(Modifier.height(12.dp))
                ErrorState(state.message, home.retry)
            }
            is Load.Ready -> {
                val shelves = state.value
                if (shelves.isEmpty() && recent.isEmpty()) {
                    item {
                        EmptyState(
                            stringResource(R.string.home_empty_heading),
                            stringResource(R.string.home_empty_body),
                            Modifier.padding(horizontal = PageGutter),
                        ) { PrimaryPill(stringResource(R.string.home_empty_action), onSearch) }
                    }
                }
                // YouTube Music can send two shelves with the same title; a list key must be unique
                val keyed = shelves.let { list ->
                    val seen = HashMap<String, Int>()
                    list.map { shelf ->
                        val n = (seen[shelf.title] ?: 0) + 1
                        seen[shelf.title] = n
                        (if (n == 1) shelf.title else shelf.title + "#" + n) to shelf
                    }
                }
                items(keyed, key = { it.first }) { (_, shelf) ->
                    Column(if (Lite.on) Modifier else Modifier.animateItem()) {
                        if (shelf.items.count { it is Song } * 2 > shelf.items.size && shelf.items.size >= 8) {
                            QuickPicks(shelf, onPlay = { song -> graph.player.play(listOf(song)) }, onMore = { menuFor = it })
                        } else {
                            ShelfRow(shelf, onItem = { openItem(it, nav, graph.player) }, onHold = { item -> (item as? Song)?.let { song -> { menuFor = song } } })
                        }
                        Spacer(Modifier.height(30.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun greeting(name: String?): String {
    val hour = remember { java.time.LocalTime.now().hour }
    val word = stringResource(
        when (hour) {
            in 5..11 -> R.string.greet_morning
            in 12..16 -> R.string.greet_afternoon
            in 17..21 -> R.string.greet_evening
            else -> R.string.greet_night
        },
    )
    val first = name?.substringBefore(' ')?.takeIf { it.isNotBlank() && it.length <= 10 }
    return listOfNotNull(word, first).joinToString(", ")
}

/**
 * The mixes as tall posters that page sideways: a fling always comes to rest
 * with a card at the start, the art inside each card drifts a little against
 * the swipe, and the card at rest plays its moving cover when the album has
 * one (one clip at a time, never behind the player). The next card peeks in at
 * the edge so the row reads as one to swipe.
 */
@Composable
private fun TopPicks(mixes: List<Mix>, onMix: (Mix) -> Unit, onNew: () -> Unit) {
    if (mixes.isEmpty()) {
        NewMixBanner(onNew)
        return
    }
    val sheet = LocalPlayerSheet.current
    val row = rememberLazyListState()
    // A new mix lands at the front; without this the row would stay on whatever was first before
    LaunchedEffect(mixes.size) { row.scrollToItem(0) }
    val fling = rememberSnapFlingBehavior(row, SnapPosition.Start)
    // The card nearest the start, once the row has come to rest
    val atRest by remember {
        derivedStateOf {
            if (row.isScrollInProgress) -1
            else row.layoutInfo.visibleItemsInfo.minByOrNull { abs(it.offset) }?.index ?: 0
        }
    }
    val playerClosed by remember { derivedStateOf { (sheet?.offset ?: 1f) > 0.99f } }
    BoxWithConstraints {
        val width = (maxWidth - PageGutter * 2) * 0.74f
        val step = with(LocalDensity.current) { (width + 12.dp).toPx() }
        // How far card [index] is from the start, in cards (0 at rest there, negative once past)
        val distance = { index: Int ->
            val offset = row.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.offset
            if (offset == null) 1f else (offset / step).coerceIn(-1.5f, 1.5f)
        }
        LazyRow(
            state = row,
            flingBehavior = fling,
            contentPadding = PaddingValues(horizontal = PageGutter),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(mixes, key = { _, mix -> mix.id }) { index, mix ->
                PickCard(
                    mix,
                    Modifier.width(width),
                    active = index == atRest && playerClosed,
                    distance = { distance(index) },
                ) { onMix(mix) }
            }
            item(key = "new") { NewPickCard(Modifier.width(width * 0.5f).height(width / 0.75f), onNew) }
        }
    }
}

@Composable
private fun PickCard(mix: Mix, modifier: Modifier, active: Boolean, distance: () -> Float, onClick: () -> Unit) {
    val graph = LocalContext.current.graph
    val prefs by graph.settings.prefs.collectAsState()
    val cover = mix.songs.firstNotNullOfOrNull { it.thumbnail }
    val colors = rememberCoverColors(cover)
    // Asked for once the card first comes to rest, then kept
    var clip by remember(mix.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(mix.id, active, prefs.moving) {
        if (active && prefs.moving && clip == null) clip = motionFor(mix, graph.motion)
    }
    Box(
        modifier
            .aspectRatio(0.75f)
            .graphicsLayer {
                // Cards off to the side sit a touch smaller, so the one at rest reads as the one in hand
                val s = if (Lite.on) 1f else 1f - 0.04f * abs(distance()).coerceAtMost(1f)
                scaleX = s
                scaleY = s
            }
            .bounceClick(scale = 0.97f, onClick = onClick)
            .clip(MaterialTheme.shapes.large)
            .background(colors.deep),
    ) {
        // The art, a little larger than the card so it can drift against the swipe
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                scaleX = 1.1f
                scaleY = 1.1f
                if (!Lite.on) translationX = distance() * size.width * 0.09f
            },
        ) {
            // The caption's ground: the cover, stretched and out of focus
            if (Build.VERSION.SDK_INT >= 31 && cover != null && !Lite.on) {
                AsyncImage(
                    cover, null, contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().graphicsLayer { scaleY = 1.4f; translationY = size.height * 0.22f }
                        .blur(40.dp, BlurredEdgeTreatment.Rectangle),
                )
                Box(Modifier.fillMaxSize().background(colors.deep.copy(alpha = 0.35f)))
            }
            MixCover(mix, Modifier.fillMaxWidth(), titled = false, shape = RectangleShape)
            AnimatedVisibility(active && clip != null, enter = fadeIn(tween(300)), exit = fadeOut(tween(450))) {
                clip?.let { MotionVideo(it, playing = active, maxPixels = 720) }
            }
        }
        // Under the caption, enough shade for the words to hold on any picture
        Box(
            Modifier.fillMaxWidth().fillMaxHeight(0.45f).align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.55f))),
        )
        Column(Modifier.align(Alignment.BottomStart).padding(horizontal = 14.dp, vertical = 12.dp)) {
            Text(
                stringResource(if (mix.kind == com.nimaa.hidara.data.mix.MixKind.Daily) R.string.home_pick_daily else R.string.home_pick_mix).uppercase(),
                style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.7f),
            )
            Text(mix.title, style = MaterialTheme.typography.titleLarge, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(mix.subtitle, style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.72f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A moving cover for a mix: the first of its opening songs whose album has one, the tall cut if there is one. */
private suspend fun motionFor(mix: Mix, motion: com.nimaa.hidara.data.motion.MotionCovers): String? {
    for (song in mix.songs.distinctBy { it.album?.id ?: it.id }.take(3)) {
        val clip = motion.forSong(song) ?: continue
        return clip.tall ?: clip.square
    }
    return null
}

@Composable
private fun NewPickCard(modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(MaterialTheme.shapes.large).background(hidara.bg1).bounceClick(scale = 0.97f, onClick = onClick).padding(16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(hidara.bg2), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ph_plus), null, tint = hidara.accent)
        }
        Spacer(Modifier.height(12.dp))
        Text(stringResource(R.string.mixes_new), style = MaterialTheme.typography.titleSmall, color = hidara.fg0)
        Text(stringResource(R.string.home_new_mix_body), style = MaterialTheme.typography.bodySmall, color = hidara.fg2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/** Before any mix exists: one wide row that asks for the first. */
@Composable
private fun NewMixBanner(onNew: () -> Unit) {
    Row(
        Modifier.padding(horizontal = PageGutter).fillMaxWidth().clip(MaterialTheme.shapes.large).background(hidara.bg1)
            .bounceClick(scale = 0.98f, onClick = onNew).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clip(CircleShape).background(hidara.bg2), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ph_plus), null, tint = hidara.accent)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.mixes_new), style = MaterialTheme.typography.titleSmall, color = hidara.fg0)
            Text(stringResource(R.string.home_new_mix_body), style = MaterialTheme.typography.bodySmall, color = hidara.fg2)
        }
        Icon(painterResource(R.drawable.ph_caret_right), null, tint = hidara.fg3, modifier = Modifier.size(16.dp))
    }
}

/** A shelf of songs laid out four rows deep, scrolling sideways in columns. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickPicks(shelf: Shelf, onPlay: (Song) -> Unit, onMore: (Song) -> Unit) {
    Column {
        SectionHeader(shelf.title, subtitle = shelf.subtitle)
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints {
            val width = maxWidth - PageGutter * 2 - 28.dp
            LazyHorizontalGrid(
                rows = GridCells.Fixed(4),
                modifier = Modifier.height(62.dp * 4),
                contentPadding = PaddingValues(horizontal = PageGutter),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                items(shelf.items.filterIsInstance<Song>(), key = { it.id }) { song ->
                    Box(Modifier.width(width).height(62.dp).combinedClickable(onClick = { onPlay(song) }, onLongClick = { onMore(song) })) {
                        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                            Cover(song.thumbnail, Modifier.size(48.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(song.title, style = MaterialTheme.typography.titleMedium, color = hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(song.artistLine, style = MaterialTheme.typography.bodySmall, color = hidara.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Box(Modifier.size(36.dp).bounceClick { onMore(song) }, contentAlignment = Alignment.Center) {
                                Icon(painterResource(R.drawable.ph_dots_three_fill), stringResource(R.string.more), tint = hidara.fg0, modifier = Modifier.size(18.dp))
                            }
                        }
                        HorizontalDivider(Modifier.align(Alignment.BottomEnd).padding(start = 60.dp), thickness = 0.5.dp, color = hidara.line)
                    }
                }
            }
        }
    }
}
