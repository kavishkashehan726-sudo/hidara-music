package com.nimaa.hidara.ui.social

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.cloud.CloudException
import com.nimaa.hidara.data.social.FriendEntry
import com.nimaa.hidara.data.social.Person
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.components.Cover
import com.nimaa.hidara.ui.components.EmptyState
import com.nimaa.hidara.ui.components.GroupGap
import com.nimaa.hidara.ui.components.GroupRow
import com.nimaa.hidara.ui.components.GroupedSection
import com.nimaa.hidara.ui.components.LocalToast
import com.nimaa.hidara.ui.components.PageGutter
import com.nimaa.hidara.ui.components.SectionHeader
import com.nimaa.hidara.ui.components.TabPage
import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.theme.hidara
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The Friends tab. Signed out: what an account brings, no pressure. Signed in without a
 * handle: pick one. Then: requests, who's listening now, the community, chats and friends.
 */
@Composable
fun FriendsScreen() {
    val graph = LocalContext.current.graph
    val profile by graph.cloud.profile.collectAsState()
    val me = profile
    when {
        me == null -> Teaser()
        me.suspended -> TabPage(title = stringResource(R.string.soc_title)) {
            item { EmptyState(stringResource(R.string.soc_title), stringResource(R.string.soc_suspended), Modifier.padding(PageGutter)) }
        }
        me.handle == null -> HandleSetup()
        else -> {
            FriendsHome()
            FriendsWelcome()
        }
    }
}

/**
 * The first time someone opens Friends: a hello, and the few rules that keep it friendly.
 * Spamming or bad words again and again take someone out of the community on its own.
 */
@Composable
private fun FriendsWelcome() {
    val context = LocalContext.current
    val store = remember { context.getSharedPreferences("social", android.content.Context.MODE_PRIVATE) }
    var open by remember { mutableStateOf(!store.getBoolean("welcomed", false)) }
    if (!open) return
    val close = {
        store.edit().putBoolean("welcomed", true).apply()
        open = false
    }
    val rules = listOf(
        R.string.soc_rule_kind to R.string.soc_rule_kind_body,
        R.string.soc_rule_clean to R.string.soc_rule_clean_body,
        R.string.soc_rule_spam to R.string.soc_rule_spam_body,
        R.string.soc_rule_safe to R.string.soc_rule_safe_body,
        R.string.soc_rule_report to R.string.soc_rule_report_body,
    )
    androidx.compose.material3.AlertDialog(
        onDismissRequest = close,
        containerColor = hidara.bg1,
        title = { Text(stringResource(R.string.soc_welcome_title), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(
                Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.soc_welcome_body), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1)
                rules.forEach { (title, body) ->
                    Column {
                        Text(stringResource(title), style = MaterialTheme.typography.titleSmall, color = hidara.fg0)
                        Text(stringResource(body), style = MaterialTheme.typography.bodySmall, color = hidara.fg2)
                    }
                }
                Text(stringResource(R.string.soc_welcome_foot), style = MaterialTheme.typography.bodySmall, color = hidara.fg2)
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton(onClick = close) {
                Text(stringResource(R.string.soc_welcome_ok), color = hidara.accent)
            }
        },
    )
}

// ---------------------------------------------------------------- signed out

