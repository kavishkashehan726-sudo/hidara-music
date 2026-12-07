package com.nimaa.hidara.ui.wrapped

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.account.YtmSync
import com.nimaa.hidara.data.model.Song
import com.nimaa.hidara.graph
import com.nimaa.hidara.AppGraph
import com.nimaa.hidara.ui.components.Cover
import com.nimaa.hidara.ui.components.EmptyState
import com.nimaa.hidara.ui.components.PageGutter
import com.nimaa.hidara.ui.components.PageTitle
import com.nimaa.hidara.ui.components.PrimaryPill
import com.nimaa.hidara.ui.components.SectionTitle
import com.nimaa.hidara.ui.theme.Figtree
import com.nimaa.hidara.ui.theme.hidara
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class Period(val label: Int) { Month(R.string.wrapped_month), Year(R.string.wrapped_year), All(R.string.wrapped_all) }

data class ArtistStat(val name: String, val plays: Int, val picture: String?)

data class Wrapped(
    val minutes: Long,
    val plays: Int,
    val topSongs: List<Pair<Song, Int>>,
    val topArtists: List<ArtistStat>,
    val hours: List<Int>,
    val streak: Int,
    val elsewhere: Int,
    /** Minutes played in hidara on this phone, and on a PC signed in to the same account. */
    val phoneMinutes: Long = 0,
    val pcMinutes: Long = 0,
)

private fun range(period: Period): Pair<Long, Long> {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val from = when (period) {
        Period.Month -> today.withDayOfMonth(1)
        Period.Year -> today.withDayOfYear(1)
        Period.All -> LocalDate.of(2000, 1, 1)
    }
    return from.atStartOfDay(zone).toInstant().toEpochMilli() to Long.MAX_VALUE
}

suspend fun wrapped(graph: AppGraph, period: Period): Wrapped {
    val (from, to) = range(period)
    val plays = graph.db.plays()
    val stats = plays.songStats(from, to)
    val songs = graph.db.songs().getAll(stats.take(300).map { it.songId }).associateBy { it.id }
    val top = stats.take(10).mapNotNull { stat -> songs[stat.songId]?.toSong()?.let { it to stat.plays } }
    val artists = HashMap<String, Pair<Int, String?>>()
    for (stat in stats.take(300)) {
        val song = songs[stat.songId]?.toSong() ?: continue
        val name = song.artists.firstOrNull()?.name ?: continue
        val (count, pic) = artists[name] ?: (0 to song.thumbnail)
        artists[name] = (count + stat.plays) to pic
    }
    val hours = MutableList(24) { 0 }
    plays.hours(from, to).forEach { if (it.hour in 0..23) hours[it.hour] = it.plays }
    val days = plays.days(from, to).map { LocalDate.parse(it.day, DateTimeFormatter.ISO_LOCAL_DATE) }
    val bySource = plays.bySource(from, to).associate { it.source to it.ms / 60_000 }
    var streak = 0
    var run = 0
    var previous: LocalDate? = null
    for (day in days) {
        run = if (previous != null && previous.plusDays(1) == day) run + 1 else 1
        streak = maxOf(streak, run)
        previous = day
    }
    return Wrapped(
        minutes = stats.sumOf { it.ms } / 60_000,
        plays = stats.sumOf { it.plays },
        topSongs = top,
        topArtists = artists.entries.sortedByDescending { it.value.first }.take(8).map { ArtistStat(it.key, it.value.first, it.value.second) },
        hours = hours,
        streak = streak,
        elsewhere = plays.countFrom(YtmSync.SOURCE, from, to),
        phoneMinutes = bySource["phone"] ?: 0,
        pcMinutes = bySource["hidara"] ?: 0,
    )
}

