package com.nimaa.hidara.ui.account

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nimaa.hidara.R
import com.nimaa.hidara.data.cloud.CloudException
import com.nimaa.hidara.data.cloud.Profile
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.components.GroupGap
import com.nimaa.hidara.ui.components.GroupRow
import com.nimaa.hidara.ui.components.GroupedSection
import com.nimaa.hidara.ui.components.LocalToast
import com.nimaa.hidara.ui.components.PageGutter
import com.nimaa.hidara.ui.components.TabPage
import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.theme.hidara
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Blue = Color(0xFF0A84FF)
private val Green = Color(0xFF30D158)
private val Pink = Color(0xFFFF375F)
private val Indigo = Color(0xFF5E5CE6)
private val Orange = Color(0xFFFF9F0A)
private val Grey = Color(0xFF8E8E93)

/** The person's hidara account: picture, name, what syncs, and the ways in and out. */
@Composable
fun ProfileScreen() {
    val context = LocalContext.current
    val graph = context.graph
    val nav = LocalNav.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    val profile by graph.cloud.profile.collectAsState()
    val sync by graph.sync.state.collectAsState()
    val ytm by graph.account.info.collectAsState()
    val me = profile
    var editing by remember { mutableStateOf<Edit?>(null) }
    var busy by remember { mutableStateOf(false) }
    val failed = stringResource(R.string.acc_failed)
    val offline = stringResource(R.string.acc_offline)

    // Leaving (signing out, deleting) ends up here with nobody signed in
    LaunchedEffect(me == null) { if (me == null) nav.back() }
    LaunchedEffect(Unit) { graph.cloud.refresh() }
    // The YouTube Music account that's linked is shown on the profile, so another device can say so too
    LaunchedEffect(ytm?.name, me?.ytmName) {
        val name = ytm?.name
        if (me != null && name != null && me.ytmName != name) runCatching { graph.cloud.update(ytmName = name) }
    }

    fun problem(error: Throwable) = scope.launch { toast.showSnackbar(if (error is CloudException) error.message.orEmpty() else offline) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            try {
                val picture = prepare(context, uri) ?: throw CloudException(failed, 400)
                graph.cloud.setAvatar(picture, "image/jpeg")
            } catch (e: Exception) {
                problem(e)
            } finally {
                busy = false
            }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                val data = graph.cloud.export()
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.use { it.write(data.toByteArray()) } }
                toast.showSnackbar(context.getString(R.string.acc_exported))
            } catch (e: Exception) {
                problem(e)
            }
        }
    }

    editing?.let { edit ->
        EditDialog(edit, me, onDismiss = { editing = null }) { editing = null }
    }

    TabPage(title = stringResource(R.string.acc_profile), onBack = { nav.back() }, actions = {}) {
        if (me == null) return@TabPage
        item(key = "who") {
            Column(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Avatar(me, busy, onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
                Spacer(Modifier.height(14.dp))
                Text(me.name, style = MaterialTheme.typography.headlineMedium, color = hidara.fg0, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = PageGutter))
                Text(me.handle?.let { "@$it" } ?: me.email, style = MaterialTheme.typography.bodyMedium, color = hidara.fg2)
                if (me.bio.isNotBlank()) {
                    Text(me.bio, style = MaterialTheme.typography.bodyMedium, color = hidara.fg1, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp, start = 32.dp, end = 32.dp))
                }
            }
        }
        item(key = "profile") {
            GroupedSection(header = stringResource(R.string.acc_profile)) {
                GroupRow(stringResource(R.string.acc_name), icon = R.drawable.ph_user_circle_fill, iconColor = Blue, value = me.name, chevron = true, onClick = { editing = Edit.Name })
                GroupRow(stringResource(R.string.acc_bio), icon = R.drawable.ph_pencil_simple_fill, iconColor = Indigo, value = me.bio.ifBlank { stringResource(R.string.acc_bio_add) }, chevron = true, onClick = { editing = Edit.Bio })
                GroupRow(
                    stringResource(R.string.acc_photo_change), icon = R.drawable.ph_camera_fill, iconColor = Green, chevron = true, divider = me.avatarUrl != null,
                    onClick = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                )
                if (me.avatarUrl != null) {
                    GroupRow(
                        stringResource(R.string.acc_photo_remove), icon = R.drawable.ph_trash_fill, iconColor = Pink, divider = false,
                        onClick = { scope.launch { runCatching { graph.cloud.removeAvatar() }.onFailure(::problem) } },
                    )
                }
            }
            GroupGap()
        }
        item(key = "social") {
            val since = if (me.createdAt > 0) java.text.DateFormat.getDateInstance(java.text.DateFormat.LONG).format(java.util.Date(me.createdAt)) else null
            val friends by graph.social.friends.collectAsState()
            GroupedSection(header = stringResource(R.string.soc_friends_row)) {
                if (since != null) GroupRow(stringResource(R.string.soc_member_since_row), icon = R.drawable.ph_calendar_blank_fill, iconColor = Orange, value = since)
                GroupRow(
                    stringResource(R.string.soc_settings_handle), icon = R.drawable.ph_users_three_fill, iconColor = Green,
                    value = me.handle?.let { "@$it" } ?: stringResource(R.string.soc_friends_off), chevron = true,
                    onClick = { if (me.handle == null) nav.socialSettings() else nav.person(me.id) },
                )
                GroupRow(
                    stringResource(R.string.soc_settings), icon = R.drawable.ph_chat_circle_dots_fill, iconColor = Blue,
                    value = friends?.friends?.size?.let { if (it == 1) stringResource(R.string.soc_friends_one) else stringResource(R.string.soc_friends_count, it) },
                    chevron = true, divider = false, onClick = { nav.socialSettings() },
                )
            }
            GroupGap()
        }
        item(key = "ytm") {
            GroupedSection(header = "YouTube Music", footer = stringResource(R.string.acc_ytm_footer)) {
                GroupRow(
                    stringResource(R.string.acc_ytm_link), icon = R.drawable.ph_play_circle_fill, iconColor = Pink,
                    value = me.ytmName ?: stringResource(R.string.acc_ytm_none), chevron = true, divider = false, onClick = nav::signIn,
                )
            }
            GroupGap()
        }
        item(key = "sync") {
            val last = graph.cloud.lastSyncAt
            val status = when {
                sync.running -> stringResource(R.string.set_syncing)
                sync.error != null -> sync.error!!
                last > 0 -> stringResource(R.string.set_synced, DateUtils.getRelativeTimeSpanString(last).toString().lowercase())
                else -> stringResource(R.string.acc_sync_never)
            }
            GroupedSection(header = stringResource(R.string.acc_sync), footer = stringResource(R.string.acc_sync_footer)) {
                GroupRow(
                    stringResource(R.string.set_sync_now), icon = R.drawable.ph_arrows_clockwise, iconColor = Blue, subtitle = status, divider = false,
                    onClick = { graph.sync.now() },
                    trailing = { if (sync.running) CircularProgressIndicator(Modifier.size(18.dp), color = hidara.fg2, strokeWidth = 2.dp) },
                )
            }
            GroupGap()
        }
        item(key = "security") {
            GroupedSection(header = stringResource(R.string.acc_security)) {
                GroupRow(stringResource(R.string.acc_password_change), icon = R.drawable.ph_lock_simple, iconColor = Orange, chevron = true, onClick = { editing = Edit.Password })
                GroupRow(
                    stringResource(R.string.acc_export), icon = R.drawable.ph_export, iconColor = Grey, subtitle = stringResource(R.string.acc_export_body), divider = false,
                    onClick = { save.launch("hidara-data.json") },
                )
            }
            GroupGap()
        }
        item(key = "leave") {
            GroupedSection {
                GroupRow(stringResource(R.string.set_sign_out), titleColor = hidara.danger, onClick = { editing = Edit.SignOut })
                GroupRow(stringResource(R.string.acc_delete), titleColor = hidara.danger, divider = false, onClick = { editing = Edit.Delete })
            }
            GroupGap()
        }
    }
}

