package com.nimaa.hidara.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavHostController
import kotlinx.coroutines.CancellationException

/** Where a screen can send the person. */
class Nav(private val controller: NavHostController, private val onOpenPlayer: () -> Unit) {
    fun album(id: String) = controller.navigate("album/$id")
    fun artist(id: String) = controller.navigate("artist/$id")
    fun playlist(id: String) = controller.navigate("playlist/$id")
    fun mix(id: String) = controller.navigate("mix/$id")
    fun licenses() = controller.navigate("licenses")
    fun liked() = controller.navigate("liked")
    fun localPlaylist(id: Long) = controller.navigate("local/$id")
    fun settings() = controller.navigate("settings")
    fun effects() = controller.navigate("effects")
    fun quality(which: com.nimaa.hidara.ui.settings.QualityFor) = controller.navigate("quality/${which.route}")
    fun signIn() = controller.navigate("signin")
    fun spotify() = controller.navigate("spotify")
    fun spotifySignIn() = controller.navigate("spotify-signin")
    fun account() = controller.navigate("account")
    fun profile() = controller.navigate("profile")
    fun history() = controller.navigate("history")
    fun wrapped() = controller.navigate("wrapped")
    fun person(id: String) = controller.navigate("person/$id")
    fun chat(friendId: String) = controller.navigate("chat/$friendId")
    fun channel(id: String) = controller.navigate("channel/$id")
    fun community() = controller.navigate("community")
    fun members() = controller.navigate("members")
    fun communityInfo() = controller.navigate("community-info")
    fun findPeople() = controller.navigate("find-people")
    fun socialSettings() = controller.navigate("social-settings")
    fun libraryShelf(name: String) = controller.navigate("library/$name")
    fun category(browseId: String, params: String?, title: String) = controller.navigate(
        "category/$browseId?params=${android.net.Uri.encode(params.orEmpty())}&title=${android.net.Uri.encode(title)}",
    )
    fun openPlayer() = onOpenPlayer()
    /**
     * One page back. A second press while the first is still sliding would pop the page underneath too, so
     * while a page is in motion (not resumed) the press is ignored.
     */
    fun back(): Boolean {
        val entry = controller.currentBackStackEntry ?: return false
        if (entry.lifecycle.currentState != androidx.lifecycle.Lifecycle.State.RESUMED) return false
        return controller.popBackStack()
    }
}

val LocalNav = staticCompositionLocalOf<Nav> { error("No Nav") }

/** Something loaded from the network: loading, there, or a problem said in plain words. */
sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val message: String) : Load<Nothing>
}

class Loader<T>(val state: Load<T>, val retry: () -> Unit)

/** Load [block] once per [key]; retry() runs it again. [ready] is a value already at hand, shown without a loading frame. */
@Composable
fun <T> rememberLoad(key: Any?, ready: (() -> T?)? = null, block: suspend () -> T): Loader<T> {
    var attempt by remember(key) { mutableIntStateOf(0) }
    var state by remember(key) { mutableStateOf<Load<T>>(ready?.invoke()?.let { Load.Ready(it) } ?: Load.Loading) }
    LaunchedEffect(key, attempt) {
        if (state !is Load.Ready) state = Load.Loading
        state = try {
            Load.Ready(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Load.Failed(friendly(e))
        }
    }
    return Loader(state) { attempt++ }
}

/** A network problem in words a person can act on. */
fun friendly(e: Throwable): String {
    val chain = generateSequence(e) { it.cause }.toList()
    return when {
        chain.any { it is java.net.UnknownHostException || it is java.net.ConnectException } ->
            "No connection. Check Wi-Fi or mobile data, then try again."
        chain.any { it is java.net.SocketTimeoutException } -> "YouTube Music took too long to answer. Try again."
        else -> e.message ?: "Something went wrong."
    }
}
