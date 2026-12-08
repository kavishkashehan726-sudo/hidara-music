package com.nimaa.hidara.ui.shell

import android.content.Intent
import android.net.Uri
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.nimaa.hidara.R
import com.nimaa.hidara.graph
import com.nimaa.hidara.player.PlayerHub
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.Nav
import com.nimaa.hidara.ui.components.LocalBottomInset
import com.nimaa.hidara.ui.components.LocalGlass
import com.nimaa.hidara.ui.components.LocalToast
import com.nimaa.hidara.ui.components.glassSource
import com.nimaa.hidara.ui.components.rememberGlassBackdrop
import com.nimaa.hidara.ui.explore.CategoryScreen
import com.nimaa.hidara.ui.explore.ExploreScreen
import com.nimaa.hidara.ui.home.HomeScreen
import com.nimaa.hidara.ui.library.HistoryScreen
import com.nimaa.hidara.ui.library.LibraryScreen
import com.nimaa.hidara.ui.library.LibraryShelfScreen
import com.nimaa.hidara.ui.library.LikedScreen
import com.nimaa.hidara.ui.mix.MixScreen
import com.nimaa.hidara.ui.onboarding.Welcome
import com.nimaa.hidara.ui.pages.AlbumScreen
import com.nimaa.hidara.ui.pages.ArtistScreen
import com.nimaa.hidara.ui.pages.LocalPlaylistScreen
import com.nimaa.hidara.ui.pages.PlaylistScreen
import com.nimaa.hidara.ui.player.NowPlaying
import com.nimaa.hidara.ui.search.SearchScreen
import com.nimaa.hidara.ui.settings.EffectsScreen
import com.nimaa.hidara.ui.settings.LicensesScreen
import com.nimaa.hidara.ui.settings.SettingsScreen
import com.nimaa.hidara.ui.settings.SignInScreen
import com.nimaa.hidara.ui.theme.Motion
import com.nimaa.hidara.ui.theme.hidara
import com.nimaa.hidara.ui.update.WhatsNew
import com.nimaa.hidara.ui.wrapped.WrappedScreen
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

enum class Tab(
    val route: String,
    @param:StringRes val label: Int,
    @param:DrawableRes val icon: Int,
) {
    Home("home", R.string.tab_home, R.drawable.ph_house_simple_fill),
    Explore("explore", R.string.tab_explore, R.drawable.ph_squares_four_fill),
    Library("library", R.string.tab_library, R.drawable.ph_playlist_fill),
    Friends("friends", R.string.tab_friends, R.drawable.ph_users_three_fill),
    Search("search", R.string.tab_search, R.drawable.ph_magnifying_glass),
}

/** Links and taps from outside the app (the notification, a shared YouTube link). */
val Incoming = MutableStateFlow<Intent?>(null)

/**
 * The frame: pages, the glass tab bar floating over them (with the playing
 * song in it), and Now Playing as a sheet that rises over everything. While
 * it's up, the page behind sinks back a little, as a card under a card.
 */
