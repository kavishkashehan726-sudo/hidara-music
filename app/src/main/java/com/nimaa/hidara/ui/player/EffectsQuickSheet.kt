package com.nimaa.hidara.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.nimaa.hidara.R
import com.nimaa.hidara.graph
import com.nimaa.hidara.player.FxPreset
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.components.IosMenu
import com.nimaa.hidara.ui.components.MenuAction
import com.nimaa.hidara.ui.components.MenuHeader

/**
 * Sound effects from Now Playing: switch them off, or pick a preset in one tap, without leaving the
 * song. "Fine-tune" goes on to the full equaliser and knobs.
 */
@Composable
fun EffectsQuickSheet(onDismiss: () -> Unit) {
    val graph = LocalContext.current.graph
    val nav = LocalNav.current
    val sheet = LocalPlayerSheet.current
    val prefs by graph.settings.prefs.collectAsState()
    val presets = FxPreset.entries.filter { it != FxPreset.Flat }
    val choices = buildList {
        add(
            MenuAction(stringResource(R.string.fx_off), if (!prefs.fxOn) R.drawable.ph_check else 0, active = !prefs.fxOn) {
                graph.settings.update { copy(fxOn = false) }
                onDismiss()
            },
        )
        presets.forEach { preset ->
            val on = prefs.fxOn && prefs.fxPreset == preset.label
            add(
                MenuAction(preset.label, if (on) R.drawable.ph_check else 0, active = on) {
                    graph.settings.update { copy(fx = preset.settings.encode(), fxPreset = preset.label, fxOn = true) }
                    onDismiss()
                },
            )
        }
    }
    IosMenu(
        onDismiss = onDismiss,
        header = { MenuHeader(null, stringResource(R.string.fx_title), if (prefs.fxOn) prefs.fxPreset else stringResource(R.string.fx_off)) },
        groups = listOf(
            choices,
            listOf(
                MenuAction(stringResource(R.string.fx_fine_tune), R.drawable.ph_sliders_horizontal) {
                    onDismiss()
                    sheet?.close()
                    nav.effects()
                },
            ),
        ),
    )
}
