package com.nimaa.hidara.ui.social

import android.text.format.DateUtils
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import com.nimaa.hidara.data.social.Quote
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.social.Channel
import com.nimaa.hidara.data.social.ChatMessage
import com.nimaa.hidara.data.social.Person
import com.nimaa.hidara.data.social.Social
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.components.Cover
import com.nimaa.hidara.ui.components.LocalBottomInset
import com.nimaa.hidara.ui.components.LocalToast
import com.nimaa.hidara.ui.components.PageGutter
import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.theme.hidara
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val DAY_MS = 86_400_000L
private const val KEEP_DAYS = 30

/** A private chat with a friend. */
@Composable
fun DirectChatScreen(friendId: String) {
    val graph = LocalContext.current.graph
    val social = graph.social
    val friends by social.friends.collectAsState()
    val presence by social.presence.collectAsState()
    val typing by social.typing.collectAsState()
    val entry = friends?.friends?.firstOrNull { it.person.id == friendId }
    val person = entry?.person ?: Person(friendId, "", null, 0, null)
    val live = presence[friendId]
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(2_000)
            now = System.currentTimeMillis()
        }
    }
    val isTyping = (typing[friendId] ?: 0) > now - Social.TYPING_MS
    val subtitle = when {
        isTyping -> stringResource(R.string.soc_typing)
        live?.online == true && live.song != null && live.playing -> "♫ " + live.song.title
        live?.online == true -> stringResource(R.string.soc_online)
        entry?.lastActive != null -> stringResource(R.string.soc_active_ago, ago(entry.lastActive))
        else -> null
    }
    ChatView(
        conv = social.dmConv(friendId),
        title = person.name.ifBlank { "@" + (person.handle ?: "") },
        subtitle = subtitle,
        avatar = person,
        online = live?.online == true,
        channel = false,
        readOnly = friends != null && entry == null,
        onTyping = { social.typingTo(friendId) },
        subtitleAccent = isTyping,
    )
}

/** The community's channels: one open, the rest a tap away in the strip under the title. */
@Composable
fun ChannelScreen(channelId: String) {
    val graph = LocalContext.current.graph
    val social = graph.social
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val community by social.community.collectAsState()
    val unread by social.unread.collectAsState(emptyMap())
    val typingMap by social.channelTyping.collectAsState()
    LaunchedEffect(Unit) { if (community == null) runCatching { social.refreshCommunity() } }
    var current by rememberSaveable(channelId) { mutableStateOf(channelId) }
    val strip = rememberLazyListState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    val member = community?.member == true
    val channel = community?.channels?.firstOrNull { it.id == current }
    val typists = typingMap[current].orEmpty().filter { now - it.at < Social.TYPING_MS }
    val typingText = when (typists.size) {
        0 -> null
        1 -> stringResource(R.string.soc_typing_one, typists[0].name)
        2 -> stringResource(R.string.soc_typing_two, typists[0].name, typists[1].name)
        else -> stringResource(R.string.soc_typing_many)
    }
    key(current) {
        ChatView(
            conv = "ch:$current",
            title = "#" + (channel?.name ?: current),
            subtitle = typingText ?: channel?.topic?.ifBlank { null },
            subtitleAccent = typingText != null,
            avatar = null,
            online = false,
            channel = true,
            readOnly = channel?.readOnly == true || community?.member == false,
            readOnlyText = if (community?.member == false) stringResource(R.string.soc_community_join) else stringResource(R.string.soc_readonly),
            onReadOnlyClick = if (community?.member == false) ({ scope.launch { runCatching { social.joinCommunity() } } }) else null,
            hint = if (current == "bug-reports") stringResource(R.string.soc_chat_bug_hint) else null,
            onTyping = if (member && channel?.readOnly != true) ({ social.typingIn(current) }) else null,
            typingNames = typists.map { it.name },
            actions = {
                if (member) HeaderIcon(R.drawable.ph_users_three, stringResource(R.string.soc_members)) { nav.members() }
                HeaderIcon(R.drawable.ph_info, stringResource(R.string.soc_community_info)) { nav.communityInfo() }
            },
            strip = { ChannelStrip(community?.channels.orEmpty(), current, if (member) unread else emptyMap(), strip) { current = it } },
        )
    }
}

@Composable
private fun HeaderIcon(icon: Int, label: String, onClick: () -> Unit) {
    Icon(
        painterResource(icon), label, tint = hidara.fg1,
        modifier = Modifier.size(42.dp).clip(CircleShape).bounceClick(onClick = onClick).padding(10.dp),
    )
}