@Composable
private fun Teaser() {
    val nav = LocalNav.current
    TabPage(title = stringResource(R.string.soc_title)) {
        item {
            // A glimpse of what friends look like, softly out of focus
            Box(Modifier.fillMaxWidth().padding(horizontal = PageGutter, vertical = 8.dp)) {
                Column(Modifier.blur(6.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("Maya" to 0.9f, "Kavi" to 0.7f, "Jules" to 0.5f).forEach { (name, alpha) ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(hidara.bg1.copy(alpha = alpha)).padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PersonAvatar(Person(name, name, null, 0, null), 44.dp, online = true)
                            HSpace(12.dp)
                            Column {
                                Text(name, style = MaterialTheme.typography.titleMedium, color = hidara.fg0)
                                Box(Modifier.padding(top = 6.dp).size(140.dp, 9.dp).clip(CircleShape).background(hidara.bg3))
                            }
                        }
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = PageGutter, vertical = 18.dp)) {
                Text(stringResource(R.string.soc_teaser_title), style = MaterialTheme.typography.headlineMedium, color = hidara.fg0)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.soc_teaser_body), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1)
                Spacer(Modifier.height(18.dp))
                Perk(R.drawable.ph_broadcast_fill, R.string.soc_teaser_live, R.string.soc_teaser_live_body)
                Perk(R.drawable.ph_chat_circle_dots_fill, R.string.soc_teaser_chat, R.string.soc_teaser_chat_body)
                Perk(R.drawable.ph_users_three_fill, R.string.soc_teaser_community, R.string.soc_teaser_community_body)
                Spacer(Modifier.height(22.dp))
                SocialButton(stringResource(R.string.soc_teaser_cta), onClick = { nav.account() }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(10.dp))
                SocialButton(stringResource(R.string.soc_teaser_sign_in), onClick = { nav.account() }, modifier = Modifier.fillMaxWidth(), filled = false)
            }
        }
    }
}

@Composable
private fun Perk(icon: Int, title: Int, body: Int) {
    Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(hidara.bg1), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, tint = hidara.accent, modifier = Modifier.size(22.dp))
        }
        HSpace(14.dp)
        Column {
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall, color = hidara.fg0)
            Text(stringResource(body), style = MaterialTheme.typography.bodySmall, color = hidara.fg2)
        }
    }
}

// ---------------------------------------------------------------- choosing a handle

@Composable
fun HandleSetup(onDone: (() -> Unit)? = null, initial: String = "") {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var handle by remember { mutableStateOf(initial) }
    var problem by remember { mutableStateOf<String?>(null) }
    var free by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf(false) }
    val offline = stringResource(R.string.acc_offline)
    LaunchedEffect(handle) {
        free = false
        problem = null
        val clean = handle.trim().removePrefix("@")
        if (clean.length < 3) return@LaunchedEffect
        delay(400)
        try {
            problem = graph.social.handleProblem(clean)
            free = problem == null
        } catch (e: CloudException) {
            problem = e.message
        } catch (_: Exception) {
            problem = offline
        }
    }
    TabPage(title = stringResource(R.string.soc_title), onBack = onDone?.let { { nav.back() } }) {
        item {
            Column(Modifier.padding(horizontal = PageGutter, vertical = 12.dp)) {
                Text(stringResource(R.string.soc_handle_title), style = MaterialTheme.typography.headlineMedium, color = hidara.fg0)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.soc_handle_body), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1)
                Spacer(Modifier.height(18.dp))
                OutlinedTextField(
                    value = handle,
                    onValueChange = { handle = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '.' || c == '_' || c == '@' }.take(21) },
                    label = { Text(stringResource(R.string.soc_handle_label)) },
                    prefix = { Text("@", color = hidara.fg2) },
                    singleLine = true,
                    supportingText = {
                        Text(
                            when {
                                problem != null -> problem!!
                                free -> stringResource(R.string.soc_handle_free, handle.trim().removePrefix("@"))
                                else -> stringResource(R.string.soc_handle_hint)
                            },
                            color = if (problem != null) hidara.danger else if (free) OnlineGreen else hidara.fg2,
                        )
                    },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = hidara.accent, cursorColor = hidara.accent, focusedLabelColor = hidara.accent),
                )
                Spacer(Modifier.height(14.dp))
                SocialButton(
                    stringResource(R.string.soc_handle_save),
                    enabled = free && !working,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        working = true
                        scope.launch {
                            try {
                                graph.social.setHandle(handle)
                                onDone?.invoke()
                            } catch (e: CloudException) {
                                problem = e.message
                            } catch (_: Exception) {
                                problem = offline
                            } finally {
                                working = false
                            }
                        }
                    },
                )
                Spacer(Modifier.height(16.dp))
                Text(stringResource(R.string.soc_privacy_footer), style = MaterialTheme.typography.bodySmall, color = hidara.fg2)
            }
        }
    }
}

