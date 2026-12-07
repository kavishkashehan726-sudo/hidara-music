package com.nimaa.hidara.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.db.DownloadState
import com.nimaa.hidara.data.model.PlaylistItem
import com.nimaa.hidara.data.model.Song
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.components.Cover
import com.nimaa.hidara.ui.components.EmptyState
import com.nimaa.hidara.ui.components.NameDialog
import com.nimaa.hidara.ui.components.PageGutter
import com.nimaa.hidara.ui.components.PrimaryPill
import com.nimaa.hidara.ui.components.SectionHeader
import com.nimaa.hidara.ui.components.SongMenu
import com.nimaa.hidara.ui.components.SongRow
import com.nimaa.hidara.ui.components.TabPage
import com.nimaa.hidara.ui.components.TintPill
import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.search.ItemRow
import com.nimaa.hidara.ui.theme.hidara
import kotlinx.coroutines.launch

/** The library's lists, each a row on the Library tab and a page of its own. */
enum class Shelf(
    @param:StringRes val label: Int,
    @param:DrawableRes val icon: Int,
    @param:StringRes val emptyHeading: Int,
    @param:StringRes val emptyBody: Int,
) {
    Playlists(R.string.shelf_playlists, R.drawable.ph_playlist, R.string.shelf_playlists_empty_heading, R.string.shelf_playlists_empty_body),
    Artists(R.string.shelf_artists, R.drawable.ph_microphone_stage, R.string.shelf_artists_empty_heading, R.string.shelf_artists_empty_body),
    Albums(R.string.shelf_albums, R.drawable.ph_vinyl_record, R.string.shelf_albums_empty_heading, R.string.shelf_albums_empty_body),
    Songs(R.string.shelf_songs, R.drawable.ph_music_note, R.string.shelf_songs_empty_heading, R.string.shelf_songs_empty_body),
    Downloads(R.string.shelf_downloads, R.drawable.ph_download_simple, R.string.shelf_downloads_empty_heading, R.string.shelf_downloads_empty_body),
    Device(R.string.shelf_device, R.drawable.ph_device_mobile, R.string.shelf_device_empty_heading, R.string.shelf_device_empty_body),
}

/**
 * Library: one row per list, as in a music app on iOS (tinted glyph, name,
 * chevron), then History and Wrapped, then every playlist as a grid of covers.
 */
