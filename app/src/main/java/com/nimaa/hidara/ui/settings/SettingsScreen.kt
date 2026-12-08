package com.nimaa.hidara.ui.settings

import com.nimaa.hidara.ui.components.bounceClick
import com.nimaa.hidara.ui.theme.HidaraColors
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.graphics.toArgb
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Icon
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nimaa.hidara.R
import com.nimaa.hidara.data.LyricsSource
import com.nimaa.hidara.data.Prefs
import com.nimaa.hidara.data.stream.StreamQuality
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.components.GroupGap
import com.nimaa.hidara.ui.components.GroupRow
import com.nimaa.hidara.ui.components.GroupedSection
import com.nimaa.hidara.ui.components.IosMenu
import com.nimaa.hidara.ui.components.IosSwitch
import com.nimaa.hidara.ui.components.Mark
import com.nimaa.hidara.ui.components.MenuAction
import com.nimaa.hidara.ui.components.TabPage
import com.nimaa.hidara.ui.components.Wordmark
import com.nimaa.hidara.ui.theme.hidara
import com.nimaa.hidara.ui.update.UpdateCard
import kotlinx.coroutines.launch

/** The colours of the settings glyphs, one per group, as on iOS. */
private object Tints {
    val red = Color(0xFFFF453A)
    val orange = Color(0xFFFF9F0A)
    val green = Color(0xFF30D158)
    val blue = Color(0xFF0A84FF)
    val indigo = Color(0xFF5E5CE6)
    val pink = Color(0xFFFF375F)
    val grey = Color(0xFF8E8E93)
    val teal = Color(0xFF40C8E0)
}

/** A choice to pick from a menu: what it's called, and whether it's the one picked. */
private data class Choice(val label: String, val selected: Boolean, val pick: () -> Unit)

/**
 * Settings, as an iPhone lays them out: the account at the top, then rounded
 * groups of rows on grey, each row with a coloured glyph, its value on the
 * right, a switch, or a chevron to go further.
 */