// ---------------------------------------------------------------- the friends page

@Composable
private fun FriendsHome() {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val social = graph.social
    val friends by social.friends.collectAsState()
    val presence by social.presence.collectAsState()
    val community by social.community.collectAsState()
    val unread by social.unread.collectAsState(emptyMap())
    val chats by social.privateChats.collectAsState(emptyList())
    val liveState by social.live.state.collectAsState()
    var refreshing by remember { mutableStateOf(false) }
    val offline = stringResource(R.string.acc_offline)

    suspend fun refresh() {
        refreshing = true
        runCatching { social.refreshFriends() }.onFailure { toast.showSnackbar((it as? CloudException)?.message ?: offline) }
        runCatching { social.refreshCommunity() }
        refreshing = false
    }
    LaunchedEffect(Unit) { refresh() }

    fun act(block: suspend () -> Unit) = scope.launch {
        runCatching { block() }.onFailure { toast.showSnackbar((it as? CloudException)?.message ?: offline) }
    }

    val list = friends
    val listening = list?.friends.orEmpty().filter { presence[it.person.id]?.let { p -> p.online && p.playing && p.song != null } == true }
    val names = list?.friends.orEmpty().associateBy { social.dmConv(it.person.id) }

    TabPage(
        title = stringResource(R.string.soc_title),
        onRefresh = { scope.launch { refresh() } },
        refreshing = refreshing,
        actions = {
            Icon(
                painterResource(R.drawable.ph_user_plus), stringResource(R.string.soc_find), tint = hidara.fg0,
                modifier = Modifier.padding(end = 6.dp).size(40.dp).clip(CircleShape).bounceClick { nav.findPeople() }.padding(8.dp),
            )
            Icon(
                painterResource(R.drawable.ph_gear_six_fill), stringResource(R.string.soc_settings), tint = hidara.fg0,
                modifier = Modifier.size(40.dp).clip(CircleShape).bounceClick { nav.socialSettings() }.padding(8.dp),
            )
        },
    ) {
        if (liveState != com.nimaa.hidara.data.social.Live.State.Online) {
            item(key = "connecting") {
                Text(
                    stringResource(R.string.soc_connecting), style = MaterialTheme.typography.labelMedium, color = hidara.fg2,
                    modifier = Modifier.padding(horizontal = PageGutter, vertical = 2.dp),
                )
            }
        }
        val incoming = list?.incoming.orEmpty()
        if (incoming.isNotEmpty()) {
            item(key = "requests") {
                GroupedSection(header = stringResource(R.string.soc_requests)) {
                    incoming.forEachIndexed { i, entry ->
                        PersonRow(entry.person, subtitle = "@" + entry.person.handle, online = false, divider = i < incoming.lastIndex, onClick = { nav.person(entry.person.id) }) {
                            SocialButton(stringResource(R.string.soc_accept), onClick = { act { social.addFriend(entry.person.id) } })
                            HSpace(6.dp)
                            SocialButton(stringResource(R.string.soc_decline), filled = false, onClick = { act { social.removeFriend(entry.person.id) } })
                        }
                    }
                }
                GroupGap()
            }
        }
        if (listening.isNotEmpty()) {
            item(key = "listening") {
                SectionHeader(stringResource(R.string.soc_listening_now), Modifier.padding(bottom = 10.dp))
                LazyRow(contentPadding = PaddingValues(horizontal = PageGutter), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(listening, key = { it.person.id }) { entry -> ListeningCard(entry) }
                }
                GroupGap()
            }
        }
        item(key = "community") {
            CommunityCard(community, unread.filterKeys { it.startsWith("ch:") }.values.sum())
            GroupGap()
        }
        if (chats.isNotEmpty()) {
            item(key = "chats") {
                GroupedSection(header = stringResource(R.string.soc_chats)) {
                    chats.take(8).forEachIndexed { i, c ->
                        val friend = names[c.conv]?.person ?: Person(c.conv.removePrefix("dm:").split(":").firstOrNull { it != graph.cloud.profile.value?.id }.orEmpty(), c.senderName, null, 0, null)
                        val count = unread[c.conv] ?: 0
                        val voiceLabel = stringResource(R.string.soc_voice_message)
                        val line = (if (c.senderId == graph.cloud.profile.value?.id) "You: " else "") + (if (c.kind == "song") "♫ " else "") + c.body.ifBlank { if (c.kind == "voice") voiceLabel else "♫" }
                        PersonRow(friend, subtitle = line, online = presence[friend.id]?.online == true, divider = i < minOf(chats.size, 8) - 1, onClick = { nav.chat(friend.id) }) {
                            if (count > 0) {
                                Text(
                                    count.toString(), style = MaterialTheme.typography.labelSmall, color = Color.White,
                                    modifier = Modifier.clip(CircleShape).background(hidara.accent).padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
                GroupGap()
            }
        }
        item(key = "friends") {
            val all = list?.friends.orEmpty().sortedByDescending { presence[it.person.id]?.online == true }
            if (list == null) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), color = hidara.fg2, strokeWidth = 2.dp)
                }
            } else if (all.isEmpty()) {
                EmptyState(
                    stringResource(R.string.soc_no_friends_title), stringResource(R.string.soc_no_friends_body), Modifier.padding(horizontal = PageGutter, vertical = 12.dp),
                ) { SocialButton(stringResource(R.string.soc_find), onClick = { nav.findPeople() }) }
            } else {
                GroupedSection(header = if (all.size == 1) stringResource(R.string.soc_friends_one) else stringResource(R.string.soc_friends_count, all.size)) {
                    all.forEachIndexed { i, entry ->
                        val p = presence[entry.person.id]
                        PersonRow(
                            entry.person, subtitle = activityLine(p, entry.lastSong?.title, entry.lastActive), online = p?.online == true,
                            divider = i < all.lastIndex, onClick = { nav.person(entry.person.id) },
                        ) {
                            Icon(
                                painterResource(R.drawable.ph_chat_circle_dots), stringResource(R.string.soc_message), tint = hidara.fg1,
                                modifier = Modifier.size(38.dp).clip(CircleShape).bounceClick { nav.chat(entry.person.id) }.padding(8.dp),
                            )
                        }
                    }
                }
            }
            GroupGap()
        }
        val outgoing = list?.outgoing.orEmpty()
        if (outgoing.isNotEmpty()) {
            item(key = "outgoing") {
                GroupedSection(header = stringResource(R.string.soc_sent)) {
                    outgoing.forEachIndexed { i, entry ->
                        PersonRow(entry.person, subtitle = "@" + entry.person.handle, online = false, divider = i < outgoing.lastIndex, onClick = { nav.person(entry.person.id) }) {
                            SocialButton(stringResource(R.string.cancel), filled = false, onClick = { act { social.removeFriend(entry.person.id) } })
                        }
                    }
                }
                GroupGap()
            }
        }
    }
}

/** One person in a list: picture, name, a line under it, and actions at the end. */
@Composable
fun PersonRow(
    person: Person,
    subtitle: String?,
    online: Boolean,
    divider: Boolean,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit = {},
) {
    Column(Modifier.fillMaxWidth().bounceClick(scale = 0.99f, onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 9.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            PersonAvatar(person, 42.dp, online = online)
            HSpace(12.dp)
            Column(Modifier.weight(1f)) {
                NameLine(person, MaterialTheme.typography.bodyLarge)
                subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = if (online) hidara.fg1 else hidara.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            trailing()
        }
        if (divider) androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 68.dp), thickness = 0.5.dp, color = hidara.line)
    }
}