@Composable
fun LibraryScreen() {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val playlists by graph.library.playlists.collectAsState(emptyList())
    val liked by graph.library.liked.collectAsState(emptyList())
    val signedIn by graph.account.auth.collectAsState()
    var ytm by remember { mutableStateOf(emptyList<PlaylistItem>()) }
    LaunchedEffect(signedIn) {
        ytm = if (signedIn != null) runCatching { graph.ytm.libraryPlaylists() }.getOrDefault(emptyList()) else emptyList()
    }

    var importing by remember { mutableStateOf(false) }
    if (importing) SpotifyImportDialog(onDismiss = { importing = false })
    val spotifyLinked by graph.spotifyAccount.linked.collectAsState()
    TabPage(title = stringResource(R.string.title_library)) {
        item(key = "rows") {
            Column(Modifier.padding(top = 4.dp)) {
                Shelf.entries.forEach { shelf -> LibraryRow(shelf.icon, stringResource(shelf.label)) { nav.libraryShelf(shelf.name) } }
                LibraryRow(R.drawable.ph_clock_counter_clockwise, stringResource(R.string.history_open)) { nav.history() }
                LibraryRow(R.drawable.ph_sparkle, stringResource(R.string.tab_wrapped)) { nav.wrapped() }
                if (spotifyLinked) LibraryRow(R.drawable.ph_list_plus, stringResource(R.string.spl_title)) { nav.spotify() }
                LibraryRow(R.drawable.ph_playlist, stringResource(R.string.sp_title), divider = false) { importing = true }
            }
            Spacer(Modifier.height(30.dp))
            SectionHeader(stringResource(R.string.library_your_playlists), onMore = { nav.libraryShelf(Shelf.Playlists.name) })
            Spacer(Modifier.height(12.dp))
        }
        val cards = buildList<Card> {
            add(Card.Liked(liked.size))
            playlists.forEach { add(Card.Local(it.id, it.name, it.thumbnail, it.count)) }
            ytm.forEach { add(Card.Ytm(it)) }
        }
        val rows = cards.chunked(2)
        items(rows.size, key = { "c$it" }) { r ->
            Row(Modifier.padding(horizontal = PageGutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                rows[r].forEach { card -> GridCard(card, Modifier.weight(1f)) }
                if (rows[r].size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

private sealed interface Card {
    data class Liked(val count: Int) : Card
    data class Local(val id: Long, val name: String, val cover: String?, val count: Int) : Card
    data class Ytm(val playlist: PlaylistItem) : Card
}

@Composable
private fun GridCard(card: Card, modifier: Modifier) {
    val nav = LocalNav.current
    val (title, sub) = when (card) {
        is Card.Liked -> stringResource(R.string.liked_songs) to pluralStringResource(R.plurals.songs_count, card.count, card.count)
        is Card.Local -> card.name to pluralStringResource(R.plurals.songs_count, card.count, card.count)
        is Card.Ytm -> card.playlist.title to (card.playlist.subtitle ?: "YouTube Music")
    }
    Column(
        modifier.bounceClick(scale = 0.97f) {
            when (card) {
                is Card.Liked -> nav.liked()
                is Card.Local -> nav.localPlaylist(card.id)
                is Card.Ytm -> nav.playlist(card.playlist.id)
            }
        },
    ) {
        if (card is Card.Liked) {
            LikedArt(Modifier.fillMaxWidth().aspectRatio(1f))
        } else {
            Cover(if (card is Card.Local) card.cover else (card as Card.Ytm).playlist.thumbnail, Modifier.fillMaxWidth().aspectRatio(1f), shape = MaterialTheme.shapes.medium)
        }
        Spacer(Modifier.height(7.dp))
        Text(title, style = MaterialTheme.typography.bodyMedium, color = hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, style = MaterialTheme.typography.bodySmall, color = hidara.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Liked songs' cover: the tint running to amber, a white heart in it. */
@Composable
fun LikedArt(modifier: Modifier, iconSize: androidx.compose.ui.unit.Dp = 56.dp) {
    Box(
        modifier.clip(MaterialTheme.shapes.medium).background(Brush.linearGradient(listOf(hidara.accent, Color(0xFFFF3D6E), Color(0xFF8B2CF5)))),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(R.drawable.ph_heart_fill), null, tint = Color.White, modifier = Modifier.size(iconSize))
    }
}

@Composable
private fun LibraryRow(icon: Int, label: String, divider: Boolean = true, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(start = PageGutter, end = 16.dp).height(50.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(icon), null, tint = hidara.accent, modifier = Modifier.size(24.dp))
            Spacer(Modifier.width(16.dp))
            Text(label, style = MaterialTheme.typography.bodyLarge.copy(fontSize = MaterialTheme.typography.bodyLarge.fontSize * 1.08f), color = hidara.fg0, modifier = Modifier.weight(1f))
            Icon(painterResource(R.drawable.ph_caret_right), null, tint = hidara.fg3, modifier = Modifier.size(16.dp))
        }
        if (divider) HorizontalDivider(Modifier.padding(start = PageGutter + 40.dp), thickness = 0.5.dp, color = hidara.line)
    }
}

/** One of the library's lists on a page of its own, under its name. */
@Composable
fun LibraryShelfScreen(name: String) {
    val shelf = Shelf.entries.firstOrNull { it.name == name } ?: Shelf.Playlists
    val nav = LocalNav.current
    var menuFor by remember { mutableStateOf<Song?>(null) }
    menuFor?.let { SongMenu(it, onDismiss = { menuFor = null }) }
    TabPage(title = stringResource(shelf.label), onBack = { nav.back() }, actions = {}) {
        item(key = shelf.name) {
            when (shelf) {
                Shelf.Playlists -> PlaylistsList()
                Shelf.Songs -> SongsList(onMore = { menuFor = it })
                Shelf.Albums -> SavedAlbums()
                Shelf.Artists -> SavedArtists()
                Shelf.Downloads -> DownloadsList(onMore = { menuFor = it })
                Shelf.Device -> DeviceList(onMore = { menuFor = it })
            }
        }
    }
}

@Composable
private fun Empty(shelf: Shelf, action: (@Composable () -> Unit)? = null) {
    EmptyState(
        stringResource(shelf.emptyHeading), stringResource(shelf.emptyBody),
        Modifier.padding(horizontal = PageGutter, vertical = 20.dp), action,
    )
}

/** Play and Shuffle side by side, as on any list's page. */
@Composable
fun PlayShuffle(songs: List<Song>, modifier: Modifier = Modifier) {
    val graph = LocalContext.current.graph
    Row(modifier.padding(horizontal = PageGutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        TintPill(R.drawable.ph_play_fill, stringResource(R.string.play), { graph.player.play(songs) }, Modifier.weight(1f))
        TintPill(R.drawable.ph_shuffle, stringResource(R.string.shuffle), { graph.player.play(songs, shuffle = true) }, Modifier.weight(1f))
    }
}

@Composable
private fun PlaylistsList() {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val playlists by graph.library.playlists.collectAsState(emptyList())
    val liked by graph.library.liked.collectAsState(emptyList())
    val signedIn by graph.account.auth.collectAsState()
    var naming by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var ytm by remember { mutableStateOf(emptyList<PlaylistItem>()) }
    LaunchedEffect(signedIn) {
        ytm = if (signedIn != null) runCatching { graph.ytm.libraryPlaylists() }.getOrDefault(emptyList()) else emptyList()
    }
    if (importing) SpotifyImportDialog(onDismiss = { importing = false })
    if (naming) {
        NameDialog(stringResource(R.string.new_playlist), "", onDismiss = { naming = false }) { name ->
            scope.launch { nav.localPlaylist(graph.library.createPlaylist(name)) }
            naming = false
        }
    }
    Column {
        ListRow(
            title = stringResource(R.string.new_playlist), subtitle = null,
            art = {
                Box(Modifier.size(56.dp).clip(MaterialTheme.shapes.small).background(hidara.bg1), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ph_plus), null, tint = hidara.accent)
                }
            },
            titleColor = hidara.accent,
        ) { naming = true }
        ListRow(
            title = stringResource(R.string.sp_title), subtitle = stringResource(R.string.sp_row_body),
            art = {
                Box(Modifier.size(56.dp).clip(MaterialTheme.shapes.small).background(hidara.bg1), contentAlignment = Alignment.Center) {
                    Icon(painterResource(R.drawable.ph_playlist), null, tint = hidara.accent)
                }
            },
            titleColor = hidara.accent,
        ) { importing = true }
        ListRow(
            stringResource(R.string.liked_songs), pluralStringResource(R.plurals.songs_count, liked.size, liked.size),
            art = { LikedArt(Modifier.size(56.dp), 24.dp) },
        ) { nav.liked() }
        playlists.forEach { p ->
            ListRow(p.name, pluralStringResource(R.plurals.songs_count, p.count, p.count), art = { Cover(p.thumbnail, Modifier.size(56.dp)) }) { nav.localPlaylist(p.id) }
        }
        if (ytm.isNotEmpty()) {
            Spacer(Modifier.height(20.dp))
            SectionHeader(stringResource(R.string.from_youtube_music))
            Spacer(Modifier.height(6.dp))
            ytm.forEach { p -> ListRow(p.title, p.subtitle, art = { Cover(p.thumbnail, Modifier.size(56.dp)) }) { nav.playlist(p.id) } }
        }
    }
}

@Composable
private fun ListRow(title: String, subtitle: String?, art: @Composable () -> Unit, titleColor: Color = hidara.fg0, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(horizontal = PageGutter, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            art()
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = titleColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = hidara.fg2, maxLines = 1) }
            }
            Icon(painterResource(R.drawable.ph_caret_right), null, tint = hidara.fg3, modifier = Modifier.size(16.dp))
        }
        HorizontalDivider(Modifier.padding(start = PageGutter + 70.dp), thickness = 0.5.dp, color = hidara.line)
    }
}

@Composable
private fun SongsList(onMore: (Song) -> Unit) {
    val graph = LocalContext.current.graph
    val liked by graph.library.liked.collectAsState(null)
    val current by graph.player.current.collectAsState()
    val playing by graph.player.isPlaying.collectAsState()
    val songs = liked ?: return
    if (songs.isEmpty()) return Empty(Shelf.Songs)
    Column {
        PlayShuffle(songs)
        songs.forEachIndexed { i, song ->
            SongRow(song, { graph.player.play(songs, i) }, isCurrent = current?.id == song.id, isPlaying = playing, onMore = { onMore(song) })
        }
    }
}

@Composable
private fun SavedAlbums() {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val albums by graph.library.savedAlbums.collectAsState(null)
    val list = albums ?: return
    if (list.isEmpty()) return Empty(Shelf.Albums)
    Column {
        list.chunked(2).forEach { pair ->
            Row(Modifier.padding(horizontal = PageGutter, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                pair.forEach { album ->
                    Column(Modifier.weight(1f).bounceClick(scale = 0.97f) { nav.album(album.id) }) {
                        Cover(album.thumbnail, Modifier.fillMaxWidth().aspectRatio(1f), shape = MaterialTheme.shapes.medium)
                        Spacer(Modifier.height(7.dp))
                        Text(album.title, style = MaterialTheme.typography.bodyMedium, color = hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(album.artistLine, style = MaterialTheme.typography.bodySmall, color = hidara.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SavedArtists() {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val artists by graph.library.savedArtists.collectAsState(null)
    val list = artists ?: return
    if (list.isEmpty()) return Empty(Shelf.Artists)
    Column { list.forEach { ItemRow(it) { nav.artist(it.id) } } }
}

@Composable
private fun DownloadsList(onMore: (Song) -> Unit) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    val rows by graph.downloads.all.collectAsState(null)
    val done by graph.downloads.songs.collectAsState(emptyList())
    val list = rows ?: return
    val note = @Composable {
        Text(
            stringResource(R.string.downloads_private), style = MaterialTheme.typography.bodySmall, color = hidara.fg2,
            modifier = Modifier.padding(horizontal = PageGutter, vertical = 8.dp),
        )
    }
    if (list.isEmpty()) {
        Empty(Shelf.Downloads)
        note()
        return
    }
    val songs = remember(list) { mutableStateOf(emptyMap<String, Song>()) }
    LaunchedEffect(list) {
        songs.value = graph.db.songs().getAll(list.map { it.songId }).associate { it.id to it.toSong() }
    }
    Column {
        if (done.isNotEmpty()) PlayShuffle(done)
        note()
        for (row in list) {
            val song = songs.value[row.songId] ?: continue
            SongRow(
                song,
                onClick = {
                    when (row.state) {
                        DownloadState.Done -> graph.player.play(done, done.indexOfFirst { it.id == song.id }.coerceAtLeast(0))
                        DownloadState.Failed -> scope.launch { graph.downloads.remove(song.id); graph.downloads.add(listOf(song)) }
                        else -> Unit
                    }
                },
                onMore = { onMore(song) },
            )
            when (row.state) {
                DownloadState.Running, DownloadState.Queued -> LinearProgressIndicator(
                    progress = { if (row.totalBytes > 0) row.bytes.toFloat() / row.totalBytes else 0f },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = PageGutter).height(2.dp),
                    color = hidara.accent,
                    trackColor = hidara.bg2,
                )
                DownloadState.Failed -> Text(
                    stringResource(R.string.download_failed), style = MaterialTheme.typography.bodySmall, color = hidara.danger,
                    modifier = Modifier.padding(horizontal = PageGutter),
                )
                DownloadState.Done -> Unit
            }
        }
    }
}

@Composable
private fun DeviceList(onMore: (Song) -> Unit) {
    val graph = LocalContext.current.graph
    var allowed by remember { mutableStateOf(graph.device.allowed()) }
    var songs by remember { mutableStateOf<List<Song>?>(null) }
    val current by graph.player.current.collectAsState()
    val playing by graph.player.isPlaying.collectAsState()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    LaunchedEffect(allowed) { if (allowed) songs = graph.device.songs() }
    if (!allowed) {
        Empty(Shelf.Device) { PrimaryPill(stringResource(R.string.allow_access), { ask.launch(graph.device.permission) }) }
        return
    }
    val list = songs ?: return
    if (list.isEmpty()) {
        Text(
            stringResource(R.string.shelf_device_none), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1,
            modifier = Modifier.padding(horizontal = PageGutter, vertical = 20.dp),
        )
        return
    }
    Column {
        PlayShuffle(list)
        list.forEachIndexed { i, song ->
            SongRow(song, { graph.player.play(list, i) }, isCurrent = current?.id == song.id, isPlaying = playing, onMore = { onMore(song) })
        }
    }
}

/** Songs played lately, newest first. */
@Composable
fun HistoryScreen() {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val recent by graph.library.recent(300).collectAsState(null)
    val current by graph.player.current.collectAsState()
    val playing by graph.player.isPlaying.collectAsState()
    var menuFor by remember { mutableStateOf<Song?>(null) }
    menuFor?.let { SongMenu(it, onDismiss = { menuFor = null }) }
    TabPage(title = stringResource(R.string.title_history), onBack = { nav.back() }, actions = {}) {
        val songs = recent ?: return@TabPage
        if (songs.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.history_empty), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1,
                    modifier = Modifier.padding(horizontal = PageGutter),
                )
            }
        }
        itemsIndexed(songs, key = { _, s -> s.id }) { i, song ->
            SongRow(song, { graph.player.play(songs, i) }, isCurrent = current?.id == song.id, isPlaying = playing, onMore = { menuFor = song })
        }
    }
}