/** The picture, round, with a camera badge; tapping it chooses another. */
@Composable
private fun Avatar(profile: Profile, busy: Boolean, onClick: () -> Unit) {
    val pop = remember { Animatable(0.7f) }
    LaunchedEffect(Unit) { pop.animateTo(1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow)) }
    Box(Modifier.graphicsLayer { scaleX = pop.value; scaleY = pop.value }.bounceClick(scale = 0.95f, onClick = onClick)) {
        Box(Modifier.size(112.dp).clip(CircleShape).background(hidara.bg2), contentAlignment = Alignment.Center) {
            Crossfade(profile.avatarUrl, animationSpec = tween(300), label = "avatar") { url ->
                if (url != null) AsyncImage(url, null, contentScale = ContentScale.Crop, modifier = Modifier.size(112.dp))
                else Text(profile.name.take(1).uppercase(), style = MaterialTheme.typography.displayMedium, color = hidara.fg1)
            }
            if (busy) {
                Box(Modifier.size(112.dp).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(28.dp), color = Color.White, strokeWidth = 2.5.dp)
                }
            }
        }
        Box(
            Modifier.align(Alignment.BottomEnd).size(34.dp).clip(CircleShape).background(hidara.accent),
            contentAlignment = Alignment.Center,
        ) { Icon(painterResource(R.drawable.ph_camera_fill), null, tint = Color.White, modifier = Modifier.size(18.dp)) }
    }
}

