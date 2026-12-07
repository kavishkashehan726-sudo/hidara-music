package com.nimaa.hidara.ui.library

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.spotify.SpotifyMatch
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.account.Field
import com.nimaa.hidara.ui.components.Cover
import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.theme.Motion
import com.nimaa.hidara.ui.theme.hidara
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private sealed interface Stage {
    data object Ask : Stage
    data object Reading : Stage
    data class Matching(val done: Int, val total: Int, val name: String) : Stage
    data class Done(val match: SpotifyMatch) : Stage
    data class Failed(val message: String) : Stage
}

/**
 * Bring a Spotify playlist or album in: paste its link, watch the songs being found on
 * YouTube Music, check what turned up, and keep it as a playlist that can be edited like
 * any other.
 */
@Composable
fun SpotifyImportDialog(
    onDismiss: () -> Unit,
    /** A list already chosen (from the linked Spotify account): no link to ask for. */
    preset: (suspend () -> com.nimaa.hidara.data.spotify.SpotifyList)? = null,
) {
    val context = LocalContext.current
    val graph = context.graph
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var stage by remember { mutableStateOf<Stage>(if (preset != null) Stage.Reading else Stage.Ask) }
    var job by remember { mutableStateOf<Job?>(null) }
    val wrong = stringResource(R.string.sp_wrong)
    val broken = stringResource(R.string.sp_failed)

    fun start() {
        val text = link
        stage = Stage.Reading
        job = scope.launch {
            try {
                val list = if (preset != null) {
                    preset()
                } else {
                    val (kind, id) = graph.spotify.resolve(text) ?: run { stage = Stage.Failed(wrong); return@launch }
                    graph.spotify.fetch(kind, id)
                }
                stage = Stage.Matching(0, list.tracks.size, list.name)
                val match = graph.spotify.match(list) { done, total -> stage = Stage.Matching(done, total, list.name) }
                stage = Stage.Done(match)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                stage = Stage.Failed(e.message?.takeIf { it.isNotBlank() } ?: broken)
            }
        }
    }

    fun keep(match: SpotifyMatch) {
        graph.scope.launch {
            val id = graph.library.createPlaylist(
                match.list.name, match.songs, thumbnail = match.list.cover ?: match.songs.firstOrNull()?.thumbnail,
                origin = "spotify",
            )
            onDismiss()
            nav.localPlaylist(id)
        }
    }

    if (preset != null) androidx.compose.runtime.LaunchedEffect(Unit) { start() }

    AlertDialog(
        onDismissRequest = { job?.cancel(); onDismiss() },
        containerColor = hidara.bg1,
        title = { Text(stringResource(R.string.sp_title), style = MaterialTheme.typography.headlineSmall) },
        text = {
            AnimatedContent(
                stage::class,
                transitionSpec = { (slideInVertically(tween(Motion.MEDIUM)) { it / 6 } + fadeIn(tween(Motion.MEDIUM))) togetherWith fadeOut(tween(Motion.SHORT)) },
                label = "spotify stage",
            ) { _ ->
                when (val s = stage) {
                    Stage.Ask -> Column {
                        Text(stringResource(R.string.sp_body), style = MaterialTheme.typography.bodySmall, color = hidara.fg1)
                        Spacer(Modifier.height(14.dp))
                        Field(link, { link = it }, stringResource(R.string.sp_link), R.drawable.ph_playlist, keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, onAction = { if (link.isNotBlank()) start() }, hint = "open.spotify.com/playlist/…")
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.sp_paste), style = MaterialTheme.typography.labelLarge, color = hidara.accent,
                            modifier = Modifier.bounceClick(scale = 0.96f) {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.let { link = it }
                            }.padding(vertical = 6.dp),
                        )
                    }
                    Stage.Reading -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), color = hidara.fg1, strokeWidth = 2.5.dp)
                        Spacer(Modifier.width(14.dp))
                        Text(stringResource(R.string.sp_reading), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1)
                    }
                    is Stage.Matching -> Column {
                        Text(s.name, style = MaterialTheme.typography.titleSmall, color = hidara.fg0, maxLines = 2)
                        Spacer(Modifier.height(4.dp))
                        Text(stringResource(R.string.sp_matching, s.done, s.total), style = MaterialTheme.typography.bodySmall, color = hidara.fg2)
                        Spacer(Modifier.height(14.dp))
                        val progress by animateFloatAsState(if (s.total == 0) 0f else s.done.toFloat() / s.total, tween(Motion.MEDIUM), label = "match")
                        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(hidara.bg3)) {
                            Box(Modifier.fillMaxWidth(progress).height(6.dp).clip(CircleShape).background(hidara.accent))
                        }
                    }
                    is Stage.Done -> Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Cover(s.match.list.cover ?: s.match.songs.firstOrNull()?.thumbnail, Modifier.size(64.dp), shape = RoundedCornerShape(10.dp))
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(s.match.list.name, style = MaterialTheme.typography.titleSmall, color = hidara.fg0, maxLines = 2)
                                Text(
                                    stringResource(R.string.sp_found, s.match.songs.size, s.match.list.tracks.size),
                                    style = MaterialTheme.typography.bodySmall, color = hidara.fg1,
                                )
                            }
                        }
                        if (s.match.missed.isNotEmpty()) {
                            Spacer(Modifier.height(14.dp))
                            Text(pluralStringResource(R.plurals.sp_missed, s.match.missed.size, s.match.missed.size), style = MaterialTheme.typography.labelMedium, color = hidara.fg2)
                            Spacer(Modifier.height(4.dp))
                            s.match.missed.take(4).forEach {
                                Text("${it.title} · ${it.artists.firstOrNull().orEmpty()}", style = MaterialTheme.typography.bodySmall, color = hidara.fg2, maxLines = 1)
                            }
                            if (s.match.missed.size > 4) Text("…", style = MaterialTheme.typography.bodySmall, color = hidara.fg3)
                        }
                    }
                    is Stage.Failed -> Row(verticalAlignment = Alignment.Top) {
                        Icon(painterResource(R.drawable.ph_warning_circle), null, tint = hidara.danger, modifier = Modifier.size(22.dp))
                        Spacer(Modifier.width(12.dp))
                        Text(s.message, style = MaterialTheme.typography.bodyMedium, color = hidara.fg1)
                    }
                }
            }
        },
        confirmButton = {
            when (val s = stage) {
                Stage.Ask -> TextButton(enabled = link.isNotBlank(), onClick = ::start) { Text(stringResource(R.string.sp_start), color = hidara.accent) }
                is Stage.Done -> TextButton(enabled = s.match.songs.isNotEmpty(), onClick = { keep(s.match) }) { Text(stringResource(R.string.sp_keep), color = hidara.accent) }
                is Stage.Failed -> TextButton(onClick = { if (preset != null) start() else stage = Stage.Ask }) { Text(stringResource(R.string.try_again), color = hidara.accent) }
                else -> Unit
            }
        },
        dismissButton = { TextButton(onClick = { job?.cancel(); onDismiss() }) { Text(stringResource(R.string.cancel), color = hidara.fg1) } },
    )
}
