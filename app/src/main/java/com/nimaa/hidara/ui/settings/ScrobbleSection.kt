package com.nimaa.hidara.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.nimaa.hidara.R
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.components.GroupRow
import com.nimaa.hidara.ui.components.GroupedSection
import com.nimaa.hidara.ui.components.IosSwitch
import com.nimaa.hidara.ui.theme.hidara
import kotlinx.coroutines.launch

private val LastfmRed = Color(0xFFD51007)
private val ListenBrainzOrange = Color(0xFFEB743B)

/** Settings › Scrobbling: Last.fm and ListenBrainz. */
@Composable
fun ScrobbleSection() {
    val graph = LocalContext.current.graph
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val s by graph.scrobbler.state.collectAsState()
    var askingKeys by remember { mutableStateOf(false) }
    var askingToken by remember { mutableStateOf(false) }
    if (askingKeys) LastfmKeysDialog(onDismiss = { askingKeys = false })
    if (askingToken) ListenBrainzDialog(onDismiss = { askingToken = false; graph.scrobbler.clearListenBrainzProblem() })

    GroupedSection(header = stringResource(R.string.scrobble_header), footer = stringResource(R.string.scrobble_footer)) {
        // Last.fm
        val lastfmUser = s.lastfmUser
        when {
            lastfmUser != null -> {
                GroupRow(
                    "Last.fm", icon = R.drawable.ph_broadcast_fill, iconColor = LastfmRed,
                    subtitle = s.lastfmProblem ?: stringResource(R.string.scrobble_as, lastfmUser),
                ) { IosSwitch(s.lastfmOn, graph.scrobbler::setLastfmOn) }
                GroupRow(stringResource(R.string.scrobble_disconnect_lastfm), titleColor = hidara.danger, onClick = graph.scrobbler::disconnectLastfm)
            }
            s.lastfmWaiting -> GroupRow(
                "Last.fm", icon = R.drawable.ph_broadcast_fill, iconColor = LastfmRed,
                subtitle = stringResource(R.string.scrobble_lastfm_waiting), value = stringResource(R.string.cancel),
                onClick = graph.scrobbler::cancelLastfm,
            )
            !s.lastfmHasKey -> GroupRow(
                "Last.fm", icon = R.drawable.ph_broadcast_fill, iconColor = LastfmRed,
                subtitle = s.lastfmProblem ?: stringResource(R.string.scrobble_lastfm_needs_key), chevron = true,
                onClick = { askingKeys = true },
            )
            else -> GroupRow(
                "Last.fm", icon = R.drawable.ph_broadcast_fill, iconColor = LastfmRed,
                subtitle = s.lastfmProblem ?: stringResource(R.string.scrobble_lastfm_connect), chevron = true,
                onClick = { scope.launch { graph.scrobbler.connectLastfm()?.let { runCatching { uri.openUri(it) } } } },
            )
        }
        // ListenBrainz
        val lbUser = s.listenBrainzUser
        if (lbUser != null) {
            GroupRow(
                "ListenBrainz", icon = R.drawable.ph_chart_bar_fill, iconColor = ListenBrainzOrange,
                subtitle = s.listenBrainzProblem ?: stringResource(R.string.scrobble_as, lbUser.ifBlank { "you" }),
            ) { IosSwitch(s.listenBrainzOn, graph.scrobbler::setListenBrainzOn) }
            GroupRow(stringResource(R.string.scrobble_disconnect_lb), titleColor = hidara.danger, divider = false, onClick = graph.scrobbler::disconnectListenBrainz)
        } else {
            GroupRow(
                "ListenBrainz", icon = R.drawable.ph_chart_bar_fill, iconColor = ListenBrainzOrange,
                subtitle = s.listenBrainzProblem ?: stringResource(R.string.scrobble_lb_connect), chevron = true, divider = false,
                onClick = { askingToken = true },
            )
        }
    }
}

@Composable
private fun field(value: String, onChange: (String) -> Unit, placeholder: String, secret: Boolean = false, error: Boolean = false) =
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text(placeholder, color = hidara.fg2) },
        isError = error,
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = hidara.fg1, unfocusedBorderColor = hidara.bg3,
            focusedTextColor = hidara.fg0, unfocusedTextColor = hidara.fg0, cursorColor = hidara.fg0,
        ),
        modifier = Modifier.fillMaxWidth(),
    )

@Composable
private fun LastfmKeysDialog(onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    val uri = LocalUriHandler.current
    var key by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = hidara.bg1,
        title = { Text("Last.fm", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column {
                Text(stringResource(R.string.scrobble_keys_body), style = MaterialTheme.typography.bodySmall, color = hidara.fg1)
                TextButton(onClick = { runCatching { uri.openUri("https://www.last.fm/api/account/create") } }) {
                    Text(stringResource(R.string.scrobble_keys_get), color = hidara.accent)
                }
                field(key, { key = it; wrong = false }, stringResource(R.string.scrobble_key), error = wrong)
                Spacer(Modifier.height(8.dp))
                field(secret, { secret = it; wrong = false }, stringResource(R.string.scrobble_secret), secret = true, error = wrong)
                if (wrong) Text(stringResource(R.string.scrobble_keys_wrong), style = MaterialTheme.typography.bodySmall, color = hidara.danger)
            }
        },
        confirmButton = {
            TextButton(enabled = key.isNotBlank() && secret.isNotBlank(), onClick = {
                if (graph.scrobbler.setLastfmKeys(key, secret)) onDismiss() else wrong = true
            }) { Text(stringResource(R.string.scrobble_save), color = hidara.fg0) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = hidara.fg1) } },
    )
}

@Composable
private fun ListenBrainzDialog(onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    val s by graph.scrobbler.state.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = hidara.bg1,
        title = { Text("ListenBrainz", style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column {
                Text(stringResource(R.string.scrobble_lb_body), style = MaterialTheme.typography.bodySmall, color = hidara.fg1)
                TextButton(onClick = { runCatching { uri.openUri("https://listenbrainz.org/settings/") } }) {
                    Text(stringResource(R.string.scrobble_lb_get), color = hidara.accent)
                }
                field(token, { token = it }, stringResource(R.string.scrobble_lb_token), secret = true, error = s.listenBrainzProblem != null && !checking)
                s.listenBrainzProblem?.takeIf { !checking }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = hidara.danger)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = token.isNotBlank() && !checking, onClick = {
                checking = true
                scope.launch {
                    val ok = graph.scrobbler.connectListenBrainz(token)
                    checking = false
                    if (ok) onDismiss()
                }
            }) { Text(stringResource(if (checking) R.string.scrobble_checking else R.string.scrobble_save), color = hidara.fg0) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = hidara.fg1) } },
    )
}
