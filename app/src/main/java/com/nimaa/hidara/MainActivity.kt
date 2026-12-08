package com.nimaa.hidara

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.LaunchedEffect
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.nimaa.hidara.ui.shell.HidaraShell
import com.nimaa.hidara.ui.shell.Incoming
import com.nimaa.hidara.ui.theme.HidaraColors
import com.nimaa.hidara.ui.theme.HidaraTheme

class MainActivity : ComponentActivity() {
    companion object {
        /** Set by the playback notification: open straight to Now Playing. */
        const val OPEN_PLAYER = "open_player"

        /** Set by the update notification: install the new version. */
        const val OPEN_UPDATE = "open_update"

        /** Set by a chat notification: open that chat ("dm:…" or "ch:…"). */
        const val OPEN_CONV = "open_conv"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        // Hold the splash until the settings are read, so the right first screen shows
        splash.setKeepOnScreenCondition { !graph.settings.ready.value }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) Incoming.value = intent
        graph.updater.start()
        if (!graph.updater.enabled) graph.hold.watchAlone()
        setContent {
            val prefs by graph.settings.prefs.collectAsState()
            // Dark (the default), light, or as the phone is; and the tint the person picked
            val light = when (prefs.appearance) {
                "light" -> true
                "system" -> !androidx.compose.foundation.isSystemInDarkTheme()
                else -> false
            }
            val accent = prefs.accentColor.takeIf { it != 0 }?.let { androidx.compose.ui.graphics.Color(it) }
            val colors = remember(light, accent) { if (light) HidaraColors.light(accent) else HidaraColors.dark(accent) }
            // Status and navigation bar icons: dark on the light pages
            LaunchedEffect(light) {
                val style = if (light) SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT) else SystemBarStyle.dark(Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            val held by graph.hold.active.collectAsState()
            HidaraTheme(colors) {
                val hold = held
                if (hold != null) com.nimaa.hidara.ui.shell.HoldScreen(hold) else HidaraShell()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Incoming.value = intent
    }
}