/** Every channel as a pill; the open one filled, ones with news marked with a dot. */
@Composable
private fun ChannelStrip(channels: List<Channel>, current: String, unread: Map<String, Int>, state: LazyListState, onPick: (String) -> Unit) {
    if (channels.isEmpty()) return
    LaunchedEffect(current, channels.size) {
        val i = channels.indexOfFirst { it.id == current }
        if (i >= 0) state.animateScrollToItem(maxOf(0, i - 1))
    }
    LazyRow(
        state = state,
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
    ) {
        items(channels, key = { it.id }) { ch ->
            val selected = ch.id == current
            val (icon, color) = channelLook(ch)
            val news = !selected && (unread["ch:" + ch.id] ?: 0) > 0
            Row(
                Modifier.clip(RoundedCornerShape(50)).background(if (selected) hidara.accent else hidara.bg1)
                    .bounceClick(scale = 0.96f) { onPick(ch.id) }
                    .padding(start = 11.dp, end = 13.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(painterResource(icon), null, tint = if (selected) Color.White else color, modifier = Modifier.size(15.dp))
                HSpace(6.dp)
                Text(ch.name, style = MaterialTheme.typography.labelLarge, color = if (selected) Color.White else hidara.fg0, maxLines = 1)
                if (news) {
                    HSpace(6.dp)
                    Box(Modifier.size(7.dp).clip(CircleShape).background(hidara.accent))
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatView(
    conv: String,
    title: String,
    subtitle: String?,
    avatar: Person?,
    online: Boolean,
    channel: Boolean,
    readOnly: Boolean,
    readOnlyText: String? = null,
    onReadOnlyClick: (() -> Unit)? = null,
    hint: String? = null,
    onTyping: (() -> Unit)? = null,
    subtitleAccent: Boolean = false,
    actions: @Composable () -> Unit = {},
    strip: (@Composable () -> Unit)? = null,
    /** Who's typing, shown as a bubble at the foot of a channel */
    typingNames: List<String> = emptyList(),
) {
    val graph = LocalContext.current.graph
    val social = graph.social
    val nav = LocalNav.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val profile = graph.cloud.profile.collectAsState().value
    val me = profile?.id
    val myHandle = profile?.handle
    val stream = remember(conv) { social.messages(conv) }
    // This chat is on screen: it doesn't notify, and its notification goes
    DisposableEffect(conv) {
        social.alerts.openConv.value = conv
        social.alerts.clear(conv)
        onDispose { if (social.alerts.openConv.value == conv) social.alerts.openConv.value = null }
    }
    val all by stream.collectAsState(emptyList())
    val friends by social.friends.collectAsState()
    val blocked = friends?.blocked.orEmpty().map { it.id }.toSet()
    val messages = all.filter { it.from.id !in blocked }
    val playing by graph.player.current.collectAsState()
    var text by remember { mutableStateOf("") }
    // Where the cursor is, so picking a mention can put it after the name
    var caret by remember { mutableStateOf(androidx.compose.ui.text.TextRange(0)) }
    var composing by remember { mutableStateOf<androidx.compose.ui.text.TextRange?>(null) }
    var more by remember { mutableStateOf(false) }
    var refused by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(conv) {
        social.rejected.collect { r ->
            if (r.conv != conv) return@collect
            if (text.isBlank()) text = r.body
            refused = r.reason
        }
    }
    LaunchedEffect(refused) {
        if (refused != null) {
            delay(6_000)
            refused = null
        }
    }
    var notice by remember { mutableStateOf(!social.chatNoticeSeen) }
    var reporting by remember { mutableStateOf<ChatMessage?>(null) }
    var replying by remember { mutableStateOf<Quote?>(null) }
    // A message of this person's being changed in the box, while its few minutes last
    var editing by remember { mutableStateOf<ChatMessage?>(null) }
    val canEdit by social.canEdit.collectAsState()
    val tooLate = stringResource(R.string.soc_edit_too_late)
    var editLeft by remember { mutableLongStateOf(0L) }
    LaunchedEffect(editing?.id) {
        val m = editing ?: return@LaunchedEffect
        while (true) {
            editLeft = m.at + Social.EDIT_MS - System.currentTimeMillis()
            if (editLeft <= 0) {
                // Time's up: the box goes back to a new message, and says why
                editing = null
                text = ""
                refused = tooLate
                break
            }
            delay(1_000)
        }
    }
    fun stopEditing() {
        editing = null
        text = ""
    }
    var flash by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(flash) {
        if (flash != null) {
            delay(1_400)
            flash = null
        }
    }
    val listState = rememberLazyListState()
    val nothingPlaying = stringResource(R.string.soc_nothing_playing)

    // Voice messages: tap the mic, talk (up to a minute), send or delete
    val context = LocalContext.current
    val recorder = remember { VoiceRecorder(context) }
    var recording by remember { mutableStateOf(false) }
    var recElapsed by remember { mutableLongStateOf(0L) }
    DisposableEffect(Unit) { onDispose { recorder.cancel() } }
    val micNeeded = stringResource(R.string.soc_mic_needed)
    val askNotify = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && !social.alerts.askedPermission &&
            !androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
        ) {
            social.alerts.askedPermission = true
            askNotify.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    fun sendRecording() {
        recording = false
        val (file, ms) = recorder.finish() ?: return
        val quote = replying
        replying = null
        scope.launch { social.sendVoice(conv, file, ms, quote) }
    }
    LaunchedEffect(recording) {
        while (recording) {
            recElapsed = recorder.elapsed
            if (recElapsed >= VOICE_MAX_MS) sendRecording()
            delay(200)
        }
    }
    val askMic = rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) recording = recorder.start() else scope.launch { toast.showSnackbar(micNeeded) }
    }
    fun startRecording() {
        VoicePlayback.stop()
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) recording = recorder.start() else askMic.launch(android.Manifest.permission.RECORD_AUDIO)
    }

    // "@" in a channel: members to mention (and "@everyone" for those allowed it)
    val mentionQuery = if (channel && !readOnly) mentionQuery(text) else null
    var suggestions by remember { mutableStateOf<List<Person>>(emptyList()) }
    LaunchedEffect(mentionQuery) {
        if (mentionQuery == null) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(150)
        suggestions = runCatching { social.members(mentionQuery).first }.getOrDefault(emptyList()).filter { it.id != me && it.handle != null }
    }
    var lastTyping by remember { mutableLongStateOf(0L) }

    LaunchedEffect(conv) {
        more = runCatching { social.loadLatest(conv) }.getOrDefault(false)
    }
    LaunchedEffect(messages.size) { social.markRead(conv) }

    // What the list shows, newest first (the list grows up from the composer)
    val rows = remember(messages, typingNames, more) {
        buildList {
            if (typingNames.isNotEmpty()) add(Row.Typing(typingNames))
            val reversed = messages.asReversed()
            if (reversed.isEmpty()) add(Row.Empty)
            reversed.forEachIndexed { i, m ->
                val older = reversed.getOrNull(i + 1)
                val grouped = older != null && older.from.id == m.from.id && m.at - older.at < 5 * 60_000 && sameDay(older.at, m.at)
                add(Row.Msg(m, grouped))
                if (older == null || !sameDay(older.at, m.at)) add(Row.Day(m.id, m.at))
            }
            if (reversed.isNotEmpty() && more) add(Row.Older)
        }
    }

    // Something new at the foot (a message, someone typing): the list keeps its place by key, so
    // it would land out of sight; follow it down when the person was already at the foot
    // Like WhatsApp: someone reading further up stays where they are and a down arrow counts what's
    // new; someone at the foot follows along; your own message always takes you down
    val newestKey = rows.firstOrNull { it is Row.Msg }?.key
    // The typing bubble at the foot: shown to those already there, without moving anyone else
    LaunchedEffect(typingNames.isNotEmpty()) {
        if (typingNames.isNotEmpty() && listState.firstVisibleItemIndex <= 1 && listState.firstVisibleItemScrollOffset < 80) listState.animateScrollToItem(0)
    }
    var seenNewest by remember { mutableStateOf<String?>(null) }
    var unseen by remember { mutableIntStateOf(0) }
    val atFoot by remember { derivedStateOf { listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset < 80 } }
    LaunchedEffect(atFoot) { if (atFoot) unseen = 0 }
    LaunchedEffect(newestKey) {
        val before = seenNewest
        seenNewest = newestKey
        if (before == null) return@LaunchedEffect listState.scrollToItem(0)
        // How many rows came in under the one that was newest; the list keeps that one where it was
        val added = rows.indexOfFirst { it.key == before }.takeIf { it >= 0 } ?: return@LaunchedEffect
        if (added == 0) return@LaunchedEffect
        val fresh = rows.take(added).filterIsInstance<Row.Msg>()
        val wasAtFoot = listState.firstVisibleItemIndex <= added && listState.firstVisibleItemScrollOffset < 80
        when {
            fresh.any { it.m.from.id == me } -> listState.animateScrollToItem(0)
            wasAtFoot -> listState.animateScrollToItem(0)
            else -> unseen += fresh.size
        }
    }

    val imeBottom = WindowInsets.ime.asPaddingValues().calculateBottomPadding()
    val barBottom = LocalBottomInset.current
    val bottom = if (imeBottom > barBottom) imeBottom else barBottom

    Column(Modifier.fillMaxSize().background(hidara.bg0)) {
        // Top bar: back, who, and what they're up to
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars).padding(start = 4.dp, end = 12.dp, top = 6.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ph_caret_left), stringResource(R.string.back), tint = hidara.fg0,
                modifier = Modifier.size(44.dp).clip(CircleShape).bounceClick { nav.back() }.padding(10.dp),
            )
            if (avatar != null) {
                PersonAvatar(avatar, 38.dp, online = online, modifier = Modifier.bounceClick(scale = 0.95f) { nav.person(avatar.id) })
                HSpace(10.dp)
            }
            Column(Modifier.weight(1f).then(if (avatar != null) Modifier.bounceClick(scale = 0.99f) { nav.person(avatar.id) } else Modifier)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
                subtitle?.let {
                    Text(
                        it, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = when {
                            subtitleAccent -> hidara.accent
                            online -> OnlineGreen
                            else -> hidara.fg2
                        },
                    )
                }
            }
            actions()
        }
        strip?.invoke()
        Text(
            stringResource(R.string.soc_chat_banner), style = MaterialTheme.typography.labelSmall, color = hidara.fg2,
            modifier = Modifier.fillMaxWidth().background(hidara.bg1).padding(horizontal = PageGutter, vertical = 6.dp),
        )
        Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(
            state = listState,
            reverseLayout = true,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        ) {
            items(rows, key = { it.key }) { row ->
                when (row) {
                    is Row.Typing -> TypingBubble(row.names)
                    is Row.Empty -> Text(
                        stringResource(if (channel) R.string.soc_empty_channel else R.string.soc_empty_chat),
                        style = MaterialTheme.typography.bodyMedium, color = hidara.fg2,
                        modifier = Modifier.fillMaxWidth().padding(32.dp),
                    )
                    is Row.Day -> DayLabel(row.at)
                    is Row.Older -> Text(
                        stringResource(R.string.soc_load_older), style = MaterialTheme.typography.labelLarge, color = hidara.accent,
                        modifier = Modifier.fillMaxWidth().padding(12.dp).bounceClick(scale = 0.97f) {
                            scope.launch { more = runCatching { social.loadOlder(conv) }.getOrDefault(false) }
                        },
                    )
                    is Row.Msg -> {
                        val m = row.m
                        Bubble(
                            m, mine = m.from.id == me, showName = channel && !row.grouped && m.from.id != me, grouped = row.grouped,
                            me = me,
                            flashing = flash == m.id,
                            canReply = !readOnly && !m.pending && !m.failed && !m.id.startsWith(Social.LOCAL),
                            onReply = {
                                if (editing != null) stopEditing()
                                replying = Quote.of(m)
                            },
                            onQuote = { id ->
                                val at = rows.indexOfFirst { it is Row.Msg && it.m.id == id }
                                if (at >= 0) {
                                    flash = id
                                    scope.launch { listState.animateScrollToItem(at, -200) }
                                }
                            },
                            onReport = { reporting = m },
                            canReact = !m.pending && !m.failed && !m.id.startsWith(Social.LOCAL),
                            myHandle = myHandle,
                            onReact = { e -> scope.launch { social.react(m, e) } },
                            canEdit = canEdit && !readOnly,
                            onEdit = {
                                replying = null
                                editing = m
                                text = m.body
                                caret = androidx.compose.ui.text.TextRange(m.body.length)
                                composing = null
                            },
                        )
                    }
                }
            }
        }
            // Down to the newest, with how many came in while reading further up
            androidx.compose.animation.AnimatedVisibility(
                visible = !atFoot && rows.isNotEmpty(),
                enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.scaleIn(initialScale = 0.7f),
                exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.scaleOut(targetScale = 0.7f),
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 12.dp),
            ) { JumpDown(unseen) { scope.launch { listState.animateScrollToItem(0); unseen = 0 } } }
        }
        // Composer: kept above the keyboard, and above the player bar when the keyboard is down
        Column(Modifier.fillMaxWidth().background(hidara.bg0).padding(bottom = bottom)) {
            refused?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = hidara.danger, modifier = Modifier.padding(horizontal = PageGutter, vertical = 4.dp)) }
            hint?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = hidara.fg2, modifier = Modifier.padding(horizontal = PageGutter, vertical = 4.dp)) }
            if (mentionQuery != null) MentionSuggestions(
                suggestions, everyone = social.canMentionEveryone && ("everyone".startsWith(mentionQuery) || "all".startsWith(mentionQuery)),
            ) { handle ->
                text = completeMention(text, handle)
                caret = androidx.compose.ui.text.TextRange(text.length)
                composing = null
            }
            val quoting = replying
            if (quoting != null && !readOnly) ReplyBar(quoting, mine = quoting.fromId == me) { replying = null }
            editing?.let { m -> if (!readOnly) EditBar(m.body, editLeft) { stopEditing() } }
            if (readOnly) {
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).clip(RoundedCornerShape(22.dp)).background(hidara.bg1)
                        .then(if (onReadOnlyClick != null) Modifier.bounceClick(scale = 0.98f, onClick = onReadOnlyClick) else Modifier)
                        .padding(14.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(readOnlyText ?: stringResource(R.string.soc_readonly), style = MaterialTheme.typography.labelLarge, color = if (onReadOnlyClick != null) hidara.accent else hidara.fg2) }
            } else if (recording && editing == null) {
                RecordingBar(recElapsed, onCancel = { recording = false; recorder.cancel() }, onSend = { sendRecording() })
            } else {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.Bottom) {
                    if (editing == null) Icon(
                        painterResource(R.drawable.ph_music_notes_fill), stringResource(R.string.soc_share_song), tint = hidara.fg1,
                        modifier = Modifier.size(46.dp).clip(CircleShape).bounceClick {
                            val song = playing?.takeIf { !it.isLocalFile }
                            // One song a minute, in any chat (the server holds everyone to it too)
                            val wait = ((SongGap.sentAt + SongGap.GAP_MS - System.currentTimeMillis()) / 1000).toInt()
                            if (song == null) scope.launch { toast.showSnackbar(nothingPlaying) }
                            else if (wait > 0) scope.launch { toast.showSnackbar(context.getString(R.string.soc_song_wait, wait)) }
                            else {
                                SongGap.sentAt = System.currentTimeMillis()
                                val quote = replying
                                replying = null
                                scope.launch { social.send(conv, text, song, quote); text = "" }
                            }
                        }.padding(11.dp),
                    )
                    TextField(
                        value = androidx.compose.ui.text.input.TextFieldValue(text, caret, composing?.takeIf { it.max <= text.length }),
                        onValueChange = { v ->
                            val it = v.text
                            text = it.take(1000)
                            caret = v.selection
                            composing = v.composition
                            val t = System.currentTimeMillis()
                            if (onTyping != null && it.isNotBlank() && t - lastTyping > 4_000) {
                                lastTyping = t
                                onTyping()
                            }
                        },
                        placeholder = { Text(if (channel) stringResource(R.string.soc_chat_hint_channel, title.removePrefix("#")) else stringResource(R.string.soc_chat_hint)) },
                        maxLines = 5,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                        shape = RoundedCornerShape(22.dp),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = hidara.bg1, unfocusedContainerColor = hidara.bg1, focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent, cursorColor = hidara.accent,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    val canSend = text.isNotBlank()
                    val edited = editing
                    if (edited != null) Icon(
                        painterResource(R.drawable.ph_check), stringResource(R.string.soc_edit_save), tint = if (canSend) Color.White else hidara.fg3,
                        modifier = Modifier.padding(start = 6.dp).size(46.dp).clip(CircleShape).background(if (canSend) hidara.accent else hidara.bg1)
                            .bounceClick(enabled = canSend) {
                                refused = null
                                when {
                                    // Past the three minutes: not sent, and the box says so
                                    !edited.editableBy(me) -> refused = tooLate
                                    text.trim() == edited.body || social.edit(edited, text) -> stopEditing()
                                    else -> scope.launch { toast.showSnackbar(context.getString(R.string.soc_not_connected)) }
                                }
                            }.padding(12.dp),
                    ) else if (!canSend) MicButton { startRecording() } else Icon(
                        painterResource(R.drawable.ph_paper_plane_right_fill), stringResource(R.string.soc_report_send), tint = if (canSend) Color.White else hidara.fg3,
                        modifier = Modifier.padding(start = 6.dp).size(46.dp).clip(CircleShape).background(if (canSend) hidara.accent else hidara.bg1)
                            .bounceClick(enabled = canSend) {
                                val body = text
                                val quote = replying
                                text = ""
                                refused = null
                                replying = null
                                scope.launch { social.send(conv, body, replyTo = quote) }
                            }.padding(12.dp),
                    )
                }
            }
        }
    }

    if (notice) {
        AlertDialog(
            onDismissRequest = {},
            containerColor = hidara.bg1,
            title = { Text(stringResource(R.string.soc_chat_notice_title), style = MaterialTheme.typography.headlineSmall) },
            text = { Text(stringResource(R.string.soc_chat_notice_body), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1) },
            confirmButton = {
                TextButton(onClick = {
                    social.chatNoticeSeen = true
                    notice = false
                }) { Text(stringResource(R.string.soc_chat_notice_ok), color = hidara.accent) }
            },
        )
    }
    reporting?.let { m -> ReportDialog(m.from, m.id) { reporting = null } }
}