@Composable
fun SettingsScreen() {
    val context = LocalContext.current
    val graph = context.graph
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val prefs by graph.settings.prefs.collectAsState()
    val account by graph.account.info.collectAsState()
    val signedIn by graph.account.auth.collectAsState()
    val sync by graph.ytm.state.collectAsState()
    var cache by remember { mutableLongStateOf(graph.audioCacheBytes()) }
    fun set(change: Prefs.() -> Prefs) = graph.settings.update(change)
    var importing by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf<Pair<String, List<Choice>>?>(null) }
    if (importing) ImportLinkDialog(onDismiss = { importing = false })
    // YouTube Music profiles (the account and its channels), once asked for
    var profiles by remember { mutableStateOf<List<com.nimaa.hidara.data.account.YtmProfile>?>(null) }
    var profilesLoading by remember { mutableStateOf(false) }
    val profileToast = com.nimaa.hidara.ui.components.LocalToast.current
    profiles?.let { list ->
        ProfilePickerDialog(
            profiles = list,
            onPick = { picked ->
                profiles = null
                if (!picked.selected) scope.launch {
                    val info = graph.ytm.useProfile(picked)
                    profileToast.showSnackbar(
                        if (info != null) context.getString(R.string.profile_now, info.name) else context.getString(R.string.profile_failed),
                    )
                }
            },
            onDismiss = { profiles = null },
        )
    }
    var importingSpotify by remember { mutableStateOf(false) }
    if (importingSpotify) com.nimaa.hidara.ui.library.SpotifyImportDialog(onDismiss = { importingSpotify = false })
    choosing?.let { (title, choices) ->
        IosMenu(
            onDismiss = { choosing = null },
            header = {
                Text(title, style = MaterialTheme.typography.titleSmall, color = hidara.fg1, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            },
            groups = listOf(choices.map { c -> MenuAction(c.label, if (c.selected) R.drawable.ph_check else 0, active = c.selected) { c.pick(); choosing = null } }),
        )
    }

    val wifiTitle = stringResource(R.string.set_quality_wifi)
    val mobileTitle = stringResource(R.string.set_quality_mobile)
    val downloadTitle = stringResource(R.string.set_quality_download)
    val lyricsTitle = stringResource(R.string.set_lyrics_source)
    val transitionTitle = stringResource(R.string.set_transition)
    val transitions = listOf(
        com.nimaa.hidara.data.Transition.Fade to stringResource(R.string.transition_fade),
        com.nimaa.hidara.data.Transition.Crossfade to stringResource(R.string.transition_crossfade),
        com.nimaa.hidara.data.Transition.AutoMix to stringResource(R.string.transition_automix),
    )
    val lyricsAuto = stringResource(R.string.lyrics_auto_all)
    val offLabel = stringResource(R.string.set_fade_off)
    val styleTitle = stringResource(R.string.set_player_style)
    val styles = listOf(
        "Full" to stringResource(R.string.player_style_full),
        "Card" to stringResource(R.string.player_style_card),
        "Vinyl" to stringResource(R.string.player_style_vinyl),
    )
    val styleNow = com.nimaa.hidara.ui.player.PlayerStyle.of(prefs.playerStyle).name

    val mine by graph.cloud.profile.collectAsState()
    TabPage(title = stringResource(R.string.title_settings), onBack = { nav.back() }, actions = {}) {
        // The hidara account: sign in, or the profile
        item(key = "hidara-account") {
            Spacer(Modifier.height(4.dp))
            GroupedSection {
                val me = mine
                if (me == null) {
                    GroupRow(
                        stringResource(R.string.acc_row_title), icon = R.drawable.ph_user_plus, iconColor = Tints.blue,
                        subtitle = stringResource(R.string.acc_row_body), chevron = true, divider = false, onClick = nav::account,
                    )
                } else {
                    Row(Modifier.fillMaxWidth().clickable(onClick = nav::profile).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(58.dp).clip(CircleShape).background(hidara.bg2), contentAlignment = Alignment.Center) {
                            val url = me.avatarUrl
                            if (url != null) AsyncImage(url, null, Modifier.size(58.dp)) else Text(me.name.take(1).uppercase(), style = MaterialTheme.typography.headlineSmall, color = hidara.fg1)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(me.name, style = MaterialTheme.typography.headlineSmall, color = hidara.fg0, maxLines = 1)
                            Text(me.email, style = MaterialTheme.typography.bodySmall, color = hidara.fg2, maxLines = 1)
                        }
                        Icon(painterResource(R.drawable.ph_caret_right), null, tint = hidara.fg3, modifier = Modifier.size(16.dp))
                    }
                }
            }
            GroupGap()
        }
        // YouTube Music
        item(key = "account") {
            GroupedSection(header = "YouTube Music") {
                if (signedIn == null) {
                    GroupRow(
                        stringResource(R.string.set_sign_in), icon = R.drawable.ph_user_circle_fill, iconColor = Tints.red,
                        subtitle = stringResource(R.string.set_account_signed_out_short), chevron = true, onClick = nav::signIn,
                    )
                    GroupRow(stringResource(R.string.import_link), icon = R.drawable.ph_playlist_fill, iconColor = Tints.pink, chevron = true, onClick = { importing = true })
                    GroupRow(stringResource(R.string.sp_title), icon = R.drawable.ph_list_plus, iconColor = Tints.teal, chevron = true, divider = false, onClick = { importingSpotify = true })
                } else {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(account?.photo, null, Modifier.size(58.dp).clip(CircleShape).background(hidara.bg2))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(account?.name.orEmpty(), style = MaterialTheme.typography.headlineSmall, color = hidara.fg0)
                            val status = when {
                                sync.syncing -> stringResource(R.string.set_syncing)
                                sync.problem != null -> sync.problem!!
                                sync.lastSync != null -> stringResource(R.string.set_synced, DateUtils.getRelativeTimeSpanString(sync.lastSync!!).toString().lowercase())
                                else -> account?.handle ?: "YouTube Music"
                            }
                            Text(status, style = MaterialTheme.typography.bodySmall, color = if (sync.problem != null) hidara.danger else hidara.fg2)
                        }
                    }
                    androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = hidara.line)
                    GroupRow(
                        stringResource(R.string.profile_switch), icon = R.drawable.ph_user_circle_fill, iconColor = Tints.indigo,
                        subtitle = stringResource(if (profilesLoading) R.string.profile_loading else R.string.profile_switch_body), chevron = true,
                        onClick = {
                            if (!profilesLoading) scope.launch {
                                profilesLoading = true
                                val list = runCatching { graph.ytm.profiles() }.getOrNull()
                                profilesLoading = false
                                when {
                                    list == null -> profileToast.showSnackbar(context.getString(R.string.profile_failed))
                                    list.size <= 1 -> profileToast.showSnackbar(context.getString(R.string.profile_only_one))
                                    else -> profiles = list
                                }
                            }
                        },
                    )
                    GroupRow(stringResource(R.string.set_sync_now), icon = R.drawable.ph_arrow_clockwise, iconColor = Tints.blue, divider = true, onClick = { scope.launch { graph.ytm.sync() } })
                    GroupRow(stringResource(R.string.set_report_plays), icon = R.drawable.ph_chart_bar_fill, iconColor = Tints.green, subtitle = stringResource(R.string.set_report_plays_body)) {
                        IosSwitch(prefs.ytmReportPlays, { v -> set { copy(ytmReportPlays = v) } })
                    }
                    GroupRow(stringResource(R.string.set_count_elsewhere), icon = R.drawable.ph_device_mobile_fill, iconColor = Tints.teal, subtitle = stringResource(R.string.set_count_elsewhere_body)) {
                        IosSwitch(prefs.ytmCountElsewhere, { v -> set { copy(ytmCountElsewhere = v) } })
                    }
                    GroupRow(stringResource(R.string.set_sync_likes), icon = R.drawable.ph_heart_fill, iconColor = Tints.pink, subtitle = stringResource(R.string.set_sync_likes_body)) {
                        IosSwitch(prefs.ytmSyncLikes, { v -> set { copy(ytmSyncLikes = v) } })
                    }
                    GroupRow(
                        stringResource(R.string.set_sign_out), titleColor = hidara.danger, divider = false,
                        onClick = { graph.ytm.signOut() },
                    )
                }
            }
            GroupGap()
        }

        // Spotify: the person's own library and Canvas
        item(key = "spotify") {
            val spotifyLinked by graph.spotifyAccount.linked.collectAsState()
            val spotifyMe by graph.spotifyAccount.me.collectAsState()
            GroupedSection(header = "Spotify", footer = stringResource(R.string.spl_footer)) {
                if (!spotifyLinked) {
                    GroupRow(
                        stringResource(R.string.spl_connect), icon = R.drawable.ph_list_plus, iconColor = Tints.green,
                        subtitle = stringResource(R.string.spl_connect_body), chevron = true, divider = false, onClick = nav::spotifySignIn,
                    )
                } else {
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        AsyncImage(spotifyMe?.photo, null, Modifier.size(58.dp).clip(CircleShape).background(hidara.bg2))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(spotifyMe?.name ?: "Spotify", style = MaterialTheme.typography.headlineSmall, color = hidara.fg0)
                            Text(stringResource(R.string.spl_connected), style = MaterialTheme.typography.bodySmall, color = hidara.fg2)
                        }
                    }
                    androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = hidara.line)
                    GroupRow(stringResource(R.string.spl_title), icon = R.drawable.ph_list_plus, iconColor = Tints.green, chevron = true, onClick = nav::spotify)
                    GroupRow(
                        stringResource(R.string.spl_disconnect), titleColor = hidara.danger, divider = false,
                        onClick = { graph.spotifyAccount.unlink() },
                    )
                }
            }
            GroupGap()
        }

        // Performance
        item(key = "performance") {
            GroupedSection(header = stringResource(R.string.set_performance), footer = stringResource(R.string.set_lite_footer)) {
                GroupRow(stringResource(R.string.set_lite), icon = R.drawable.ph_lightning_fill, iconColor = Tints.orange, subtitle = stringResource(R.string.set_lite_body), divider = false) {
                    IosSwitch(prefs.lowEnd, { v -> set { copy(lowEnd = v) } })
                }
            }
            GroupGap()
        }

        // Playback
        item(key = "playback") {
            GroupedSection(header = stringResource(R.string.set_playback)) {
                GroupRow(wifiTitle, icon = R.drawable.ph_waveform_fill, iconColor = Tints.blue, value = qualityName(prefs.qualityWifi), chevron = true,
                    onClick = { nav.quality(QualityFor.Wifi) })
                GroupRow(mobileTitle, icon = R.drawable.ph_waveform, iconColor = Tints.green, value = qualityName(prefs.qualityMobile), chevron = true,
                    onClick = { nav.quality(QualityFor.Mobile) })
                GroupRow(downloadTitle, icon = R.drawable.ph_download_simple_fill, iconColor = Tints.indigo, value = qualityName(prefs.downloadQuality), chevron = true,
                    onClick = { nav.quality(QualityFor.Download) })
                GroupRow(stringResource(R.string.set_level), icon = R.drawable.ph_sliders_horizontal_fill, iconColor = Tints.orange, subtitle = stringResource(R.string.set_level_body)) {
                    IosSwitch(prefs.levelVolume, { v -> set { copy(levelVolume = v) } })
                }
                GroupRow(
                    stringResource(R.string.set_fade), icon = R.drawable.ph_infinity_fill, iconColor = Tints.pink,
                    subtitle = stringResource(
                        when (prefs.transition) {
                            com.nimaa.hidara.data.Transition.Fade -> R.string.set_fade_body
                            com.nimaa.hidara.data.Transition.Crossfade -> R.string.set_crossfade_body
                            com.nimaa.hidara.data.Transition.AutoMix -> R.string.set_automix_body
                        },
                    ),
                    value = if (prefs.fadeSeconds == 0) stringResource(R.string.set_fade_off) else stringResource(R.string.set_fade_seconds, prefs.fadeSeconds),
                    divider = false,
                )
                com.nimaa.hidara.ui.components.IosSlider(
                    value = prefs.fadeSeconds.toFloat(),
                    onValueChange = { v -> set { copy(fadeSeconds = v.toInt()) } },
                    valueRange = 0f..12f,
                    steps = 11,
                                        modifier = Modifier.padding(start = 59.dp, end = 16.dp),
                )
                if (prefs.fadeSeconds > 0) {
                    androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 59.dp), thickness = 0.5.dp, color = hidara.line)
                    GroupRow(
                        transitionTitle, icon = R.drawable.ph_waveform_fill, iconColor = Tints.indigo,
                        value = transitions.first { it.first == prefs.transition }.second, chevron = true, divider = false,
                        onClick = { choosing = transitionTitle to transitions.map { (t, label) -> Choice(label, prefs.transition == t) { set { copy(transition = t) } } } },
                    )
                }
                androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 59.dp), thickness = 0.5.dp, color = hidara.line)
                GroupRow(stringResource(R.string.set_autoplay), icon = R.drawable.ph_radio_fill, iconColor = Tints.red, subtitle = stringResource(R.string.set_autoplay_body)) {
                    IosSwitch(prefs.autoplay, { v -> set { copy(autoplay = v) } })
                }
                GroupRow(stringResource(R.string.set_skip_silence), icon = R.drawable.ph_skip_forward_fill, iconColor = Tints.grey, subtitle = stringResource(R.string.set_skip_silence_body), divider = false) {
                    IosSwitch(prefs.skipSilence, { v -> set { copy(skipSilence = v) } })
                }
            }
            GroupGap()
        }

        // Sound
        item(key = "sound") {
            GroupedSection(header = stringResource(R.string.set_sound)) {
                GroupRow(stringResource(R.string.set_equalizer), icon = R.drawable.ph_equalizer_fill, iconColor = Tints.indigo, subtitle = stringResource(R.string.set_equalizer_body), chevron = true, onClick = nav::effects)
                GroupRow(stringResource(R.string.set_hires), icon = R.drawable.ph_waveform_fill, iconColor = Tints.green, subtitle = stringResource(R.string.set_hires_body)) {
                    IosSwitch(prefs.hiResOutput, { v -> set { copy(hiResOutput = v) } })
                }
                GroupRow(stringResource(R.string.set_haptics), icon = R.drawable.ph_headphones_fill, iconColor = Tints.teal, subtitle = stringResource(R.string.set_haptics_body)) {
                    IosSwitch(prefs.haptics, { v -> set { copy(haptics = v) } })
                }
                GroupRow(stringResource(R.string.set_pulse), icon = R.drawable.ph_vinyl_record_fill, iconColor = Tints.orange, divider = false) {
                    IosSwitch(prefs.bassPulse, { v -> set { copy(bassPulse = v) } })
                }
            }
            GroupGap()
        }

        // Lyrics and look
        item(key = "appearance") {
            val appearanceTitle = stringResource(R.string.set_appearance)
            val modes = listOf(
                "dark" to stringResource(R.string.set_appearance_dark),
                "light" to stringResource(R.string.set_appearance_light),
                "system" to stringResource(R.string.set_appearance_system),
            )
            GroupedSection(header = appearanceTitle) {
                GroupRow(
                    appearanceTitle, icon = R.drawable.ph_palette_fill, iconColor = Tints.indigo,
                    value = modes.firstOrNull { it.first == prefs.appearance }?.second, chevron = true,
                    onClick = { choosing = appearanceTitle to modes.map { (v, label) -> Choice(label, prefs.appearance == v) { set { copy(appearance = v) } } } },
                )
                AccentRow(prefs.accentColor) { argb -> set { copy(accentColor = argb) } }
            }
            GroupGap()
        }
        item(key = "look") {
            GroupedSection(header = stringResource(R.string.set_lyrics_and_look), footer = stringResource(R.string.set_lyrics_footer)) {
                GroupRow(
                    lyricsTitle, icon = R.drawable.ph_quotes_fill, iconColor = Tints.pink,
                    value = if (prefs.lyricsSource == LyricsSource.Auto) stringResource(R.string.lyrics_auto) else prefs.lyricsSource.label,
                    chevron = true,
                    onClick = {
                        choosing = lyricsTitle to LyricsSource.entries.map { s ->
                            Choice(if (s == LyricsSource.Auto) lyricsAuto else s.label, prefs.lyricsSource == s) { set { copy(lyricsSource = s) } }
                        }
                    },
                )
                val translateTitle = stringResource(R.string.lyrics_translate)
                val target = com.nimaa.hidara.ui.player.translateTarget(prefs)
                GroupRow(
                    translateTitle, icon = R.drawable.ph_translate_fill, iconColor = Tints.indigo,
                    subtitle = stringResource(R.string.lyrics_translate_body),
                    value = if (!prefs.lyricsTranslate) stringResource(R.string.set_fade_off)
                    else com.nimaa.hidara.ui.player.LyricLanguages.firstOrNull { it.first == target }?.second ?: target,
                    chevron = true,
                    onClick = {
                        choosing = translateTitle to (
                            listOf(Choice(offLabel, !prefs.lyricsTranslate) { set { copy(lyricsTranslate = false) } }) +
                                com.nimaa.hidara.ui.player.LyricLanguages.map { (code, name) ->
                                    Choice(name, prefs.lyricsTranslate && target == code) { set { copy(lyricsTranslate = true, lyricsTranslateTo = code) } }
                                }
                            )
                    },
                )
                GroupRow(
                    stringResource(R.string.lyrics_romanise), icon = R.drawable.ph_quotes_fill, iconColor = Tints.orange,
                    subtitle = stringResource(R.string.lyrics_romanise_body),
                ) { IosSwitch(prefs.lyricsRomanise, { v -> set { copy(lyricsRomanise = v) } }) }
                GroupRow(
                    styleTitle, icon = R.drawable.ph_disc_fill, iconColor = Tints.grey,
                    value = styles.firstOrNull { it.first == styleNow }?.second, chevron = true,
                    onClick = { choosing = styleTitle to styles.map { (v, label) -> Choice(label, styleNow == v) { set { copy(playerStyle = v) } } } },
                )
                GroupRow(stringResource(R.string.set_motion_covers), icon = R.drawable.ph_play_circle_fill, iconColor = Tints.pink, subtitle = stringResource(R.string.set_motion_covers_body)) {
                    IosSwitch(prefs.motionCovers && !prefs.lowEnd, { v -> set { copy(motionCovers = v, lowEnd = if (v) false else lowEnd) } })
                }
                GroupRow(stringResource(R.string.set_cover_colors), icon = R.drawable.ph_palette_fill, iconColor = Tints.orange, subtitle = stringResource(R.string.set_cover_colors_body), divider = false) {
                    IosSwitch(prefs.coverColors, { v -> set { copy(coverColors = v) } })
                }
            }
            GroupGap()
        }

        // Storage
        // Scrobbling
        item(key = "scrobble") {
            ScrobbleSection()
            GroupGap()
        }

        item(key = "storage") {
            val bytes by graph.downloads.bytes.collectAsState(0L)
            val songs by graph.downloads.songs.collectAsState(emptyList())
            var confirming by remember { mutableStateOf(false) }
            if (confirming) {
                AlertDialog(
                    onDismissRequest = { confirming = false },
                    containerColor = hidara.bg1,
                    text = { Text(stringResource(R.string.set_downloads_confirm, songs.size), style = MaterialTheme.typography.bodyMedium) },
                    confirmButton = {
                        TextButton(onClick = {
                            confirming = false
                            scope.launch { graph.downloads.removeAll() }
                        }) { Text(stringResource(R.string.set_downloads_clear), color = hidara.danger) }
                    },
                    dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.cancel), color = hidara.fg1) } },
                )
            }
            GroupedSection(header = stringResource(R.string.set_storage), footer = stringResource(R.string.downloads_private)) {
                GroupRow(
                    stringResource(R.string.set_cache), icon = R.drawable.ph_hard_drives_fill, iconColor = Tints.grey,
                    value = Formatter.formatShortFileSize(context, cache),
                )
                GroupRow(stringResource(R.string.set_clear_cache), titleColor = hidara.accent, onClick = { graph.clearAudioCache(); cache = graph.audioCacheBytes() })
                GroupRow(
                    stringResource(R.string.set_smart_downloads), icon = R.drawable.ph_heart_fill, iconColor = Tints.pink,
                    subtitle = stringResource(R.string.set_smart_downloads_body),
                ) { IosSwitch(prefs.autoDownloadLiked, { v -> set { copy(autoDownloadLiked = v) } }) }
                GroupRow(
                    stringResource(R.string.set_downloads), icon = R.drawable.ph_download_simple_fill, iconColor = Tints.blue,
                    subtitle = pluralStringResource(R.plurals.set_downloads_body, songs.size, Formatter.formatShortFileSize(context, bytes), songs.size),
                    divider = songs.isNotEmpty(),
                )
                if (songs.isNotEmpty()) GroupRow(stringResource(R.string.set_downloads_clear), titleColor = hidara.danger, divider = false, onClick = { confirming = true })
            }
            GroupGap()
        }

        // Updates: only the website APK updates itself
        if (graph.updater.enabled) {
            item(key = "updates") {
                GroupedSection(header = stringResource(R.string.set_updates)) {
                    UpdateCard()
                    androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = hidara.line)
                    GroupRow(stringResource(R.string.update_auto), subtitle = stringResource(R.string.update_auto_body), divider = false) {
                        IosSwitch(prefs.autoUpdate, { v -> set { copy(autoUpdate = v) } })
                    }
                }
                GroupGap()
            }
        }

        // About
        item(key = "about") {
            GroupedSection(header = stringResource(R.string.about)) {
                AboutCard()
                androidx.compose.material3.HorizontalDivider(Modifier.padding(start = 16.dp), thickness = 0.5.dp, color = hidara.line)
                GroupRow(stringResource(R.string.about_version_row), value = com.nimaa.hidara.data.update.currentVersionLabel)
                GroupRow(stringResource(R.string.licenses_title), chevron = true, onClick = nav::licenses)
                val links = androidx.compose.ui.platform.LocalUriHandler.current
                GroupRow(stringResource(R.string.legal_privacy), chevron = true, onClick = { runCatching { links.openUri(PRIVACY_URL) } })
                GroupRow(stringResource(R.string.legal_terms), chevron = true, onClick = { runCatching { links.openUri(TERMS_URL) } })
                GroupRow(stringResource(R.string.legal_contact), subtitle = stringResource(R.string.legal_contact_body, CONTACT_EMAIL), divider = false, onClick = {
                    runCatching { links.openUri("mailto:$CONTACT_EMAIL") }
                })
            }
        }
    }
}

