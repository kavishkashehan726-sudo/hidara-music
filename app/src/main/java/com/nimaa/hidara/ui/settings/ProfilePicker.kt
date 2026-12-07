package com.nimaa.hidara.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nimaa.hidara.R
import com.nimaa.hidara.data.account.YtmProfile
import com.nimaa.hidara.ui.theme.hidara

/**
 * "Use this profile": the account and each of its channels, for people whose YouTube Music
 * lives on a channel rather than on the Google account itself.
 */
@Composable
fun ProfilePickerDialog(
    profiles: List<YtmProfile>,
    onPick: (YtmProfile) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = hidara.bg1,
        title = { Text(stringResource(R.string.profile_title), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column {
                Text(stringResource(R.string.profile_body), style = MaterialTheme.typography.bodySmall, color = hidara.fg1)
                Spacer(Modifier.padding(top = 10.dp))
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(profiles, key = { "${it.id.authUser}/${it.id.pageId}" }) { profile ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (profile.selected) hidara.bg2 else androidx.compose.ui.graphics.Color.Transparent)
                                .clickable { onPick(profile) }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AsyncImage(profile.photo, null, Modifier.size(40.dp).clip(CircleShape).background(hidara.bg3))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(profile.name, style = MaterialTheme.typography.titleMedium, color = hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                profile.detail?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall, color = hidara.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (profile.selected) {
                                Icon(painterResource(R.drawable.ph_check_circle_fill), stringResource(R.string.profile_in_use), tint = hidara.accent, modifier = Modifier.size(22.dp))
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.profile_keep), color = hidara.fg1) } },
    )
}