@Composable
fun HidaraShell(navController: NavHostController = rememberNavController()) {
    val graph = LocalContext.current.graph
    val ready by graph.settings.ready.collectAsState()
    val prefs by graph.settings.prefs.collectAsState()
    // Lite mode is read wherever blur, glass and glow are drawn
    com.nimaa.hidara.ui.theme.Lite.on = prefs.lowEnd
    if (!ready) return
    if (!prefs.onboarded) {
        // A new install starts out up to date: no What's new for it
        LaunchedEffect(Unit) { graph.updater.markSeen() }
        Welcome(onDone = {})
        return
    }
    // After an install or an update: once, a way to make an account or sign in (or to carry on without)
    var offerAccount by remember { mutableStateOf(!graph.cloud.offered) }
    if (offerAccount) {
        com.nimaa.hidara.ui.account.AccountFlow(onDone = { offerAccount = false })
        return
    }
    var whatsNew by remember { mutableStateOf(graph.updater.unseen()) }
    LaunchedEffect(Unit) { if (whatsNew.isEmpty()) graph.updater.markSeen() }

    val toast = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val current by graph.player.current.collectAsState()
    val sheet = com.nimaa.hidara.ui.player.rememberPlayerSheet()
    val dock = remember { com.nimaa.hidara.ui.player.PlayerDock() }
    val playerOpen by remember { androidx.compose.runtime.derivedStateOf { sheet.target == 0f } }
    val playerShown by remember { androidx.compose.runtime.derivedStateOf { sheet.offset < 0.999f || sheet.target == 0f } }
    // Light appearance: dark status bar icons on the pages, light ones over Now Playing's dark cover
    val lightPages = com.nimaa.hidara.ui.theme.hidara.isLight
    val view = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(lightPages, playerOpen) {
        val window = (view.context as? android.app.Activity)?.window ?: return@LaunchedEffect
        androidx.core.view.WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = lightPages && !playerOpen
    }
    var tab by rememberSaveable { mutableStateOf(Tab.Home) }
    val entry by navController.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val nav = remember(navController) { Nav(navController) { sheet.open() } }
    val glass = rememberGlassBackdrop()

    // Scrolling down folds the tab bar into one row, scrolling up opens it again
    // A chat never folds it: its message box sits on the open bar, and a folded bar would leave a gap below the box
    var folded by remember { mutableStateOf(false) }
    val inChat by androidx.compose.runtime.rememberUpdatedState(route?.startsWith("chat/") == true || route?.startsWith("channel/") == true)
    val foldScroll = remember { FoldScroll { folded = it && !inChat } }
    LaunchedEffect(route) { folded = false }

    LaunchedEffect(Unit) {
        graph.player.connect()
        graph.ytm.syncSoon()
    }
    // A focused text field below would keep its keyboard and handles over Now Playing
    val focus = LocalFocusManager.current
    LaunchedEffect(playerOpen) { if (playerOpen) focus.clearFocus(force = true) }
    // A playback problem while Now Playing is closed: say it, and offer the account when that can help
    val problem by PlayerHub.problem.collectAsState()
    val needsAccount by PlayerHub.problemNeedsAccount.collectAsState()
    val canRetry by PlayerHub.problemCanRetry.collectAsState()
    val connect = stringResource(R.string.connect_ytm)
    val retry = stringResource(R.string.retry)
    LaunchedEffect(problem, needsAccount, canRetry) {
        val text = problem ?: return@LaunchedEffect
        if (playerOpen) return@LaunchedEffect
        val result = toast.showSnackbar(
            message = text,
            actionLabel = when {
                needsAccount -> connect
                canRetry -> retry
                else -> null
            },
            withDismissAction = true,
            duration = SnackbarDuration.Long,
        )
        if (result == SnackbarResult.ActionPerformed) if (needsAccount) nav.signIn() else graph.player.retry()
    }

    // Friends: a quiet note for a request or a message that couldn't be sent; never a sound, never over Now Playing
    LaunchedEffect(Unit) {
        graph.social.notices.collect { text -> if (!playerOpen) toast.showSnackbar(text, withDismissAction = true) }
    }
    val socialUnread by graph.social.unread.collectAsState(emptyMap())
    val socialFriends by graph.social.friends.collectAsState()
    val friendsBadge = socialUnread.filterKeys { it.startsWith("dm:") }.values.sum() > 0 || socialFriends?.incoming?.isNotEmpty() == true

    // A song or page handed to hidara from outside
    val incoming by Incoming.collectAsState()
    LaunchedEffect(incoming) {
        val intent = incoming ?: return@LaunchedEffect
        Incoming.value = null
        if (intent.getBooleanExtra(com.nimaa.hidara.MainActivity.OPEN_PLAYER, false)) {
            sheet.open()
            return@LaunchedEffect
        }
        intent.getStringExtra(com.nimaa.hidara.MainActivity.OPEN_CONV)?.let { conv ->
            val mine = graph.cloud.profile.value?.id
            if (conv.startsWith("ch:")) nav.channel(conv.removePrefix("ch:"))
            else conv.removePrefix("dm:").split(":").firstOrNull { it != mine }?.let { nav.chat(it) }
            return@LaunchedEffect
        }
        if (intent.getBooleanExtra(com.nimaa.hidara.MainActivity.OPEN_UPDATE, false)) {
            graph.updater.openedFromNotification()
            return@LaunchedEffect
        }
        val text = intent.dataString ?: intent.getStringExtra(Intent.EXTRA_TEXT) ?: return@LaunchedEffect
        val url = Regex("""https?://\S+""").find(text)?.value ?: return@LaunchedEffect
        openLink(Uri.parse(url), nav) { videoId ->
            scope.launch {
                runCatching { graph.music.song(videoId) }.getOrNull()?.let {
                    graph.player.play(listOf(it))
                    sheet.open()
                }
            }
        }
    }

    fun openTab(target: Tab) {
        tab = target
        folded = false
        navController.navigate(target.route) {
            popUpTo(navController.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }

    val showBar = route != "signin" && route != "spotify-signin" && route != "account"
    val navInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomInset = if (showBar) tabBarReach(current != null) + navInset + 14.dp else navInset
    val pad = PaddingValues(bottom = bottomInset)
    // How far Now Playing is up, read only in draw: the page behind sinks back as it rises
    val sunk = { if (current == null) 0f else 1f - sheet.offset }

    CompositionLocalProvider(
        LocalNav provides nav,
        LocalToast provides toast,
        LocalBottomInset provides bottomInset,
        LocalGlass provides glass,
        com.nimaa.hidara.ui.player.LocalPlayerSheet provides sheet,
        com.nimaa.hidara.ui.player.LocalPlayerDock provides dock,
    ) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val k = sunk()
                        val s = 1f - 0.07f * k
                        scaleX = s
                        scaleY = s
                        if (k > 0f) {
                            shape = RoundedCornerShape((28 * k).dp)
                            clip = true
                        }
                    },
            ) {
                Box(Modifier.fillMaxSize().glassSource(glass).background(hidara.bg0)) {
                    NavHost(
                        navController = navController,
                        startDestination = Tab.Home.route,
                        modifier = Modifier.fillMaxSize().nestedScroll(foldScroll),
                        // A page pushes in whole from the right over the one before, which slides a third of
                        // the way back and dims (on black, a fade is a dim). Back runs it the other way, and
                        // the system back swipe scrubs it under the finger.
                        enterTransition = {
                            if (Tab.entries.any { it.route == targetState.destination.route }) fadeIn(tween(Motion.MEDIUM))
                            else slideInHorizontally(tween(PUSH_MS, easing = Motion.sheet)) { it }
                        },
                        exitTransition = {
                            if (Tab.entries.any { it.route == targetState.destination.route }) fadeOut(tween(Motion.SHORT))
                            else slideOutHorizontally(tween(PUSH_MS, easing = Motion.sheet)) { -it / 3 } + fadeOut(tween(PUSH_MS), targetAlpha = 0.5f)
                        },
                        popEnterTransition = {
                            slideInHorizontally(tween(PUSH_MS, easing = Motion.sheet)) { -it / 3 } + fadeIn(tween(PUSH_MS), initialAlpha = 0.5f)
                        },
                        popExitTransition = { slideOutHorizontally(tween(PUSH_MS - 40, easing = Motion.sheet)) { it } },
                    ) {
                        composable(Tab.Home.route) { HomeScreen(onSearch = { openTab(Tab.Search) }) }
                        composable(Tab.Explore.route) { ExploreScreen() }
                        composable(Tab.Search.route) { SearchScreen() }
                        composable(Tab.Library.route) { LibraryScreen() }
                        composable("library/{shelf}") { LibraryShelfScreen(it.arguments?.getString("shelf").orEmpty()) }
                        composable("wrapped") { WrappedScreen(pad) }
                        composable("album/{id}") { AlbumScreen(it.arguments?.getString("id").orEmpty()) }
                        composable("artist/{id}") { ArtistScreen(it.arguments?.getString("id").orEmpty()) }
                        composable("playlist/{id}") { PlaylistScreen(it.arguments?.getString("id").orEmpty()) }
                        composable("local/{id}", listOf(navArgument("id") { type = NavType.LongType })) {
                            LocalPlaylistScreen(it.arguments?.getLong("id") ?: 0)
                        }
                        composable(
                            "category/{id}?params={params}&title={title}",
                            listOf(
                                navArgument("params") { type = NavType.StringType; nullable = true },
                                navArgument("title") { type = NavType.StringType; nullable = true },
                            ),
                        ) {
                            CategoryScreen(
                                it.arguments?.getString("id").orEmpty(),
                                it.arguments?.getString("params"),
                                it.arguments?.getString("title").orEmpty(),
                            )
                        }
                        composable("history") { HistoryScreen() }
                        composable("mix/{id}") { MixScreen(it.arguments?.getString("id").orEmpty()) }
                        composable("licenses") { LicensesScreen() }
                        composable("liked") { LikedScreen() }
                        composable("settings") { SettingsScreen() }
                        composable("effects") { EffectsScreen() }
                        composable("quality/{which}") {
                            com.nimaa.hidara.ui.settings.QualityScreen(com.nimaa.hidara.ui.settings.QualityFor.of(it.arguments?.getString("which")))
                        }
                        composable("signin") { Box(Modifier.padding(pad)) { SignInScreen() } }
                        composable("spotify-signin") { Box(Modifier.padding(pad)) { com.nimaa.hidara.ui.library.SpotifySignInScreen() } }
                        composable("spotify") { com.nimaa.hidara.ui.library.SpotifyLibraryScreen() }
                        composable("account") { com.nimaa.hidara.ui.account.AccountFlow(onDone = { nav.back() }) }
                        composable("profile") { com.nimaa.hidara.ui.account.ProfileScreen() }
                        composable(Tab.Friends.route) { com.nimaa.hidara.ui.social.FriendsScreen() }
                        composable("person/{id}") { com.nimaa.hidara.ui.social.PersonScreen(it.arguments?.getString("id").orEmpty()) }
                        composable("chat/{id}") { com.nimaa.hidara.ui.social.DirectChatScreen(it.arguments?.getString("id").orEmpty()) }
                        composable("channel/{id}") { com.nimaa.hidara.ui.social.ChannelScreen(it.arguments?.getString("id").orEmpty()) }
                        composable("community") { com.nimaa.hidara.ui.social.CommunityScreen() }
                        composable("community-info") { com.nimaa.hidara.ui.social.CommunityScreen(info = true) }
                        composable("members") { com.nimaa.hidara.ui.social.MembersScreen() }
                        composable("find-people") { com.nimaa.hidara.ui.social.FindPeopleScreen() }
                        composable("social-settings") { com.nimaa.hidara.ui.social.SocialSettingsScreen() }
                    }
                }
                if (showBar) {
                    TabBar(
                        current = Tab.entries.firstOrNull { it.route == route } ?: tab,
                        onSelect = ::openTab,
                        song = current,
                        folded = folded && current != null,
                        backdrop = glass,
                        badges = if (friendsBadge) setOf(Tab.Friends) else emptySet(),
                        onOpenPlayer = { sheet.open() },
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }
                SnackbarHost(toast, Modifier.align(Alignment.BottomCenter).padding(bottom = bottomInset)) { data ->
                    Snackbar(
                        data,
                        actionOnNewLine = data.visuals.message.length > 60,
                        shape = RoundedCornerShape(14.dp),
                        containerColor = hidara.bg2,
                        contentColor = hidara.fg0,
                        actionColor = hidara.accent,
                        dismissActionContentColor = hidara.fg1,
                    )
                }
                if (playerShown) Box(Modifier.fillMaxSize().graphicsLayer { alpha = 0.45f * sunk() }.background(Color.Black))
            }
            val playing = current
            if (playing != null && playerShown) NowPlaying(playing, sheet)
            AnimatedVisibility(
                visible = whatsNew.isNotEmpty(),
                enter = fadeIn(tween(Motion.LONG)),
                exit = fadeOut(tween(Motion.MEDIUM)),
            ) {
                WhatsNew(whatsNew, onDone = {
                    graph.updater.markSeen()
                    whatsNew = emptyList()
                })
            }
        }
    }
}

/** music.youtube.com and youtube.com links: songs play, albums, artists and playlists open. */
private fun openLink(uri: Uri, nav: Nav, play: (String) -> Unit) {
    val host = uri.host.orEmpty()
    val path = uri.path.orEmpty()
    val list = uri.getQueryParameter("list")
    val video = uri.getQueryParameter("v") ?: if (host == "youtu.be") path.trim('/') else null
    when {
        !video.isNullOrBlank() -> play(video)
        path.startsWith("/playlist") && list != null -> nav.playlist(list)
        path.startsWith("/browse/MPREb") -> nav.album(path.removePrefix("/browse/"))
        path.startsWith("/channel/") -> nav.artist(path.removePrefix("/channel/"))
    }
}

private const val PUSH_MS = 420