/** One line of the chat list. */
private sealed class Row(val key: String) {
    class Typing(val names: List<String>) : Row("typing")
    data object Empty : Row("empty")
    class Msg(val m: ChatMessage, val grouped: Boolean) : Row(m.id)
    class Day(id: String, val at: Long) : Row("day-$id")
    data object Older : Row("older")
}

private val SWIPE_REPLY = 64.dp

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    m: ChatMessage,
    mine: Boolean,
    showName: Boolean,
    grouped: Boolean,
    me: String?,
    flashing: Boolean,
    canReply: Boolean,
    onReply: () -> Unit,
    onQuote: (String) -> Unit,
    onReport: () -> Unit,
    canReact: Boolean = false,
    myHandle: String? = null,
    onReact: (String) -> Unit = {},
    /** The server takes edits; whether this one still can be is checked as the menu opens. */
    canEdit: Boolean = false,
    onEdit: () -> Unit = {},
) {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }
    val copied = stringResource(R.string.soc_copied)
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val limit = with(density) { SWIPE_REPLY.toPx() }
    // Swipe right to reply, like the other chat apps: the bubble follows the finger, a reply arrow shows
    val drag = remember { Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    val highlight by animateColorAsState(if (flashing) hidara.accent.copy(alpha = 0.18f) else Color.Transparent, tween(400), label = "flash")
    Box(
        Modifier.fillMaxWidth().background(highlight, RoundedCornerShape(14.dp)).then(
            if (!canReply) Modifier else Modifier.pointerInput(m.id) {
                // Read before the list and the bubble's own tap do (the first pass), so a sideways swipe wins on
                // every phone: some (a Samsung A07 on Android 17) let the list or the long press take it first
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    var moved = Offset.Zero
                    var swiping = false
                    try {
                        while (true) {
                            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val delta = change.positionChange()
                            if (!swiping) {
                                if (change.isConsumed) break
                                moved += delta
                                // Mostly up or down: a scroll, leave it to the list
                                if (abs(moved.y) > slop && abs(moved.y) >= abs(moved.x)) break
                                if (moved.x > slop * 0.8f && moved.x > abs(moved.y) * 1.2f) swiping = true else continue
                            }
                            change.consume()
                            val next = (drag.value + delta.x * (if (drag.value > limit) 0.35f else 1f)).coerceIn(0f, limit * 1.5f)
                            scope.launch { drag.snapTo(next) }
                            val ready = next >= limit
                            if (ready && !armed) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            armed = ready
                        }
                        if (swiping && armed) onReply()
                    } finally {
                        armed = false
                        if (swiping) scope.launch { drag.animateTo(0f, spring(dampingRatio = 0.7f, stiffness = 500f)) }
                    }
                }
            },
        ),
    ) {
    if (drag.value > 4f) {
        Icon(
            painterResource(R.drawable.ph_arrow_bend_up_left), stringResource(R.string.soc_reply), tint = hidara.fg1,
            modifier = Modifier.align(Alignment.CenterStart).padding(start = 8.dp).size(28.dp)
                .graphicsLayer { alpha = (drag.value / limit).coerceIn(0f, 1f); val k = 0.6f + 0.4f * (drag.value / limit).coerceIn(0f, 1f); scaleX = k; scaleY = k }
                .clip(CircleShape).background(hidara.bg2).padding(5.dp),
        )
    }
    Row(
        Modifier.fillMaxWidth().offset { IntOffset(drag.value.roundToInt(), 0) }.padding(top = if (grouped) 2.dp else 8.dp),
        horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Bottom,
    ) {
        if (!mine) {
            if (!grouped) PersonAvatar(m.from, 30.dp, modifier = Modifier.bounceClick(scale = 0.95f) { if (!m.from.isHidara) nav.person(m.from.id) })
            else Spacer(Modifier.size(30.dp))
            HSpace(8.dp)
        }
        Column(horizontalAlignment = if (mine) Alignment.End else Alignment.Start, modifier = Modifier.widthIn(max = 290.dp)) {
            if (showName) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(start = 4.dp, bottom = 2.dp)) {
                    Text(m.from.name, style = MaterialTheme.typography.labelMedium, color = hidara.fg1)
                    BadgeChip(m.from.badge)
                }
            }
            Box {
                Column(
                    Modifier.clip(RoundedCornerShape(18.dp))
                        .background(
                            when {
                                mine -> hidara.accent
                                // Mentions this person (or everyone): a warmer bubble, as WhatsApp does
                                me != null && (me in m.mentionIds || m.mentionAll) -> androidx.compose.ui.graphics.lerp(hidara.bg1, hidara.accent, 0.22f)
                                else -> hidara.bg1
                            },
                        )
                        .combinedClickable(
                            onClick = {
                                if (m.failed) scope.launch { graph.social.retry(m) }
                                else m.song?.let { graph.player.play(listOf(it)) }
                            },
                            onLongClick = { menu = true },
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    m.reply?.let { q -> QuoteBlock(q, inMine = mine, me = me) { onQuote(q.id) } }
                    m.song?.let { song ->
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = if (m.body.isNotEmpty()) 6.dp else 0.dp)) {
                            Cover(song.thumbnail, Modifier.size(48.dp), RoundedCornerShape(8.dp))
                            HSpace(10.dp)
                            Column(Modifier.widthIn(max = 180.dp)) {
                                Text(song.title, style = MaterialTheme.typography.titleSmall, color = if (mine) Color.White else hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(song.artistLine, style = MaterialTheme.typography.bodySmall, color = if (mine) Color.White.copy(alpha = 0.8f) else hidara.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            HSpace(8.dp)
                            Icon(painterResource(R.drawable.ph_play_fill), null, tint = if (mine) Color.White else hidara.accent, modifier = Modifier.size(20.dp))
                        }
                    }
                    if (m.kind !in KNOWN_KINDS) NeedsNewerVersion(mine)
                    m.voice?.let { VoiceBubble(it, m.id, mine) }
                    m.attach?.let { AttachView(it, mine) }
                    if (m.body.isNotEmpty()) MentionText(m.body, mine, myHandle, links = m.from.isHidara)
                    m.meta?.let { meta ->
                        val info = runCatching { org.json.JSONObject(meta) }.getOrNull()
                        if (info != null) Text(
                            listOf("app", "version", "os", "device").mapNotNull { info.optString(it).ifBlank { null } }.joinToString(", "),
                            style = MaterialTheme.typography.labelSmall, color = if (mine) Color.White.copy(alpha = 0.75f) else hidara.fg2,
                        )
                    }
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = hidara.bg2) {
                    if (canReact) ReactionPicker(current = me?.let { m.reactions[it] }) {
                        menu = false
                        onReact(it)
                    }
                    if (canReply) DropdownMenuItem(text = { Text(stringResource(R.string.soc_reply)) }, onClick = {
                        menu = false
                        onReply()
                    })
                    if (m.body.isNotEmpty()) DropdownMenuItem(text = { Text(stringResource(R.string.soc_copy)) }, onClick = {
                        menu = false
                        clipboard.setText(AnnotatedString(m.body))
                        scope.launch { toast.showSnackbar(copied) }
                    })
                    // Only for the first three minutes after sending; after that the option is gone
                    if (canEdit && m.editableBy(me)) DropdownMenuItem(text = { Text(stringResource(R.string.soc_edit)) }, onClick = {
                        menu = false
                        if (m.editableBy(me)) onEdit()
                    })
                    if (mine && !m.failed && !m.pending) DropdownMenuItem(text = { Text(stringResource(R.string.soc_unsend)) }, onClick = {
                        menu = false
                        graph.social.unsend(m)
                    })
                    if (m.failed) DropdownMenuItem(text = { Text(stringResource(R.string.soc_discard)) }, onClick = {
                        menu = false
                        scope.launch { graph.social.discard(m) }
                    })
                    if (!mine && !m.from.isHidara) DropdownMenuItem(text = { Text(stringResource(R.string.soc_report), color = hidara.danger) }, onClick = {
                        menu = false
                        onReport()
                    })
                }
            }
            ReactionChips(m.reactions, me, mine) { if (canReact) onReact(it) }
            // When it was sent, and how long the server keeps it
            val age = System.currentTimeMillis() - m.at
            val line = when {
                m.pending -> stringResource(R.string.soc_sending)
                m.failed -> m.error ?: stringResource(R.string.soc_failed_retry)
                age >= KEEP_DAYS * DAY_MS -> DateUtils.formatDateTime(LocalContext.current, m.at, DateUtils.FORMAT_SHOW_TIME) + " · " + stringResource(R.string.soc_on_phone_only)
                age >= (KEEP_DAYS - 7) * DAY_MS -> {
                    val left = (KEEP_DAYS - (age / DAY_MS)).toInt()
                    DateUtils.formatDateTime(LocalContext.current, m.at, DateUtils.FORMAT_SHOW_TIME) + " · " +
                        if (left <= 0) stringResource(R.string.soc_deletes_today) else stringResource(R.string.soc_deletes_in, left)
                }
                grouped -> null
                else -> DateUtils.formatDateTime(LocalContext.current, m.at, DateUtils.FORMAT_SHOW_TIME)
            }.let { base ->
                // Changed after sending: said quietly beside the time, as other chat apps do
                if (m.editedAt == null || m.pending || m.failed) base
                else if (base == null) stringResource(R.string.soc_edited)
                else base + " · " + stringResource(R.string.soc_edited)
            }
            line?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = if (m.failed) hidara.danger else hidara.fg3, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
            }
        }
    }
    }
}

