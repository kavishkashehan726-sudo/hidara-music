package com.nimaa.hidara

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.Nav
import com.nimaa.hidara.ui.library.LibraryScreen
import com.nimaa.hidara.ui.onboarding.Welcome
import com.nimaa.hidara.ui.settings.SettingsScreen
import com.nimaa.hidara.ui.theme.HidaraTheme
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nimaa.hidara.ui.player.SoundControls
import com.nimaa.hidara.ui.theme.hidara
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders the screens that need no network on the JVM (no emulator needed).
 * `gradlew recordRoborazziDebug` writes the PNGs to app/build/screenshots.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class ShellScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    private fun shot(name: String) = compose.onRoot().captureRoboImage("build/screenshots/$name.png")

    @Composable
    private fun Frame(content: @Composable () -> Unit) {
        val controller = rememberNavController()
        HidaraTheme {
            CompositionLocalProvider(LocalNav provides Nav(controller) {}) { content() }
        }
    }

    @Test
    fun firstRun() {
        compose.setContent { Frame { Welcome(onDone = {}) } }
        compose.mainClock.advanceTimeBy(2_000)
        shot("1-welcome")
        compose.onNodeWithText("Next").performClick()
        compose.mainClock.advanceTimeBy(1_000)
        shot("2-maker")
        compose.onNodeWithText("Next").performClick()
        compose.mainClock.advanceTimeBy(1_000)
        shot("3-permissions")
    }

    @Test
    fun libraryAndSettings() {
        compose.setContent { Frame { LibraryScreen() } }
        shot("4-library")
    }

    @Test
    fun settings() {
        compose.setContent { Frame { SettingsScreen() } }
        shot("5-settings")
    }

    @Test
    fun soundPanel() {
        compose.setContent {
            Frame {
                Column(Modifier.fillMaxSize().background(hidara.bg1).padding(top = 16.dp)) { SoundControls() }
            }
        }
        // The 8D preset turns it on and opens its page
        compose.onAllNodesWithText("8D").onFirst().performClick()
        compose.mainClock.advanceTimeBy(500)
        shot("6-sound-8d")
        compose.onNodeWithText("Tune").performClick()
        compose.mainClock.advanceTimeBy(500)
        shot("7-sound-tune")
        compose.onNodeWithText("Equalizer").performClick()
        compose.mainClock.advanceTimeBy(500)
        shot("8-sound-eq")
    }
}