const val PRIVACY_URL = "https://hidara.pages.dev/privacy"
const val TERMS_URL = "https://hidara.pages.dev/terms"
const val CONTACT_EMAIL = "tnduenox@gmail.com"

/** One small line under a form, "By making an account you agree to the Terms and the Privacy page", both links. */
@Composable
fun LegalLinks(lead: String, modifier: Modifier = Modifier) {
    val links = androidx.compose.ui.platform.LocalUriHandler.current
    val terms = stringResource(R.string.legal_terms)
    val privacy = stringResource(R.string.legal_privacy)
    val text = androidx.compose.ui.text.buildAnnotatedString {
        append(lead)
        append(" ")
        withLink(androidx.compose.ui.text.LinkAnnotation.Url(TERMS_URL, androidx.compose.ui.text.TextLinkStyles(androidx.compose.ui.text.SpanStyle(color = hidara.accent)))) { append(terms) }
        append(" · ")
        withLink(androidx.compose.ui.text.LinkAnnotation.Url(PRIVACY_URL, androidx.compose.ui.text.TextLinkStyles(androidx.compose.ui.text.SpanStyle(color = hidara.accent)))) { append(privacy) }
    }
    Text(
        text, style = MaterialTheme.typography.bodySmall, color = hidara.fg2,
        textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = modifier.fillMaxWidth(),
    )
}

