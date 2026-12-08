package com.nimaa.hidara.ui.social

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.cloud.CloudException
import com.nimaa.hidara.data.social.Person
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.components.GroupGap
import com.nimaa.hidara.ui.components.GroupRow
import com.nimaa.hidara.ui.components.GroupedSection
import com.nimaa.hidara.ui.components.IosSwitch
import com.nimaa.hidara.ui.components.LocalToast
import com.nimaa.hidara.ui.components.PageGutter
import com.nimaa.hidara.ui.components.TabPage
import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.theme.hidara
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Gold = Color(0xFFFF9F0A)
private val Blue = Color(0xFF0A84FF)
private val Green = Color(0xFF30D158)
private val Purple = Color(0xFFBF5AF2)

/**
 * The hidara community. Members land straight in #general and switch channels from there;
 * [info] is the page about it: join or leave, every channel, and who's in it.
 */
@Composable
fun CommunityScreen(info: Boolean = false) {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val social = graph.social
    val community by social.community.collectAsState()
    if (!info && community?.member == true) {
        ChannelScreen("general")
        return
    }
    val unread by social.unread.collectAsState(emptyMap())
    val offline = stringResource(R.string.acc_offline)
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { social.refreshCommunity() } }

    fun act(block: suspend () -> Unit) = scope.launch {
        runCatching { block() }.onFailure { toast.showSnackbar((it as? CloudException)?.message ?: offline) }
    }

    TabPage(title = stringResource(R.string.soc_community), onBack = { nav.back() }, actions = {}) {
        val c = community
        item(key = "head") {
            Column(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp))
                    .background(Brush.linearGradient(listOf(hidara.accent.copy(alpha = 0.6f), hidara.bg1)))
                    .padding(18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.35f)), contentAlignment = Alignment.Center) {
                        Icon(painterResource(R.drawable.ph_users_three_fill), null, tint = Color.White, modifier = Modifier.size(30.dp))
                    }
                    HSpace(14.dp)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.soc_community), style = MaterialTheme.typography.titleLarge, color = hidara.fg0)
                        c?.let { Text(stringResource(R.string.soc_community_members, it.members), style = MaterialTheme.typography.bodySmall, color = hidara.fg1) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.soc_community_body), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1)
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.soc_community_rules), style = MaterialTheme.typography.bodySmall, color = hidara.fg2)
                if (c != null && !c.member) {
                    Spacer(Modifier.height(14.dp))
                    if (c.banned) Text(stringResource(R.string.soc_community_banned), color = hidara.danger, style = MaterialTheme.typography.bodyMedium)
                    else SocialButton(stringResource(R.string.soc_community_join), onClick = { act { social.joinCommunity() } }, modifier = Modifier.fillMaxWidth())
                }
            }
            GroupGap()
        }
        if (c != null) {
            item(key = "channels") {
                GroupedSection(header = stringResource(R.string.soc_channels)) {
                    c.channels.forEachIndexed { i, ch ->
                        val (icon, color) = channelLook(ch)
                        val count = unread["ch:" + ch.id] ?: 0
                        GroupRow(
                            ch.name, icon = icon, iconColor = color, subtitle = ch.topic.ifBlank { null }, chevron = true, divider = i < c.channels.lastIndex,
                            onClick = { nav.channel(ch.id) },
                            trailing = {
                                if (count > 0 && c.member) Text(
                                    count.toString(), style = MaterialTheme.typography.labelSmall, color = Color.White,
                                    modifier = Modifier.clip(CircleShape).background(hidara.accent).padding(horizontal = 7.dp, vertical = 2.dp),
                                )
                            },
                        )
                    }
                }
                GroupGap()
            }
            if (c.member) {
                item(key = "people") {
                    GroupedSection {
                        GroupRow(stringResource(R.string.soc_members), icon = R.drawable.ph_users_three_fill, iconColor = Blue, value = c.members.toString(), chevron = true, onClick = { nav.members() })
                        GroupRow(stringResource(R.string.soc_community_leave), titleColor = hidara.danger, divider = false, onClick = { leaving = true })
                    }
                    GroupGap()
                }
            }
        }
    }
    if (leaving) ConfirmDialog(stringResource(R.string.soc_community_leave), stringResource(R.string.soc_community_body), stringResource(R.string.soc_community_leave), onDismiss = { leaving = false }) {
        act { social.leaveCommunity() }
    }
}

