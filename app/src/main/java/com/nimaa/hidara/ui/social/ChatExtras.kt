package com.nimaa.hidara.ui.social

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.social.Person
import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.theme.hidara
import com.nimaa.hidara.graph
import kotlinx.coroutines.launch

/** The reactions on offer, as on WhatsApp. */
val REACTIONS = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

private val MENTION_WORD = Regex("""(^|[^\w@.])(@[a-z0-9][a-z0-9._]{1,18}[a-z0-9])(?!\w)""")

/** A message's words with each @mention stood out; one naming this person stands out most. */
@Composable
fun MentionText(body: String, mine: Boolean, myHandle: String?, links: Boolean = false) {
    val base = if (mine) Color.White else hidara.fg0
    val accent = if (mine) Color.White else hidara.accent
    val mentionBg = hidara.accent.copy(alpha = 0.16f)
    val text = buildAnnotatedString {
        // Mentions, and in posts from hidara (the only ones that may hold them) web links, in order
        val marks = MENTION_WORD.findAll(body).map { it.groups[2]!!.range to false } +
            (if (links) LINK.findAll(body).map { it.range to true } else emptySequence())
        var at = 0
        for ((range, isLink) in marks.sortedBy { it.first.first }) {
            if (range.first < at) continue
            append(body.substring(at, range.first))
            val word = body.substring(range)
            if (isLink) {
                withLink(LinkAnnotation.Url(word, TextLinkStyles(SpanStyle(color = accent, textDecoration = TextDecoration.Underline)))) { append(word) }
            } else {
                val me = word.removePrefix("@") == myHandle || word == "@everyone" || word == "@all"
                withStyle(SpanStyle(color = accent, fontWeight = if (me) FontWeight.Bold else FontWeight.SemiBold, background = if (me && !mine) mentionBg else Color.Unspecified)) {
                    append(word)
                }
            }
            at = range.last + 1
        }
        append(body.substring(at))
    }
    Text(text, style = MaterialTheme.typography.bodyLarge, color = base)
}

private val LINK = Regex("""https?://[^\s<>"']+[^\s<>"'.,!?)]""")

