package com.nimaa.hidara.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nimaa.hidara.R
import com.nimaa.hidara.data.Prefs
import com.nimaa.hidara.graph
import com.nimaa.hidara.player.FxPreset
import com.nimaa.hidara.player.FxProcessor
import com.nimaa.hidara.player.FxSettings
import com.nimaa.hidara.ui.components.PageGutter
import com.nimaa.hidara.ui.components.PageTitle
import com.nimaa.hidara.ui.components.bleedGutter
import com.nimaa.hidara.ui.theme.hidara
import kotlin.math.roundToInt

/** The sound effects page, from Settings. */
@Composable
fun EffectsScreen() {
    val nav = com.nimaa.hidara.ui.LocalNav.current
    com.nimaa.hidara.ui.components.TabPage(title = stringResource(R.string.title_effects), onBack = { nav.back() }, actions = {}) {
        item {
            Spacer(Modifier.height(8.dp))
            EffectsControls()
        }
    }
}

/** The same controls over Now Playing, so the change is heard while it's made. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EffectsSheet(onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = hidara.bg1, dragHandle = { com.nimaa.hidara.ui.components.SheetGrabber() }) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            EffectsControls()
        }
    }
}

/**
 * The desktop's sound panel, control for control: presets, a 10-band
 * equalizer, slowed or sped up (pitch follows, like a record), speed with
 * the pitch kept, pitch, reverb, bass and drive. Android adds stereo width.
 * Moving anything makes the preset "Custom" and switches effects on.
 */
@Composable
fun EffectsControls() {
    val graph = LocalContext.current.graph
    val prefs by graph.settings.prefs.collectAsState()
    val fx = FxSettings.decode(prefs.fx)
    fun change(next: FxSettings) = graph.settings.update { copy(fx = next.encode(), fxPreset = "Custom", fxOn = true) }
    fun set(change: Prefs.() -> Prefs) = graph.settings.update(change)

    Column(Modifier.padding(horizontal = PageGutter), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.fx_on), style = MaterialTheme.typography.titleMedium, color = hidara.fg0, modifier = Modifier.weight(1f))
                TextButton(onClick = { set { copy(fx = FxSettings.FLAT.encode(), fxPreset = FxPreset.Flat.label) } }) {
                    Text(stringResource(R.string.fx_reset), color = hidara.fg1)
                }
                Switch(
                    checked = prefs.fxOn,
                    onCheckedChange = { on -> set { copy(fxOn = on) } },
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = hidara.fg0, checkedThumbColor = hidara.bg0,
                        uncheckedTrackColor = hidara.bg2, uncheckedThumbColor = hidara.fg2, uncheckedBorderColor = hidara.bg3,
                    ),
                )
            }
        }
        Text(stringResource(R.string.fx_presets), style = MaterialTheme.typography.titleMedium, color = hidara.fg1)
        LazyRow(
            Modifier.bleedGutter(),
            contentPadding = PaddingValues(horizontal = PageGutter),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(FxPreset.entries) { preset ->
                val selected = prefs.fxOn && prefs.fxPreset == preset.label
                FilterChip(
                    selected = selected,
                    onClick = { set { copy(fx = preset.settings.encode(), fxPreset = preset.label, fxOn = true) } },
                    label = { Text(preset.label, style = MaterialTheme.typography.labelLarge) },
                    shape = CircleShape,
                    border = FilterChipDefaults.filterChipBorder(true, selected, Color.Transparent, Color.Transparent),
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = hidara.bg2, labelColor = hidara.fg1,
                        selectedContainerColor = hidara.fg0, selectedLabelColor = hidara.bg0,
                    ),
                )
            }
        }
        Card {
            Knob(stringResource(R.string.fx_rate), fx.rate, 0.5f..1.5f, stringResource(R.string.fx_rate_value, "%.2f".format(fx.rate))) {
                change(fx.copy(rate = (it * 100).roundToInt() / 100f))
            }
            Knob(stringResource(R.string.fx_speed), fx.speed, 0.5f..2f, stringResource(R.string.fx_speed_value, "%.2f".format(fx.speed))) {
                change(fx.copy(speed = (it * 20).roundToInt() / 20f))
            }
            Knob(
                stringResource(R.string.fx_pitch), fx.pitch, -12f..12f,
                stringResource(R.string.fx_pitch_value, (if (fx.pitch > 0) "+" else "") + fx.pitch.roundToInt()),
            ) { change(fx.copy(pitch = it.roundToInt().toFloat())) }
            Knob(stringResource(R.string.fx_reverb), fx.reverb, 0f..1f, stringResource(R.string.fx_percent, (fx.reverb * 100).roundToInt())) {
                change(fx.copy(reverb = (it * 100).roundToInt() / 100f))
            }
            Knob(stringResource(R.string.fx_bass), fx.bass, 0f..15f, stringResource(R.string.fx_bass_value, "%.1f".format(fx.bass))) {
                change(fx.copy(bass = (it * 2).roundToInt() / 2f))
            }
            Knob(stringResource(R.string.fx_drive), fx.drive, 0f..1f, stringResource(R.string.fx_percent, (fx.drive * 100).roundToInt())) {
                change(fx.copy(drive = (it * 100).roundToInt() / 100f))
            }
            Knob(stringResource(R.string.fx_space), fx.space, 0f..1f, stringResource(R.string.fx_percent, (fx.space * 100).roundToInt())) {
                change(fx.copy(space = (it * 100).roundToInt() / 100f))
            }
            Knob(stringResource(R.string.fx_widen), prefs.widen / 100f, 0f..1f, stringResource(R.string.fx_percent, prefs.widen)) {
                set { copy(widen = (it * 100).roundToInt()) }
            }
        }
        Text(stringResource(R.string.fx_equalizer), style = MaterialTheme.typography.titleMedium, color = hidara.fg1)
        Card {
            FxProcessor.BANDS.forEachIndexed { band, hz ->
                val gain = fx.eq.getOrElse(band) { 0f }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (hz >= 1000) stringResource(R.string.eq_khz, "%.1f".format(hz / 1000f).removeSuffix(".0")) else stringResource(R.string.eq_hz, hz),
                        style = MaterialTheme.typography.bodySmall, color = hidara.fg1, modifier = Modifier.width(40.dp),
                    )
                    com.nimaa.hidara.ui.components.IosSlider(
                        value = gain,
                        onValueChange = { v ->
                            change(fx.copy(eq = fx.eq.toMutableList().also { it[band] = v.roundToInt().toFloat() }))
                        },
                        valueRange = -12f..12f,
                                                modifier = Modifier.weight(1f),
                    )
                    Text(
                        (if (gain > 0) "+" else "") + gain.roundToInt(), style = MaterialTheme.typography.bodySmall, color = hidara.fg2,
                        modifier = Modifier.width(32.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Knob(label: String, value: Float, range: ClosedFloatingPointRange<Float>, shown: String, onChange: (Float) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.titleMedium, color = hidara.fg0, modifier = Modifier.weight(1f))
            Text(shown, style = MaterialTheme.typography.bodySmall, color = hidara.fg1)
        }
        com.nimaa.hidara.ui.components.IosSlider(value = value.coerceIn(range), onValueChange = onChange, valueRange = range)
    }
}
