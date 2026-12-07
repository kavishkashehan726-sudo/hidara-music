package com.nimaa.hidara.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.Prefs
import com.nimaa.hidara.data.stream.StreamQuality
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.components.GroupRow
import com.nimaa.hidara.ui.components.GroupedSection
import com.nimaa.hidara.ui.components.TabPage
import com.nimaa.hidara.ui.theme.hidara

/** Which of the three quality settings a page is choosing. */
enum class QualityFor(val route: String) {
    Wifi("wifi"),
    Mobile("mobile"),
    Download("download"),
    ;

    fun read(prefs: Prefs): StreamQuality = when (this) {
        Wifi -> prefs.qualityWifi
        Mobile -> prefs.qualityMobile
        Download -> prefs.downloadQuality
    }

    fun write(prefs: Prefs, quality: StreamQuality): Prefs = when (this) {
        Wifi -> prefs.copy(qualityWifi = quality)
        Mobile -> prefs.copy(qualityMobile = quality)
        Download -> prefs.copy(downloadQuality = quality)
    }

    companion object {
        fun of(route: String?): QualityFor = entries.firstOrNull { it.route == route } ?: Wifi
    }
}

@Composable
fun qualityName(quality: StreamQuality): String = stringResource(
    when (quality) {
        StreamQuality.Max -> R.string.quality_max
        StreamQuality.High -> R.string.quality_high
        StreamQuality.Medium -> R.string.quality_medium
        StreamQuality.Low -> R.string.quality_low
    },
)

/** What a quality gets you, and what it costs: per hour when streaming, per song when kept. */
@Composable
private fun qualityDetail(quality: StreamQuality, perSong: Boolean): String {
    val what = stringResource(
        when (quality) {
            StreamQuality.Max -> R.string.quality_max_body
            StreamQuality.High -> R.string.quality_high_body
            StreamQuality.Medium -> R.string.quality_medium_body
            StreamQuality.Low -> R.string.quality_low_body
        },
    )
    val megabytes = quality.megabytesPerHour
    val cost = if (perSong) {
        // A four-minute song, to the nearest megabyte
        stringResource(R.string.quality_per_song, maxOf(1, Math.round(megabytes / 15f)))
    } else {
        stringResource(if (quality == StreamQuality.Max) R.string.quality_per_hour_up_to else R.string.quality_per_hour, megabytes)
    }
    return "$what · $cost"
}

/**
 * One connection's quality: four choices, most data first, each saying what it plays and what
 * it costs. The one in use carries the tick.
 */
@Composable
fun QualityScreen(which: QualityFor) {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val prefs by graph.settings.prefs.collectAsState()
    val chosen = which.read(prefs)
    val title = stringResource(
        when (which) {
            QualityFor.Wifi -> R.string.quality_on_wifi
            QualityFor.Mobile -> R.string.quality_on_mobile
            QualityFor.Download -> R.string.set_quality_download
        },
    )
    val footer = stringResource(
        when (which) {
            QualityFor.Wifi -> R.string.quality_while_wifi
            QualityFor.Mobile -> R.string.quality_while_mobile
            QualityFor.Download -> R.string.quality_for_downloads
        },
    )
    TabPage(title = title, onBack = { nav.back() }, actions = {}) {
        item(key = "choices") {
            GroupedSection(footer = footer) {
                val all = StreamQuality.entries
                all.forEachIndexed { i, quality ->
                    GroupRow(
                        title = qualityName(quality),
                        subtitle = qualityDetail(quality, perSong = which == QualityFor.Download),
                        divider = i < all.lastIndex,
                        onClick = { graph.settings.update { which.write(this, quality) } },
                    ) {
                        if (quality == chosen) {
                            Icon(painterResource(R.drawable.ph_check), null, tint = hidara.fg0, modifier = Modifier.padding(start = 12.dp).size(20.dp))
                        }
                    }
                }
            }
        }
    }
}
