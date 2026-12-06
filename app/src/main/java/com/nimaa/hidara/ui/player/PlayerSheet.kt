package com.nimaa.hidara.ui.player

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Where Now Playing stands, and how it moves. [offset] is how far it is pulled
 * down, as a share of the screen: 0 is open, 1 is closed. A tap opens it on a
 * spring with no bounce that leaves briskly and settles slowly; a finger on
 * the mini player or the player itself moves it directly, and letting go
 * finishes the move whichever way it was going.
 */
@Stable
class PlayerSheetState internal constructor(private val scope: CoroutineScope) {
    internal val position = Animatable(1f)

    /** 0 open, 1 closed. */
    val offset: Float get() = position.value

    /** Anything of the player is on screen. */
    val visible: Boolean get() = position.value < 0.999f

    /** Set while it's open or opening, for back handling and the status bar. */
    var target by mutableStateOf(1f)
        private set

    /** Screen height in pixels, set by the sheet as it's laid out. */
    var height = 1f

    fun open() {
        target = 0f
        scope.launch { position.animateTo(0f, Motion) }
    }

    fun close() {
        target = 1f
        scope.launch { position.animateTo(1f, Motion) }
    }

    /**
     * The system's back gesture, mid-swipe: the player follows it, part of the way down, as [progress] (0 to 1)
     * runs. Finishing the gesture calls [close]; cancelling it calls [open], and the spring does the rest.
     */
    suspend fun scrub(progress: Float) {
        position.snapTo((progress * 0.4f).coerceIn(0f, 0.4f))
    }

    /** A finger moved it by [dy] pixels (down is positive). */
    fun dragBy(dy: Float) {
        scope.launch { position.snapTo((position.value + dy / height).coerceIn(0f, 1f)) }
    }

    /** The finger let go at [velocity] pixels a second: finish toward open or closed. */
    fun release(velocity: Float) {
        val shut = when {
            velocity > 900f -> true
            velocity < -900f -> false
            else -> position.value > if (target == 0f) 0.22f else 0.78f
        }
        if (shut) close() else open()
    }

    private companion object {
        val Motion = spring<Float>(dampingRatio = 1f, stiffness = Spring.StiffnessLow)
    }
}

@Composable
fun rememberPlayerSheet(): PlayerSheetState {
    val scope = rememberCoroutineScope()
    return remember { PlayerSheetState(scope) }
}

/** Where the mini player's cover is on screen, for Now Playing's cover to fly to and from. */
@Stable
class PlayerDock {
    var rect by mutableStateOf<Rect?>(null)
}

val LocalPlayerDock = staticCompositionLocalOf { PlayerDock() }
val LocalPlayerSheet = staticCompositionLocalOf<PlayerSheetState?> { null }
