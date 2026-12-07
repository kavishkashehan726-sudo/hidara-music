package com.nimaa.hidara.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nimaa.hidara.R
import com.nimaa.hidara.ui.player.SoundControls

/** The sound effects page, from Settings: the same panel as the sheet over Now Playing. */
@Composable
fun EffectsScreen() {
    val nav = com.nimaa.hidara.ui.LocalNav.current
    com.nimaa.hidara.ui.components.TabPage(title = stringResource(R.string.title_effects), onBack = { nav.back() }, actions = {}) {
        item {
            Spacer(Modifier.height(8.dp))
            SoundControls(scroll = false)
            Spacer(Modifier.height(24.dp))
        }
    }
}