@Composable
private fun ListeningCard(entry: FriendEntry) {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val presence by graph.social.presence.collectAsState()
    val song = presence[entry.person.id]?.song ?: return
    Column(Modifier.width(150.dp).bounceClick(scale = 0.96f) { nav.person(entry.person.id) }) {
        Box {
            Cover(song.thumbnail, Modifier.size(150.dp), RoundedCornerShape(14.dp))
            Box(
                Modifier.align(Alignment.BottomStart).padding(8.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).padding(2.dp),
            ) { PersonAvatar(entry.person, 30.dp, online = true) }
            Icon(
                painterResource(R.drawable.ph_play_fill), null, tint = Color.White,
                modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).size(34.dp).clip(CircleShape).background(hidara.accent)
                    .bounceClick { graph.player.play(listOf(song)) }.padding(9.dp),
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(entry.person.name, style = MaterialTheme.typography.labelLarge, color = hidara.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(song.title, style = MaterialTheme.typography.titleSmall, color = hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(song.artistLine, style = MaterialTheme.typography.bodySmall, color = hidara.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CommunityCard(community: com.nimaa.hidara.data.social.CommunityInfo?, unread: Int) {
    val nav = LocalNav.current
    Box(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp))
            .background(Brush.linearGradient(listOf(hidara.accent.copy(alpha = 0.55f), hidara.bg1, hidara.bg1)))
            .bounceClick(scale = 0.98f) { nav.community() }
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                Icon(painterResource(R.drawable.ph_users_three_fill), null, tint = Color.White, modifier = Modifier.size(28.dp))
            }
            HSpace(14.dp)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.soc_community), style = MaterialTheme.typography.titleMedium, color = hidara.fg0)
                Text(
                    community?.let { stringResource(R.string.soc_community_members, it.members) } ?: stringResource(R.string.soc_teaser_community_body),
                    style = MaterialTheme.typography.bodySmall, color = hidara.fg1,
                )
            }
            if (unread > 0) {
                Text(
                    unread.toString(), style = MaterialTheme.typography.labelSmall, color = Color.White,
                    modifier = Modifier.padding(end = 8.dp).clip(CircleShape).background(hidara.accent).padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            SocialButton(
                stringResource(if (community?.member == true) R.string.soc_community_joined else R.string.soc_community_join),
                onClick = { nav.community() }, filled = community?.member != true,
            )
        }
    }
}

// ---------------------------------------------------------------- finding people

@Composable
fun FindPeopleScreen() {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Person>?>(null) }
    LaunchedEffect(query) {
        val q = query.trim().removePrefix("@")
        if (q.length < 2) {
            results = null
            return@LaunchedEffect
        }
        delay(300)
        results = runCatching { graph.social.search(q) }.getOrDefault(emptyList())
    }
    TabPage(title = stringResource(R.string.soc_find), onBack = { nav.back() }) {
        item {
            OutlinedTextField(
                value = query, onValueChange = { query = it.take(21) },
                placeholder = { Text(stringResource(R.string.soc_find_hint)) },
                leadingIcon = { Icon(painterResource(R.drawable.ph_magnifying_glass), null, tint = hidara.fg2) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = hidara.accent, cursorColor = hidara.accent, unfocusedContainerColor = hidara.bg1, focusedContainerColor = hidara.bg1),
            )
            Spacer(Modifier.height(16.dp))
        }
        val list = results
        if (list != null) {
            item {
                if (list.isEmpty()) {
                    Text(stringResource(R.string.soc_find_none), style = MaterialTheme.typography.bodyMedium, color = hidara.fg2, modifier = Modifier.padding(horizontal = PageGutter))
                } else {
                    GroupedSection {
                        list.forEachIndexed { i, person ->
                            PersonRow(person, subtitle = "@" + person.handle, online = false, divider = i < list.lastIndex, onClick = { nav.person(person.id) })
                        }
                    }
                }
            }
        }
    }
}

/** A row that opens the people page, used where a tab's page links out. */
@Composable
fun FriendsRow(onClick: () -> Unit) {
    GroupRow(stringResource(R.string.soc_find), icon = R.drawable.ph_user_plus_fill, chevron = true, divider = false, onClick = onClick)
}