private enum class Edit { Name, Bio, Password, SignOut, Delete }

private const val BIO_MAX = 300

/** The first [count] characters as a person counts them: an emoji is one, and is never cut in half. */
private fun String.takeChars(count: Int): String {
    if (codePointCount(0, length) <= count) return this
    return substring(0, offsetByCodePoints(0, count))
}

@Composable
private fun EditDialog(edit: Edit, me: Profile?, onDismiss: () -> Unit, onDone: () -> Unit) {
    val graph = LocalContext.current.graph
    val scope = rememberCoroutineScope()
    var first by remember { mutableStateOf(if (edit == Edit.Name) me?.name.orEmpty() else if (edit == Edit.Bio) me?.bio.orEmpty() else "") }
    var second by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val offline = stringResource(R.string.acc_offline)

    fun run(block: suspend () -> Unit) {
        if (working) return
        working = true
        problem = null
        scope.launch {
            try {
                block()
                onDone()
            } catch (e: CloudException) {
                problem = e.message
            } catch (e: Exception) {
                problem = offline
            } finally {
                working = false
            }
        }
    }

    val title = when (edit) {
        Edit.Name -> R.string.acc_name
        Edit.Bio -> R.string.acc_bio
        Edit.Password -> R.string.acc_password_change
        Edit.SignOut -> R.string.set_sign_out
        Edit.Delete -> R.string.acc_delete
    }
    val action = when (edit) {
        Edit.SignOut -> R.string.set_sign_out
        Edit.Delete -> R.string.acc_delete
        else -> R.string.acc_save
    }
    AlertDialog(
        onDismissRequest = { if (!working) onDismiss() },
        containerColor = hidara.bg1,
        title = { Text(stringResource(title), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (edit) {
                    Edit.Name -> Field(first, { first = it.takeChars(40); problem = null }, stringResource(R.string.acc_name), R.drawable.ph_user_circle, capitalize = true, imeAction = ImeAction.Done)
                    Edit.Bio -> Field(first, { first = it.takeChars(BIO_MAX); problem = null }, stringResource(R.string.acc_bio), R.drawable.ph_pencil_simple, imeAction = ImeAction.Done, singleLine = false)
                    Edit.Password -> {
                        Field(first, { first = it; problem = null }, stringResource(R.string.acc_password_current), R.drawable.ph_lock_simple, password = true)
                        Field(second, { second = it; problem = null }, stringResource(R.string.acc_password_new), R.drawable.ph_lock_simple, password = true, hint = stringResource(R.string.acc_password_hint), imeAction = ImeAction.Done)
                    }
                    Edit.SignOut -> Text(stringResource(R.string.acc_sign_out_body), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1)
                    Edit.Delete -> {
                        Text(stringResource(R.string.acc_delete_body), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1)
                        Field(first, { first = it; problem = null }, stringResource(R.string.acc_password), R.drawable.ph_lock_simple, password = true, imeAction = ImeAction.Done)
                    }
                }
                problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = hidara.danger) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !working && when (edit) {
                    Edit.Name -> first.isNotBlank()
                    Edit.Bio -> true
                    Edit.Password -> first.isNotEmpty() && second.length >= 8
                    Edit.SignOut -> true
                    Edit.Delete -> first.isNotEmpty()
                },
                onClick = {
                    run {
                        when (edit) {
                            Edit.Name -> graph.cloud.update(name = first)
                            Edit.Bio -> graph.cloud.update(bio = first)
                            Edit.Password -> graph.cloud.changePassword(first, second)
                            Edit.SignOut -> graph.cloud.signOut()
                            Edit.Delete -> graph.cloud.delete(first)
                        }
                    }
                },
            ) {
                val danger = edit == Edit.SignOut || edit == Edit.Delete
                Text(stringResource(action), color = if (danger) hidara.danger else hidara.accent)
            }
        },
        dismissButton = { TextButton(enabled = !working, onClick = onDismiss) { Text(stringResource(R.string.cancel), color = hidara.fg1) } },
    )
}

/** A chosen picture, centred, squared and brought down to something small enough to keep: JPEG, 512 px. */
private suspend fun prepare(context: android.content.Context, uri: Uri): ByteArray? = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
    var sample = 1
    while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2
    val source = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
        ?: return@withContext null
    val side = minOf(source.width, source.height)
    val square = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side)
    val scaled = Bitmap.createScaledBitmap(square, 512, 512, true)
    var quality = 88
    var bytes: ByteArray
    do {
        val out = java.io.ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        bytes = out.toByteArray()
        quality -= 10
    } while (bytes.size > 650_000 && quality > 30)
    bytes
}