/** A rounded grey card for a group of controls (the sound effects). */
@Composable
fun Card(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(12.dp))
            .background(hidara.bg1)
            .then(modifier)
            .padding(16.dp),
    ) { content() }
}

@Composable
fun sliderColors() = SliderDefaults.colors(
    thumbColor = Color.White, activeTrackColor = hidara.accent, inactiveTrackColor = hidara.bg3,
    activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent,
)

/** The credit, as on desktop: NiMAA, and the alias while it's held. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AboutCard() {
    var alias by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    Column(Modifier.fillMaxWidth().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Mark(size = 30.dp)
            Spacer(Modifier.width(10.dp))
            Wordmark()
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = "file:///android_asset/nimaa.jpg",
                contentDescription = null,
                modifier = Modifier.size(48.dp).clip(CircleShape).background(hidara.bg2),
            )
            Spacer(Modifier.width(14.dp))
            Column {
                Text(
                    stringResource(R.string.about_made_by, if (alias) "dr.v0id" else "NiMAA"),
                    style = MaterialTheme.typography.titleMedium,
                    color = hidara.fg0,
                    modifier = Modifier.combinedClickable(
                        onClick = {},
                        onLongClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            alias = !alias
                        },
                    ),
                )
                Text(stringResource(R.string.about_for), style = MaterialTheme.typography.bodySmall, color = hidara.fg1)
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.about_place), style = MaterialTheme.typography.bodySmall, color = hidara.fg2)
    }
}

/** Settings › About › Open-source licenses: what hidara is built with, and under which license. */
@Composable
fun LicensesScreen() {
    val nav = LocalNav.current
    val parts = listOf(
        "NewPipe Extractor" to "GPL-3.0",
        "AndroidX Media3, Jetpack Compose, Room, WorkManager, DataStore, WebKit" to "Apache-2.0",
        "OkHttp" to "Apache-2.0",
        "Coil" to "Apache-2.0",
        "Kotlin, kotlinx.coroutines, kotlinx.serialization" to "Apache-2.0",
        "Reorderable" to "Apache-2.0",
        "Phosphor icons" to "MIT",
        "Figtree, Unbounded" to "SIL OFL 1.1",
    )
    TabPage(title = stringResource(R.string.licenses_title), onBack = { nav.back() }, actions = {}) {
        item {
            Text(
                stringResource(R.string.licenses_note), style = MaterialTheme.typography.bodySmall, color = hidara.fg2,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
            )
            GroupedSection {
                parts.forEachIndexed { i, (name, license) -> GroupRow(name, value = license, divider = i < parts.lastIndex) }
            }
            Text(
                stringResource(R.string.licenses_lyrics), style = MaterialTheme.typography.bodySmall, color = hidara.fg2,
                modifier = Modifier.padding(horizontal = 32.dp, vertical = 12.dp),
            )
        }
    }
}


/** The app's tint: hidara's orange first, then the others; the chosen one is ringed. */
@Composable
private fun AccentRow(current: Int, onPick: (Int) -> Unit) {
    val now = if (current == 0) HidaraColors.EMBER.toArgb() else current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(stringResource(R.string.set_accent), style = MaterialTheme.typography.bodyLarge, color = hidara.fg0)
        Text(stringResource(R.string.set_accent_body), style = MaterialTheme.typography.bodySmall, color = hidara.fg2, modifier = Modifier.padding(top = 2.dp))
        Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((i, c) in HidaraColors.ACCENTS.withIndex()) {
                val chosen = c.toArgb() == now
                Box(
                    Modifier.size(34.dp).clip(CircleShape)
                        .border(if (chosen) 2.dp else 0.dp, if (chosen) hidara.fg0 else Color.Transparent, CircleShape)
                        .padding(if (chosen) 4.dp else 0.dp).clip(CircleShape).background(c)
                        .semantics { contentDescription = "Colour ${i + 1}" + if (chosen) ", chosen" else "" }
                        .bounceClick(scale = 0.9f) { onPick(if (i == 0) 0 else c.toArgb()) },
                )
            }
        }
    }
}