/** A post's photos (a grid, tap one to see it whole) and its link card. */
@Composable
fun AttachView(attach: com.nimaa.hidara.data.social.Attach, mine: Boolean) {
    var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    Column(Modifier.padding(bottom = 6.dp).widthIn(max = 260.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val pics = attach.images
        if (pics.size == 1) {
            val p = pics[0]
            val ratio = if (p.w > 0 && p.h > 0) (p.w.toFloat() / p.h).coerceIn(0.6f, 1.9f) else 1f
            coil3.compose.AsyncImage(
                model = p.url, contentDescription = stringResource(R.string.soc_photo), contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(12.dp)).background(hidara.bg2).bounceClick(scale = 0.98f) { open = p.url },
            )
        } else if (pics.isNotEmpty()) {
            for (row in pics.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (p in row) coil3.compose.AsyncImage(
                    model = p.url, contentDescription = stringResource(R.string.soc_photo), contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp)).background(hidara.bg2).bounceClick(scale = 0.98f) { open = p.url },
                )
                if (row.size == 1) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
            }
        }
        attach.link?.let { l ->
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(if (mine) Color.Black.copy(alpha = 0.18f) else hidara.bg2)
                    .bounceClick(scale = 0.98f) { runCatching { uri.openUri(l.url) } },
            ) {
                l.image?.let { img ->
                    coil3.compose.AsyncImage(
                        model = img, contentDescription = null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().aspectRatio(1.91f).background(hidara.bg3),
                    )
                }
                Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                    if (l.site.isNotEmpty()) Text(l.site, style = MaterialTheme.typography.labelSmall, color = if (mine) Color.White.copy(alpha = 0.8f) else hidara.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(l.title.ifEmpty { l.url }, style = MaterialTheme.typography.titleSmall, color = if (mine) Color.White else hidara.fg0, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (l.desc.isNotEmpty()) Text(l.desc, style = MaterialTheme.typography.bodySmall, color = if (mine) Color.White.copy(alpha = 0.85f) else hidara.fg1, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
    open?.let { url ->
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { open = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
        ) {
            androidx.compose.foundation.layout.Box(
                Modifier.fillMaxSize().background(Color.Black).bounceClick(scale = 1f) { open = null },
                contentAlignment = Alignment.Center,
            ) {
                coil3.compose.AsyncImage(model = url, contentDescription = stringResource(R.string.soc_photo), contentScale = androidx.compose.ui.layout.ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        }
    }
}

/** The "@word" being typed at the end of the box, without the @, or null. */
fun mentionQuery(text: String): String? = Regex("""(^|\s)@([a-z0-9._]{0,20})$""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(2)?.lowercase()

/** The box's words with the "@word" being typed swapped for a whole mention. */
fun completeMention(text: String, handle: String): String = text.replace(Regex("""@([a-z0-9._]{0,20})$""", RegexOption.IGNORE_CASE), "@$handle ")

/** People to mention as the "@" is typed, over the box; "@everyone" first for those allowed it. */
@Composable
fun MentionSuggestions(people: List<Person>, everyone: Boolean, onPick: (String) -> Unit) {
    if (people.isEmpty() && !everyone) return
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(hidara.bg1).padding(vertical = 4.dp),
    ) {
        if (everyone) SuggestionRow(
            leading = { Text("@", style = MaterialTheme.typography.titleMedium, color = Color.White, modifier = Modifier.size(32.dp).clip(CircleShape).background(hidara.accent).padding(top = 3.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center) },
            title = "@everyone", sub = stringResource(R.string.soc_mention_everyone),
        ) { onPick("everyone") }
        for (p in people.take(5)) SuggestionRow(
            leading = { PersonAvatar(p, 32.dp) },
            title = p.name, sub = "@" + p.handle.orEmpty(),
        ) { p.handle?.let(onPick) }
    }
}

@Composable
private fun SuggestionRow(leading: @Composable () -> Unit, title: String, sub: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().bounceClick(scale = 0.98f, onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Column(Modifier.padding(start = 10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = MaterialTheme.typography.labelMedium, color = hidara.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The six reactions in a row, at the top of a message's menu; the one already chosen is ringed. */
@Composable
fun ReactionPicker(current: String?, onPick: (String) -> Unit) {
    Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (e in REACTIONS) {
            Text(
                e, fontSize = 24.sp,
                modifier = Modifier.clip(CircleShape).background(if (e == current) hidara.accent.copy(alpha = 0.25f) else Color.Transparent)
                    .bounceClick(scale = 0.85f) { onPick(e) }.padding(7.dp),
            )
        }
    }
}

/** Under a bubble: each reaction with how many chose it; tap one to see who reacted, as WhatsApp does. */
@Composable
fun ReactionChips(reactions: Map<String, String>, me: String?, mine: Boolean, onOpen: (String) -> Unit) {
    if (reactions.isEmpty()) return
    val counts = reactions.values.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
    val chosen = me?.let { reactions[it] }
    Row(
        Modifier.padding(top = 2.dp, start = if (mine) 0.dp else 6.dp, end = if (mine) 6.dp else 0.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        for ((emoji, n) in counts) {
            Row(
                Modifier.clip(CircleShape).background(hidara.bg2)
                    .then(if (emoji == chosen) Modifier.border(1.dp, hidara.accent, CircleShape) else Modifier)
                    .bounceClick(scale = 0.9f) { onOpen(emoji) }.padding(horizontal = 7.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(emoji, fontSize = 14.sp)
                if (n > 1) Text(n.toString(), style = MaterialTheme.typography.labelSmall, color = hidara.fg1, modifier = Modifier.padding(start = 3.dp))
            }
        }
    }
}

/**
 * Who reacted to a message, as WhatsApp shows it: "All" and each emoji along the top, then each person
 * with the emoji they chose. This person comes first, as "You", and tapping that row takes the reaction
 * back; tapping anyone else opens their profile.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun ReactionsSheet(
    reactions: Map<String, String>,
    me: String?,
    seen: List<Person>,
    start: String?,
    canReact: Boolean,
    onReact: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val graph = androidx.compose.ui.platform.LocalContext.current.graph
    val nav = com.nimaa.hidara.ui.LocalNav.current
    var filter by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(start) }
    var people by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Map<String, Person>?>(null) }
    androidx.compose.runtime.LaunchedEffect(reactions.keys) {
        people = runCatching { graph.social.peopleOf(reactions.keys, seen) }.getOrDefault(emptyMap())
    }
    // Close when the last reaction goes (taken back here, or elsewhere while it's open)
    if (reactions.isEmpty()) {
        androidx.compose.runtime.LaunchedEffect(Unit) { onDismiss() }
        return
    }
    val counts = reactions.values.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
    // An emoji no one has any more shows everyone again
    val active = filter?.takeIf { f -> counts.any { it.key == f } }
    val rows = reactions.entries
        .filter { active == null || it.value == active }
        .sortedWith(compareBy({ it.key != me }, { people?.get(it.key)?.name?.lowercase() ?: "\uFFFF" }))
    val someone = stringResource(R.string.soc_someone)
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = onDismiss, containerColor = hidara.bg0,
        dragHandle = { com.nimaa.hidara.ui.components.SheetGrabber() },
    ) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
            // All, then each emoji with how many chose it
            Row(
                Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                FilterTab(stringResource(R.string.soc_reactions_all, reactions.size), active == null) { filter = null }
                for ((emoji, n) in counts) FilterTab("$emoji $n", active == emoji) { filter = emoji }
            }
            androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
            if (people == null) {
                androidx.compose.material3.CircularProgressIndicator(
                    color = hidara.accent, strokeWidth = 2.dp,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(24.dp).size(24.dp),
                )
            } else androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp)) {
                items(rows.size, key = { rows[it].key }) { i ->
                    val (id, emoji) = rows[i]
                    val isMe = id == me
                    val person = people?.get(id) ?: Person(id, someone, null, 0, null)
                    Row(
                        Modifier.fillMaxWidth().bounceClick(scale = 0.98f) {
                            when {
                                isMe -> if (canReact) onReact(emoji)
                                !person.isHidara && people?.containsKey(id) == true -> { onDismiss(); nav.person(id) }
                            }
                        }.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PersonAvatar(person, 40.dp)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(
                                if (isMe) stringResource(R.string.soc_you) else person.name,
                                style = MaterialTheme.typography.titleSmall, color = hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            val sub = when {
                                isMe && canReact -> stringResource(R.string.soc_tap_to_remove)
                                else -> person.handle?.let { "@$it" }
                            }
                            sub?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = hidara.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        }
                        Text(emoji, fontSize = 22.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterTab(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label, style = MaterialTheme.typography.labelLarge,
        color = if (selected) hidara.accent else hidara.fg1,
        modifier = Modifier.clip(CircleShape)
            .background(if (selected) hidara.accent.copy(alpha = 0.16f) else hidara.bg2)
            .bounceClick(scale = 0.95f, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

@Composable
fun MicButton(onClick: () -> Unit) {
    Icon(
        painterResource(R.drawable.ph_microphone_fill), stringResource(R.string.soc_record_voice), tint = Color.White,
        modifier = Modifier.padding(start = 6.dp).size(46.dp).clip(CircleShape).background(hidara.accent).bounceClick(onClick = onClick).padding(12.dp),
    )
}

/** The kinds of message this version of hidara can show. A newer app may send others. */
val KNOWN_KINDS = setOf("text", "song", "voice", "image")

/**
 * In place of a message this version can't show (something added in a newer hidara), as
 * WhatsApp does: say so, and offer to look for the update.
 */
@Composable
fun NeedsNewerVersion(mine: Boolean) {
    val graph = androidx.compose.ui.platform.LocalContext.current.graph
    val nav = com.nimaa.hidara.ui.LocalNav.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Column(Modifier.padding(vertical = 2.dp)) {
        Text(
            stringResource(R.string.soc_needs_update), style = MaterialTheme.typography.bodyMedium,
            color = if (mine) Color.White else hidara.fg1,
        )
        Text(
            stringResource(R.string.soc_check_updates), style = MaterialTheme.typography.labelLarge,
            color = if (mine) Color.White else hidara.accent,
            modifier = Modifier.padding(top = 4.dp).bounceClick(scale = 0.97f) {
                scope.launch { runCatching { graph.updater.check() } }
                nav.settings()
            },
        )
    }
}

/** The round "down to the newest" button over a chat, with a count of what came in meanwhile. */
@Composable
fun JumpDown(unseen: Int, onClick: () -> Unit) {
    androidx.compose.foundation.layout.Box(contentAlignment = Alignment.TopEnd) {
        Icon(
            painterResource(R.drawable.ph_caret_down), stringResource(R.string.soc_jump_down), tint = hidara.fg0,
            modifier = Modifier.padding(top = 6.dp).size(44.dp).clip(CircleShape).background(hidara.bg2).bounceClick(onClick = onClick).padding(12.dp),
        )
        if (unseen > 0) Text(
            if (unseen > 99) "99+" else unseen.toString(), style = MaterialTheme.typography.labelSmall, color = Color.White,
            modifier = Modifier.clip(CircleShape).background(hidara.accent).padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}
