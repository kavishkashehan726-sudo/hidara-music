package com.nimaa.hidara.ui.social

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
fun MentionText(body: String, mine: Boolean, myHandle: String?) {
    val base = if (mine) Color.White else hidara.fg0
    val text = buildAnnotatedString {
        var at = 0
        for (match in MENTION_WORD.findAll(body)) {
            val word = match.groups[2]!!
            append(body.substring(at, word.range.first))
            val me = word.value.removePrefix("@") == myHandle || word.value == "@everyone" || word.value == "@all"
            withStyle(SpanStyle(color = if (mine) Color.White else hidara.accent, fontWeight = if (me) FontWeight.Bold else FontWeight.SemiBold, background = if (me && !mine) hidara.accent.copy(alpha = 0.16f) else Color.Unspecified)) {
                append(word.value)
            }
            at = word.range.last + 1
        }
        append(body.substring(at))
    }
    Text(text, style = MaterialTheme.typography.bodyLarge, color = base)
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

/** Under a bubble: each reaction with how many chose it; tap one to add or take back your own. */
@Composable
fun ReactionChips(reactions: Map<String, String>, me: String?, mine: Boolean, onToggle: (String) -> Unit) {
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
                    .bounceClick(scale = 0.9f) { onToggle(emoji) }.padding(horizontal = 7.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(emoji, fontSize = 14.sp)
                if (n > 1) Text(n.toString(), style = MaterialTheme.typography.labelSmall, color = hidara.fg1, modifier = Modifier.padding(start = 3.dp))
            }
        }
    }
}

@Composable
fun MicButton(onClick: () -> Unit) {
    Icon(
        painterResource(R.drawable.ph_microphone_fill), stringResource(R.string.soc_record_voice), tint = Color.White,
        modifier = Modifier.padding(start = 6.dp).size(46.dp).clip(CircleShape).background(hidara.accent).bounceClick(onClick = onClick).padding(12.dp),
    )
}

/** The kinds of message this version of hidara can show. A newer app may send others. */
val KNOWN_KINDS = setOf("text", "song", "voice")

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
