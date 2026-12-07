package com.nimaa.hidara.ui.social

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.cloud.CloudException
import com.nimaa.hidara.data.social.PublicProfile
import com.nimaa.hidara.data.social.WrappedShare
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.Load
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.components.Cover
import com.nimaa.hidara.ui.components.GroupGap
import com.nimaa.hidara.ui.components.GroupRow
import com.nimaa.hidara.ui.components.GroupedSection
import com.nimaa.hidara.ui.components.LocalToast
import com.nimaa.hidara.ui.components.PageGutter
import com.nimaa.hidara.ui.components.SectionHeader
import com.nimaa.hidara.ui.components.SongRow
import com.nimaa.hidara.ui.components.TabPage
import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.rememberLoad
import com.nimaa.hidara.ui.theme.hidara
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch

/** Someone's profile: who they are, since when, what they're playing or played, their Wrapped. */
@Composable
fun PersonScreen(id: String) {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val social = graph.social
    var version by remember { mutableStateOf(0) }
    val loader = rememberLoad(id to version) { social.profile(id) }
    val presence by social.presence.collectAsState()
    val friends by social.friends.collectAsState()
    var dialog by remember { mutableStateOf<String?>(null) }
    val offline = stringResource(R.string.acc_offline)

    fun act(block: suspend () -> Unit) = scope.launch {
        try {
            block()
            version++
        } catch (e: CloudException) {
            toast.showSnackbar(e.message.orEmpty())
        } catch (_: Exception) {
            toast.showSnackbar(offline)
        }
    }

    val state = loader.state
    val profile = (state as? Load.Ready)?.value
    // The friends list knows about a request or an accept before the profile is fetched again
    val relation = profile?.let { p ->
        val f = friends
        when {
            p.relation == "me" -> "me"
            f == null -> p.relation
            f.friends.any { it.person.id == id } -> "friends"
            f.incoming.any { it.person.id == id } -> "incoming"
            f.outgoing.any { it.person.id == id } -> "outgoing"
            else -> "none"
        }
    }

    TabPage(title = profile?.person?.handle?.let { "@$it" } ?: "", onBack = { nav.back() }, actions = {}) {
        when (state) {
            is Load.Loading -> item {
                Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(26.dp), color = hidara.fg2, strokeWidth = 2.dp)
                }
            }
            is Load.Failed -> item {
                Text(state.message, style = MaterialTheme.typography.bodyMedium, color = hidara.fg1, modifier = Modifier.padding(PageGutter))
            }
            is Load.Ready -> {
                val p = state.value
                val live = presence[id]
                item(key = "head") { Header(p, live?.online == true) }
                item(key = "actions") {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = PageGutter, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    ) {
                        when (relation) {
                            "me" -> SocialButton(stringResource(R.string.acc_profile), onClick = { nav.profile() }, filled = false)
                            "friends" -> {
                                SocialButton(stringResource(R.string.soc_message), onClick = { nav.chat(id) })
                                SocialButton(stringResource(R.string.soc_unfriend), onClick = { dialog = "unfriend" }, filled = false)
                            }
                            "incoming" -> {
                                SocialButton(stringResource(R.string.soc_accept), onClick = { act { social.addFriend(id) } })
                                SocialButton(stringResource(R.string.soc_decline), onClick = { act { social.removeFriend(id) } }, filled = false)
                            }
                            "outgoing" -> SocialButton(stringResource(R.string.soc_cancel_request), onClick = { act { social.removeFriend(id) } }, filled = false)
                            else -> SocialButton(stringResource(R.string.soc_add_friend), onClick = { act { social.addFriend(id) } })
                        }
                    }
                    Spacer(Modifier.height(18.dp))
                }
                // Live: what they're playing right now
                val song = live?.song
                if (live?.online == true && song != null) {
                    item(key = "now") {
                        SectionHeader(stringResource(R.string.soc_listening_now), Modifier.padding(bottom = 10.dp))
                        Row(
                            Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(hidara.bg1)
                                .bounceClick(scale = 0.98f) { graph.player.play(listOf(song)) }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Cover(song.thumbnail, Modifier.size(58.dp), RoundedCornerShape(10.dp))
                            HSpace(12.dp)
                            Column(Modifier.weight(1f)) {
                                Text(if (live.playing) stringResource(R.string.soc_listening_now) else stringResource(R.string.soc_paused), style = MaterialTheme.typography.labelMedium, color = if (live.playing) OnlineGreen else hidara.fg2)
                                Text(song.title, style = MaterialTheme.typography.titleMedium, color = hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(song.artistLine, style = MaterialTheme.typography.bodySmall, color = hidara.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Icon(
                                painterResource(R.drawable.ph_play_fill), null, tint = Color.White,
                                modifier = Modifier.size(38.dp).clip(CircleShape).background(hidara.accent).padding(10.dp),
                            )
                        }
                        GroupGap()
                    }
                }
                val recent = p.recent
                if ((relation == "friends" || relation == "me") && !(recent.isNullOrEmpty() && live?.online == true && song != null)) {
                    item(key = "recent-title") { SectionHeader(stringResource(R.string.soc_recently_played), Modifier.padding(bottom = 10.dp)) }
                    when {
                        recent == null -> item { Text(stringResource(R.string.soc_private_activity), color = hidara.fg2, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = PageGutter)) }
                        recent.isEmpty() -> item { Text(stringResource(R.string.soc_nothing_played), color = hidara.fg2, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = PageGutter)) }
                        else -> recent.take(6).forEach { r ->
                            item(key = "recent-" + r.song.id + r.at) { SongRow(r.song, onClick = { graph.player.play(recent.map { it.song }, recent.indexOf(r)) }) }
                        }
                    }
                    item { GroupGap() }
                }
                p.wrapped?.let { w -> item(key = "wrapped") { WrappedCard(w); GroupGap() } }
                if (relation != "me") {
                    item(key = "safety") {
                        GroupedSection {
                            GroupRow(stringResource(R.string.soc_report), icon = R.drawable.ph_flag_fill, iconColor = Color(0xFFFF9F0A), onClick = { dialog = "report" })
                            GroupRow(stringResource(R.string.soc_block), icon = R.drawable.ph_prohibit_fill, iconColor = hidara.danger, divider = false, titleColor = hidara.danger, onClick = { dialog = "block" })
                        }
                        GroupGap()
                    }
                }
            }
        }
    }

    val p = profile ?: return
    when (dialog) {
        "report" -> ReportDialog(p.person, null) { dialog = null }
        "block" -> ConfirmDialog(
            stringResource(R.string.soc_block) + " @" + p.person.handle, stringResource(R.string.soc_block_body), stringResource(R.string.soc_block),
            onDismiss = { dialog = null },
        ) { act { social.block(id); nav.back() } }
        "unfriend" -> ConfirmDialog(
            stringResource(R.string.soc_unfriend), stringResource(R.string.soc_unfriend_body), stringResource(R.string.soc_unfriend),
            onDismiss = { dialog = null },
        ) { act { social.removeFriend(id) } }
    }
}