/** A channel's icon and its colour, the same in the list and in the strip. */
@Composable
internal fun channelLook(ch: com.nimaa.hidara.data.social.Channel): Pair<Int, Color> = when (ch.id) {
    "announcements" -> R.drawable.ph_megaphone_fill to Gold
    "help" -> R.drawable.ph_question_fill to Blue
    "bug-reports" -> R.drawable.ph_bug_fill to hidara.danger
    "feature-requests" -> R.drawable.ph_lightbulb_fill to Gold
    "music" -> R.drawable.ph_music_notes_fill to Purple
    else -> (if (ch.readOnly) R.drawable.ph_megaphone_fill else R.drawable.ph_hash_fill) to Green
}

/** Everyone in the community, searchable, with who's online. */
@Composable
fun MembersScreen() {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val social = graph.social
    var query by remember { mutableStateOf("") }
    var people by remember { mutableStateOf<List<Person>>(emptyList()) }
    var next by remember { mutableStateOf<String?>(null) }
    val online by social.online.collectAsState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(query) {
        delay(if (query.isEmpty()) 0 else 300)
        val (list, after) = runCatching { social.members(query) }.getOrDefault(emptyList<Person>() to null)
        people = list
        next = after
        social.askWhoIsOnline(list.map { it.id })
    }
    TabPage(title = stringResource(R.string.soc_members), onBack = { nav.back() }, actions = {}) {
        item {
            OutlinedTextField(
                value = query, onValueChange = { query = it.take(21) },
                placeholder = { Text(stringResource(R.string.soc_members_search)) },
                leadingIcon = { Icon(painterResource(R.drawable.ph_magnifying_glass), null, tint = hidara.fg2) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = hidara.accent, cursorColor = hidara.accent, unfocusedContainerColor = hidara.bg1, focusedContainerColor = hidara.bg1),
            )
            Spacer(Modifier.height(16.dp))
        }
        item {
            val sorted = people.sortedByDescending { it.id in online }
            GroupedSection {
                sorted.forEachIndexed { i, p ->
                    PersonRow(p, subtitle = "@" + p.handle, online = p.id in online, divider = i < sorted.lastIndex, onClick = { nav.person(p.id) })
                }
            }
            next?.let { after ->
                Text(
                    stringResource(R.string.soc_load_older), style = MaterialTheme.typography.labelLarge, color = hidara.accent,
                    modifier = Modifier.padding(PageGutter).bounceClick(scale = 0.97f) {
                        scope.launch {
                            val (more, n) = runCatching { social.members(query, after) }.getOrDefault(emptyList<Person>() to null)
                            people = people + more
                            next = n
                            social.askWhoIsOnline(people.map { it.id })
                        }
                    },
                )
            }
        }
    }
}

