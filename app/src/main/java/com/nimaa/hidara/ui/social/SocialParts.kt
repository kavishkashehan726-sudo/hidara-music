package com.nimaa.hidara.ui.social

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nimaa.hidara.R
import com.nimaa.hidara.data.cloud.CloudException
import com.nimaa.hidara.data.social.Person
import com.nimaa.hidara.data.social.Presence
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.components.LocalToast
import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.theme.hidara
import kotlinx.coroutines.launch

/** The green of "online", the same as the system's. */
val OnlineGreen = Color(0xFF30D158)

/** A round picture of someone, their initial when there's none, and a green dot when they're online. */
@Composable
fun PersonAvatar(person: Person, size: Dp, modifier: Modifier = Modifier, online: Boolean = false) {
    Box(modifier.size(size)) {
        Box(
            Modifier.size(size).clip(CircleShape).background(if (person.isHidara) hidara.accent else hidara.bg2),
            contentAlignment = Alignment.Center,
        ) {
            val url = person.avatarUrl
            if (url != null) {
                AsyncImage(url, null, contentScale = ContentScale.Crop, modifier = Modifier.size(size))
            } else {
                Text(
                    (person.name.ifBlank { person.handle ?: "?" }).take(1).uppercase(),
                    color = if (person.isHidara) Color.White else hidara.fg1,
                    fontSize = (size.value * 0.4f).sp,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        if (online) {
            val dot = (size.value * 0.28f).coerceAtLeast(10f).dp
            Box(
                Modifier.align(Alignment.BottomEnd).size(dot).clip(CircleShape).background(OnlineGreen)
                    .border((dot.value * 0.18f).coerceAtLeast(2f).dp, hidara.bg0, CircleShape),
            )
        }
    }
}

/** "Maker", "Staff" or "hidara", after a name. */
@Composable
fun BadgeChip(badge: String?, modifier: Modifier = Modifier) {
    val label = when (badge) {
        "maker" -> R.string.soc_badge_maker
        "staff" -> R.string.soc_badge_staff
        "official" -> R.string.soc_badge_official
        else -> return
    }
    Text(
        stringResource(label),
        style = MaterialTheme.typography.labelSmall,
        color = Color.White,
        modifier = modifier.clip(RoundedCornerShape(50)).background(hidara.accent).padding(horizontal = 7.dp, vertical = 1.dp),
    )
}

/** A name with its badge, on one line. */
@Composable
fun NameLine(person: Person, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier, color: Color = hidara.fg0) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(person.name, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        BadgeChip(person.badge)
    }
}

fun ago(at: Long): String = DateUtils.getRelativeTimeSpanString(at, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString().lowercase()

/** What a friend is up to, in a few words: the song when it's playing, else when they were last here. */
@Composable
fun activityLine(presence: Presence?, lastSongTitle: String?, lastActive: Long?): String {
    val p = presence
    return when {
        p != null && p.online && p.song != null && p.playing -> "${p.song.title} · ${p.song.artistLine}"
        p != null && p.online && p.song != null -> stringResource(R.string.soc_paused) + " · " + p.song.title
        p != null && p.online -> stringResource(R.string.soc_online)
        lastSongTitle != null && lastActive != null -> stringResource(R.string.soc_played_ago, ago(lastActive)) + " · " + lastSongTitle
        lastActive != null -> stringResource(R.string.soc_active_ago, ago(lastActive))
        else -> stringResource(R.string.soc_offline)
    }
}

private val REASONS = listOf(
    "spam" to R.string.soc_reason_spam,
    "harassment" to R.string.soc_reason_harassment,
    "hate" to R.string.soc_reason_hate,
    "sexual" to R.string.soc_reason_sexual,
    "impersonation" to R.string.soc_reason_impersonation,
    "self-harm" to R.string.soc_reason_self_harm,
    "other" to R.string.soc_reason_other,
)

/** Report a person or one of their messages: a reason, a note, sent to hidara. */
@Composable
fun ReportDialog(person: Person, messageId: String?, onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var reason by remember { mutableStateOf("spam") }
    var note by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val sent = stringResource(R.string.soc_report_sent)
    val offline = stringResource(R.string.acc_offline)
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        containerColor = hidara.bg1,
        title = {
            Text(
                if (messageId != null) stringResource(R.string.soc_report_message_title) else stringResource(R.string.soc_report_title, person.handle ?: person.name),
                style = MaterialTheme.typography.headlineSmall,
            )
        },
        text = {
            Column {
                REASONS.forEach { (id, label) ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).bounceClick(scale = 0.98f) { reason = id }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = reason == id, onClick = { reason = id }, colors = RadioButtonDefaults.colors(selectedColor = hidara.accent))
                        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge, color = hidara.fg0)
                    }
                }
                Spacer(Modifier.size(8.dp))
                OutlinedTextField(
                    note, { note = it.take(500) },
                    label = { Text(stringResource(R.string.soc_report_note)) },
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = hidara.accent, cursorColor = hidara.accent, focusedLabelColor = hidara.accent),
                )
                problem?.let { Text(it, color = hidara.danger, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
            }
        },
        confirmButton = {
            TextButton(enabled = !working, onClick = {
                working = true
                scope.launch {
                    try {
                        graph.social.report(person.id, reason, note, messageId)
                        onDismiss()
                        toast.showSnackbar(sent)
                    } catch (e: CloudException) {
                        problem = e.message
                    } catch (e: Exception) {
                        problem = offline
                    } finally {
                        working = false
                    }
                }
            }) { Text(stringResource(R.string.soc_report_send), color = hidara.danger) }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onDismiss) { Text(stringResource(R.string.cancel), color = hidara.fg1) } },
    )
}

/** A yes-or-no question before something that can't be taken back in a tap. */
@Composable
fun ConfirmDialog(title: String, body: String, action: String, danger: Boolean = true, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = hidara.bg1,
        title = { Text(title, style = MaterialTheme.typography.headlineSmall) },
        text = { Text(body, style = MaterialTheme.typography.bodyMedium, color = hidara.fg1) },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                onConfirm()
            }) { Text(action, color = if (danger) hidara.danger else hidara.accent) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = hidara.fg1) } },
    )
}

/** A rounded pill button: filled for the main action, quiet for the others. */
@Composable
fun SocialButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, filled: Boolean = true, enabled: Boolean = true) {
    Box(
        modifier
            .clip(CircleShape)
            .background((if (filled) hidara.accent else hidara.bg2).copy(alpha = if (enabled) 1f else 0.4f))
            .bounceClick(enabled = enabled, scale = 0.95f, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (filled) Color.White else hidara.fg0, maxLines = 1)
    }
}

@Composable
fun HSpace(width: Dp) = Spacer(Modifier.width(width))