@Composable
private fun Header(p: PublicProfile, online: Boolean) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        PersonAvatar(p.person, 104.dp, online = online)
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(p.person.name, style = MaterialTheme.typography.headlineMedium, color = hidara.fg0, textAlign = TextAlign.Center)
            BadgeChip(p.person.badge)
        }
        p.person.handle?.let { Text("@$it", style = MaterialTheme.typography.bodyMedium, color = hidara.fg2) }
        if (p.bio.isNotBlank()) {
            Text(p.bio, style = MaterialTheme.typography.bodyMedium, color = hidara.fg1, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp, start = 32.dp, end = 32.dp))
        }
        Spacer(Modifier.height(10.dp))
        val since = if (p.joined > 0) DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(p.joined)) else null
        val friendsText = if (p.friends == 1) stringResource(R.string.soc_friends_one) else stringResource(R.string.soc_friends_count, p.friends)
        Text(
            listOfNotNull(since?.let { stringResource(R.string.soc_member_since, it) }, friendsText).joinToString("  ·  "),
            style = MaterialTheme.typography.labelMedium, color = hidara.fg2,
        )
    }
}

/** A friend's Wrapped, small: minutes, top songs and artists, on the app's own colours. */
@Composable
fun WrappedCard(w: WrappedShare, modifier: Modifier = Modifier) {
    Column(
        modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(Brush.linearGradient(listOf(hidara.accent, Color(0xFF3A1D6E), Color(0xFF0C2A33))))
            .padding(18.dp),
    ) {
        Text(stringResource(R.string.soc_wrapped, w.period), style = MaterialTheme.typography.labelLarge, color = Color.White.copy(alpha = 0.85f))
        Spacer(Modifier.height(6.dp))
        Text("%,d".format(w.minutes), fontSize = 44.sp, fontWeight = FontWeight.ExtraBold, color = Color.White, style = MaterialTheme.typography.displaySmall)
        Text(stringResource(R.string.soc_wrapped_minutes), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
        Spacer(Modifier.height(14.dp))
        Row {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.soc_wrapped_top_songs), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.75f))
                w.topSongs.take(5).forEachIndexed { i, (title, artist, _) ->
                    Text("${i + 1}. $title", style = MaterialTheme.typography.bodyMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (artist.isNotBlank()) Text("    $artist", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            HSpace(12.dp)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.soc_wrapped_top_artists), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.75f))
                w.topArtists.take(5).forEachIndexed { i, name ->
                    Text("${i + 1}. $name", style = MaterialTheme.typography.bodyMedium, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