/** Friends and chat settings: handle, who sees what, blocked people, chat backups. */
@Composable
fun SocialSettingsScreen() {
    val context = LocalContext.current
    val graph = context.graph
    val nav = LocalNav.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val social = graph.social
    val profile by graph.cloud.profile.collectAsState()
    val friends by social.friends.collectAsState()
    val offline = stringResource(R.string.acc_offline)
    var editingHandle by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { runCatching { social.refreshFriends() } }

    fun act(block: suspend () -> Unit) = scope.launch {
        runCatching { block() }.onFailure { toast.showSnackbar((it as? CloudException)?.message ?: offline) }
    }
    val saved = stringResource(R.string.soc_backup_saved)
    val names = friends?.friends.orEmpty().associate { social.dmConv(it.person.id) to it.person.name }
    val saveJson = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        act {
            val data = social.exportJson()
            withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.use { it.write(data.toByteArray()) } }
            toast.showSnackbar(saved)
        }
    }
    val saveText = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        act {
            val data = social.exportText(names)
            withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.use { it.write(data.toByteArray()) } }
            toast.showSnackbar(saved)
        }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        act {
            val text = withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() } }.orEmpty()
            val n = social.importJson(text)
            toast.showSnackbar(context.getString(R.string.soc_restored, n))
        }
    }

    val me = profile
    TabPage(title = stringResource(R.string.soc_settings), onBack = { nav.back() }, actions = {}) {
        if (me == null) return@TabPage
        item(key = "you") {
            GroupedSection(footer = stringResource(R.string.soc_privacy_footer)) {
                GroupRow(stringResource(R.string.soc_settings_handle), icon = R.drawable.ph_user_circle_fill, iconColor = Blue, value = me.handle?.let { "@$it" } ?: stringResource(R.string.soc_friends_off), chevron = true, onClick = { editingHandle = true })
                GroupRow(
                    stringResource(R.string.soc_settings_activity), icon = R.drawable.ph_broadcast_fill, iconColor = Green, subtitle = stringResource(R.string.soc_settings_activity_body),
                    trailing = { IosSwitch(me.activityVis == "friends", { on -> act { social.setVisibility(activity = if (on) "friends" else "me") } }) },
                )
                GroupRow(
                    stringResource(R.string.soc_settings_wrapped), icon = R.drawable.ph_sparkle_fill, iconColor = Purple, divider = false,
                    trailing = { IosSwitch(me.wrappedVis == "friends", { on -> act { social.setVisibility(wrapped = if (on) "friends" else "me") } }) },
                )
            }
            GroupGap()
        }
        item(key = "alerts") {
            val alerts by social.alerts.settings.collectAsState()
            // Android 13+ asks before an app may notify; and the person can turn hidara off in system settings
            var allowed by remember { mutableStateOf(androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()) }
            val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
                allowed = androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
            }
            fun systemSettings() = context.startActivity(
                android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            GroupedSection(header = stringResource(R.string.soc_notif_title), footer = stringResource(R.string.soc_notif_note)) {
                if (!allowed) GroupRow(
                    stringResource(R.string.soc_notif_blocked), icon = R.drawable.ph_bell_fill, iconColor = hidara.danger,
                    value = stringResource(R.string.soc_notif_allow), chevron = true,
                    onClick = {
                        if (android.os.Build.VERSION.SDK_INT >= 33) ask.launch(android.Manifest.permission.POST_NOTIFICATIONS) else systemSettings()
                    },
                )
                GroupRow(
                    stringResource(R.string.soc_notif_dms), icon = R.drawable.ph_chat_circle_dots_fill, iconColor = Blue, subtitle = stringResource(R.string.soc_notif_dms_sub),
                    trailing = { IosSwitch(alerts.privateMessages, { on -> social.alerts.update { it.copy(privateMessages = on) } }) },
                )
                GroupRow(
                    stringResource(R.string.soc_notif_mentions), icon = R.drawable.ph_at_fill, iconColor = Gold, subtitle = stringResource(R.string.soc_notif_mentions_sub),
                    trailing = { IosSwitch(alerts.mentions, { on -> social.alerts.update { it.copy(mentions = on) } }) },
                )
                GroupRow(
                    stringResource(R.string.soc_notif_replies), icon = R.drawable.ph_arrow_bend_up_left_fill, iconColor = Green, subtitle = stringResource(R.string.soc_notif_replies_sub),
                    trailing = { IosSwitch(alerts.replies, { on -> social.alerts.update { it.copy(replies = on) } }) },
                )
                GroupRow(
                    stringResource(R.string.soc_notif_everyone), icon = R.drawable.ph_megaphone_fill, iconColor = Purple, subtitle = stringResource(R.string.soc_notif_everyone_sub),
                    trailing = { IosSwitch(alerts.everyone, { on -> social.alerts.update { it.copy(everyone = on) } }) },
                )
                GroupRow(
                    stringResource(R.string.soc_notif_preview), icon = R.drawable.ph_eye_fill, iconColor = Blue, subtitle = stringResource(R.string.soc_notif_preview_sub),
                    trailing = { IosSwitch(alerts.preview, { on -> social.alerts.update { it.copy(preview = on) } }) },
                )
                GroupRow(
                    stringResource(R.string.soc_notif_system), icon = R.drawable.ph_bell_fill, iconColor = Gold, subtitle = stringResource(R.string.soc_notif_system_sub),
                    chevron = true, divider = false, onClick = { systemSettings() },
                )
            }
            GroupGap()
        }
        item(key = "backup") {
            GroupedSection(header = stringResource(R.string.soc_settings_backup), footer = stringResource(R.string.soc_settings_backup_footer)) {
                GroupRow(stringResource(R.string.soc_backup_json), icon = R.drawable.ph_file_arrow_down_fill, iconColor = Blue, subtitle = stringResource(R.string.soc_backup_json_body), onClick = { saveJson.launch("hidara-chats.json") })
                GroupRow(stringResource(R.string.soc_backup_text), icon = R.drawable.ph_file_arrow_down_fill, iconColor = Gold, subtitle = stringResource(R.string.soc_backup_text_body), onClick = { saveText.launch("hidara-chats.txt") })
                GroupRow(stringResource(R.string.soc_restore), icon = R.drawable.ph_file_arrow_up_fill, iconColor = Green, divider = false, onClick = { restore.launch(arrayOf("application/json", "text/plain", "*/*")) })
            }
            GroupGap()
        }
        item(key = "blocked") {
            val blocked = friends?.blocked.orEmpty()
            GroupedSection(header = stringResource(R.string.soc_blocked)) {
                if (blocked.isEmpty()) {
                    GroupRow(stringResource(R.string.soc_blocked_none), titleColor = hidara.fg2, divider = false)
                } else {
                    blocked.forEachIndexed { i, p ->
                        PersonRow(p, subtitle = p.handle?.let { "@$it" }, online = false, divider = i < blocked.lastIndex, onClick = {}) {
                            SocialButton(stringResource(R.string.soc_unblock), filled = false, onClick = { act { social.unblock(p.id) } })
                        }
                    }
                }
            }
            GroupGap()
        }
    }
    if (editingHandle && me != null) {
        HandleDialog(me.handle.orEmpty(), onDismiss = { editingHandle = false })
    }
}

@Composable
private fun HandleDialog(current: String, onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    var handle by remember { mutableStateOf(current) }
    var problem by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    val offline = stringResource(R.string.acc_offline)
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        containerColor = hidara.bg1,
        title = { Text(stringResource(R.string.soc_settings_handle), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column {
                OutlinedTextField(
                    handle, { handle = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '.' || c == '_' }.take(20); problem = null },
                    prefix = { Text("@", color = hidara.fg2) }, singleLine = true,
                    supportingText = { Text(problem ?: stringResource(R.string.soc_handle_hint), color = if (problem != null) hidara.danger else hidara.fg2) },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = hidara.accent, cursorColor = hidara.accent),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = !working && handle.length >= 3 && handle != current, onClick = {
                working = true
                scope.launch {
                    try {
                        graph.social.setHandle(handle)
                        onDismiss()
                    } catch (e: CloudException) {
                        problem = e.message
                    } catch (_: Exception) {
                        problem = offline
                    } finally {
                        working = false
                    }
                }
            }) { Text(stringResource(R.string.acc_save), color = hidara.accent) }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onDismiss) { Text(stringResource(R.string.cancel), color = hidara.fg1) } },
    )
}
