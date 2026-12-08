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
        setContent {
            val prefs by graph.settings.prefs.collectAsState()
            HidaraTheme(if (prefs.pureBlack) HidaraColors.PureBlack else HidaraColors()) {
                HidaraShell()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        Incoming.value = intent
    }
}