@Composable
private fun DayLabel(at: Long) {
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    val text = when (day) {
        today -> stringResource(R.string.soc_today)
        today.minusDays(1) -> stringResource(R.string.soc_yesterday)
        else -> DateUtils.formatDateTime(LocalContext.current, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = hidara.fg2, modifier = Modifier.clip(CircleShape).background(hidara.bg1).padding(horizontal = 10.dp, vertical = 3.dp))
    }
}

private fun sameDay(a: Long, b: Long): Boolean {
    val zone = ZoneId.systemDefault()
    return Instant.ofEpochMilli(a).atZone(zone).toLocalDate() == Instant.ofEpochMilli(b).atZone(zone).toLocalDate()
}

/** The message a reply answers, inside the reply's bubble; tap to jump to it. */
@Composable
private fun QuoteBlock(q: Quote, inMine: Boolean, me: String?, onClick: () -> Unit) {
    val name = if (q.fromId == me) stringResource(R.string.soc_you) else q.fromName
    Row(
        Modifier.padding(bottom = 6.dp).widthIn(min = 120.dp).height(IntrinsicSize.Min).clip(RoundedCornerShape(10.dp))
            .background(if (inMine) Color.Black.copy(alpha = 0.18f) else hidara.bg2)
            .bounceClick(scale = 0.98f, onClick = onClick),
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(if (inMine) Color.White else hidara.accent))
        Column(Modifier.padding(horizontal = 9.dp, vertical = 6.dp)) {
            Text(name, style = MaterialTheme.typography.labelMedium, color = if (inMine) Color.White else hidara.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(q.body.ifBlank { "\u2026" }, style = MaterialTheme.typography.bodySmall, color = if (inMine) Color.White.copy(alpha = 0.85f) else hidara.fg1, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Over the box while replying: who and what, and a way out. */
@Composable
private fun ReplyBar(q: Quote, mine: Boolean, onCancel: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 6.dp).height(IntrinsicSize.Min).clip(RoundedCornerShape(12.dp)).background(hidara.bg1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(hidara.accent))
        Icon(painterResource(R.drawable.ph_arrow_bend_up_left), null, tint = hidara.accent, modifier = Modifier.padding(start = 10.dp).size(18.dp))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                if (mine) stringResource(R.string.soc_replying_to_you) else stringResource(R.string.soc_replying_to, q.fromName),
                style = MaterialTheme.typography.labelMedium, color = hidara.accent, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(q.body, style = MaterialTheme.typography.bodySmall, color = hidara.fg1, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(
            painterResource(R.drawable.ph_x), stringResource(R.string.soc_reply_cancel), tint = hidara.fg2,
            modifier = Modifier.size(40.dp).clip(CircleShape).bounceClick(onClick = onCancel).padding(11.dp),
        )
    }
}

/** Over the box while changing a sent message: what it said, the time left to change it, and a way out. */
@Composable
private fun EditBar(original: String, leftMs: Long, onCancel: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 6.dp).height(IntrinsicSize.Min).clip(RoundedCornerShape(12.dp)).background(hidara.bg1),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(3.dp).fillMaxHeight().background(hidara.accent))
        Icon(painterResource(R.drawable.ph_pencil_simple), null, tint = hidara.accent, modifier = Modifier.padding(start = 10.dp).size(18.dp))
        Column(Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp)) {
            val secs = (leftMs.coerceAtLeast(0) + 999) / 1000
            Text(
                stringResource(R.string.soc_editing, secs / 60, secs % 60),
                style = MaterialTheme.typography.labelMedium, color = hidara.accent, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(original, style = MaterialTheme.typography.bodySmall, color = hidara.fg1, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(
            painterResource(R.drawable.ph_x), stringResource(R.string.soc_edit_cancel), tint = hidara.fg2,
            modifier = Modifier.size(40.dp).clip(CircleShape).bounceClick(onClick = onCancel).padding(11.dp),
        )
    }
}

/** "Maya is typing", as a bubble at the foot of a channel, its dots rising one after another. */
@Composable
private fun TypingBubble(names: List<String>) {
    val pulse = rememberInfiniteTransition(label = "typing")
    val phase by pulse.animateFloat(0f, 3f, infiniteRepeatable(tween(1_200, easing = LinearEasing)), label = "dots")
    val line = when (names.size) {
        1 -> stringResource(R.string.soc_typing_one, names[0])
        2 -> stringResource(R.string.soc_typing_two, names[0], names[1])
        else -> stringResource(R.string.soc_typing_many)
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.clip(RoundedCornerShape(18.dp)).background(hidara.bg1).padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            repeat(3) { i ->
                val t = ((phase - i * 0.35f) % 3f + 3f) % 3f
                val lift = if (t < 1f) kotlin.math.sin(t * Math.PI).toFloat() else 0f
                Box(Modifier.size(7.dp).graphicsLayer { translationY = -lift * 5.dp.toPx(); alpha = 0.45f + 0.55f * lift }.clip(CircleShape).background(hidara.fg1))
            }
        }
        HSpace(10.dp)
        Text(line, style = MaterialTheme.typography.labelMedium, color = hidara.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** When this phone last shared a song in a chat: one a minute, in any chat. */
internal object SongGap {
    const val GAP_MS = 60_000L
    var sentAt = 0L
}