/** This year's Wrapped in the small shape friends see on a profile; null with nothing played yet. */
suspend fun wrappedShare(graph: AppGraph): kotlinx.serialization.json.JsonObject? {
    val w = wrapped(graph, Period.Year)
    if (w.plays == 0) return null
    return kotlinx.serialization.json.buildJsonObject {
        put("period", kotlinx.serialization.json.JsonPrimitive(LocalDate.now().year.toString()))
        put("minutes", kotlinx.serialization.json.JsonPrimitive(w.minutes))
        put("plays", kotlinx.serialization.json.JsonPrimitive(w.plays))
        put("songs", kotlinx.serialization.json.JsonPrimitive(w.topSongs.size))
        put("streak", kotlinx.serialization.json.JsonPrimitive(w.streak))
        val peak = w.hours.indices.maxByOrNull { w.hours[it] }
        if (peak != null && w.hours[peak] > 0) put("topHour", kotlinx.serialization.json.JsonPrimitive(peak))
        put("topSongs", kotlinx.serialization.json.buildJsonArray {
            w.topSongs.take(5).forEach { (song, plays) ->
                add(kotlinx.serialization.json.buildJsonObject {
                    put("title", kotlinx.serialization.json.JsonPrimitive(song.title))
                    put("artist", kotlinx.serialization.json.JsonPrimitive(song.artistLine))
                    song.thumbnail?.takeIf { it.startsWith("https://") }?.let { put("thumb", kotlinx.serialization.json.JsonPrimitive(it)) }
                    put("plays", kotlinx.serialization.json.JsonPrimitive(plays))
                })
            }
        })
        put("topArtists", kotlinx.serialization.json.buildJsonArray {
            w.topArtists.take(5).forEach { a ->
                add(kotlinx.serialization.json.buildJsonObject {
                    put("name", kotlinx.serialization.json.JsonPrimitive(a.name))
                    a.picture?.takeIf { it.startsWith("https://") }?.let { put("thumb", kotlinx.serialization.json.JsonPrimitive(it)) }
                })
            }
        })
    }
}

private val Huge = TextStyle(fontFamily = Figtree, fontWeight = FontWeight(800), fontSize = 88.sp, lineHeight = 84.sp, letterSpacing = (-0.05).em)

@Composable
fun WrappedScreen(contentPadding: PaddingValues) {
    val graph = LocalContext.current.graph
    var period by rememberSaveable { mutableStateOf(Period.Year) }
    val total by graph.db.plays().totalPlays().collectAsState(0)
    val data by produceState<Wrapped?>(null, period, total) { value = wrapped(graph, period) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item {
            Column(Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(horizontal = PageGutter)) {
                Spacer(Modifier.height(8.dp))
                val nav = com.nimaa.hidara.ui.LocalNav.current
                com.nimaa.hidara.ui.components.GlassButton(R.drawable.ph_caret_left, stringResource(R.string.back), { nav.back() }, Modifier.offset(x = (-8).dp))
                Spacer(Modifier.height(10.dp))
                PageTitle(stringResource(R.string.title_wrapped))
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Period.entries.forEach { p ->
                        FilterChip(
                            selected = p == period,
                            onClick = { period = p },
                            label = { Text(stringResource(p.label), style = MaterialTheme.typography.labelLarge) },
                            shape = CircleShape,
                            border = FilterChipDefaults.filterChipBorder(true, p == period, Color.Transparent, Color.Transparent),
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = hidara.bg2, labelColor = hidara.fg1,
                                selectedContainerColor = hidara.fg0, selectedLabelColor = hidara.bg0,
                            ),
                        )
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
        val w = data ?: return@LazyColumn
        if (w.plays == 0) {
            item {
                EmptyState(
                    stringResource(R.string.wrapped_empty_heading),
                    stringResource(R.string.wrapped_empty_body),
                    Modifier.padding(horizontal = PageGutter),
                )
            }
            return@LazyColumn
        }
        item {
            // The one big number
            Column(Modifier.padding(horizontal = PageGutter)) {
                Text("%,d".format(w.minutes), style = Huge, color = hidara.fg0)
                Text(stringResource(R.string.wrapped_minutes), style = MaterialTheme.typography.headlineSmall, color = hidara.fg1)
                Text(stringResource(R.string.wrapped_plays, w.plays), style = MaterialTheme.typography.bodyMedium, color = hidara.accent)
                if (w.pcMinutes > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        stringResource(R.string.wrapped_devices, "%,d".format(w.phoneMinutes), "%,d".format(w.pcMinutes)),
                        style = MaterialTheme.typography.bodyMedium, color = hidara.fg1,
                    )
                }
                if (w.elsewhere > 0) {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.wrapped_elsewhere, w.elsewhere), style = MaterialTheme.typography.bodySmall, color = hidara.fg2)
                }
            }
            Spacer(Modifier.height(32.dp))
        }
        w.topSongs.firstOrNull()?.let { (song, count) ->
            item {
                TopSong(song, count)
                Spacer(Modifier.height(28.dp))
            }
        }
        item {
            SectionTitle(stringResource(R.string.wrapped_top_songs), Modifier.padding(horizontal = PageGutter))
            Spacer(Modifier.height(8.dp))
            w.topSongs.take(5).forEachIndexed { i, (song, count) -> RankRow(i + 1, song, count) }
            Spacer(Modifier.height(12.dp))
            Box(Modifier.padding(horizontal = PageGutter)) {
                PrimaryPill(stringResource(R.string.wrapped_play_top), { graph.player.play(w.topSongs.map { it.first }, source = null) })
            }
            Spacer(Modifier.height(32.dp))
        }
        if (w.topArtists.isNotEmpty()) {
            item {
                SectionTitle(stringResource(R.string.wrapped_top_artists), Modifier.padding(horizontal = PageGutter))
                Spacer(Modifier.height(12.dp))
                LazyRow(contentPadding = PaddingValues(horizontal = PageGutter), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(w.topArtists) { artist ->
                        Column(Modifier.width(104.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Cover(artist.picture, Modifier.size(96.dp), shape = CircleShape)
                            Spacer(Modifier.height(8.dp))
                            Text(artist.name, style = MaterialTheme.typography.titleMedium, color = hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(stringResource(R.string.wrapped_plays, artist.plays), style = MaterialTheme.typography.bodySmall, color = hidara.fg2)
                        }
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
        }
        item {
            SectionTitle(stringResource(R.string.wrapped_clock), Modifier.padding(horizontal = PageGutter))
            Spacer(Modifier.height(4.dp))
            val peak = w.hours.indices.maxByOrNull { w.hours[it] } ?: 0
            Text(
                stringResource(R.string.wrapped_peak, hourLabel(peak)), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1,
                modifier = Modifier.padding(horizontal = PageGutter),
            )
            Spacer(Modifier.height(16.dp))
            Clock(w.hours, peak)
            Spacer(Modifier.height(32.dp))
        }
        if (w.streak > 1) {
            item {
                Column(Modifier.padding(horizontal = PageGutter)) {
                    Text(stringResource(R.string.wrapped_streak, w.streak), style = MaterialTheme.typography.headlineSmall, color = hidara.fg0)
                    Text(stringResource(R.string.wrapped_streak_body), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1)
                }
                Spacer(Modifier.height(32.dp))
            }
        }
    }
}

private fun hourLabel(hour: Int): String = when {
    hour == 0 -> "midnight"
    hour == 12 -> "noon"
    hour < 12 -> "$hour am"
    else -> "${hour - 12} pm"
}

@Composable
private fun TopSong(song: Song, count: Int) {
    Column(Modifier.padding(horizontal = PageGutter)) {
        Text(stringResource(R.string.wrapped_top_song), style = MaterialTheme.typography.titleMedium, color = hidara.fg1)
        Spacer(Modifier.height(10.dp))
        Cover(song.thumbnail, Modifier.fillMaxWidth().aspectRatio(1f), shape = MaterialTheme.shapes.large)
        Spacer(Modifier.height(12.dp))
        Text(song.title, style = MaterialTheme.typography.headlineSmall, color = hidara.fg0, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(song.artistLine, style = MaterialTheme.typography.bodyMedium, color = hidara.fg1)
        Text(stringResource(R.string.wrapped_plays, count), style = MaterialTheme.typography.bodySmall, color = hidara.accent)
    }
}

@Composable
private fun RankRow(rank: Int, song: Song, count: Int) {
    Row(Modifier.fillMaxWidth().padding(horizontal = PageGutter, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "$rank", style = MaterialTheme.typography.headlineSmall, color = hidara.fg2,
            modifier = Modifier.width(32.dp),
        )
        Cover(song.thumbnail, Modifier.size(48.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(song.title, style = MaterialTheme.typography.titleMedium, color = hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artistLine, style = MaterialTheme.typography.bodySmall, color = hidara.fg2, maxLines = 1)
        }
        Text("$count", style = MaterialTheme.typography.titleMedium, color = hidara.accent)
    }
}

/** Plays by hour of day: 24 bars, the busiest one brightest. */
@Composable
private fun Clock(hours: List<Int>, peak: Int) {
    val max = (hours.maxOrNull() ?: 0).coerceAtLeast(1)
    val accent = hidara.accent
    val quiet = hidara.bg3
    Column(Modifier.padding(horizontal = PageGutter)) {
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val gap = 3.dp.toPx()
            val w = (size.width - gap * 23) / 24
            hours.forEachIndexed { i, count ->
                val h = (size.height * count / max).coerceAtLeast(3.dp.toPx())
                drawRoundRect(
                    color = if (i == peak) accent else if (count > 0) accent.copy(alpha = 0.45f) else quiet,
                    topLeft = Offset(i * (w + gap), size.height - h),
                    size = Size(w, h),
                    cornerRadius = CornerRadius(w / 3),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            listOf("12a", "6a", "12p", "6p").forEach { label ->
                Text(label, style = MaterialTheme.typography.bodySmall, color = hidara.fg2, modifier = Modifier.weight(1f))
            }
        }
    }
}
