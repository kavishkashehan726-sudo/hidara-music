package com.nimaa.hidara.ui.library

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.nimaa.hidara.R
import com.nimaa.hidara.data.spotify.SpotifyPlaylistRef
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.Load
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.components.Cover
import com.nimaa.hidara.ui.components.ErrorState
import com.nimaa.hidara.ui.components.GlassButton
import com.nimaa.hidara.ui.components.LocalToast
import com.nimaa.hidara.ui.components.PageGutter
import com.nimaa.hidara.ui.components.SkeletonRows
import com.nimaa.hidara.ui.components.TabPage
import com.nimaa.hidara.ui.rememberLoad
import com.nimaa.hidara.ui.theme.hidara
import kotlinx.coroutines.launch

/** Spotify's own sign-in; once it lands on the web player, the session cookie is all that's kept. */
private const val SPOTIFY_SIGN_IN = "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"

/**
 * Spotify's sign-in page in a web view. hidara never sees the password: when the page
 * reaches the web player signed in, the `sp_dc` cookie is taken, checked with the player,
 * and sealed on this phone.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SpotifySignInScreen() {
    val context = LocalContext.current
    val graph = context.graph
    val nav = LocalNav.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var checking by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.windowInsetsPadding(WindowInsets.statusBars).padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
            GlassButton(R.drawable.ph_caret_left, stringResource(R.string.back), { nav.back() })
        }
        Text(
            stringResource(R.string.spl_signin_title), style = MaterialTheme.typography.headlineSmall, color = hidara.fg0,
            modifier = Modifier.padding(horizontal = PageGutter),
        )
        Text(
            stringResource(R.string.spl_signin_note), style = MaterialTheme.typography.bodySmall, color = hidara.fg2,
            modifier = Modifier.padding(horizontal = PageGutter, vertical = 6.dp),
        )
        Spacer(Modifier.height(4.dp))
        if (checking) {
            Row(Modifier.padding(horizontal = PageGutter, vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp), color = hidara.fg1, strokeWidth = 2.5.dp)
                Spacer(Modifier.width(14.dp))
                Text(stringResource(R.string.spl_checking), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1)
            }
            return@Column
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = hidara.accent, trackColor = hidara.bg2)
        Box(Modifier.fillMaxSize().navigationBarsPadding()) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    CookieManager.getInstance().setAcceptCookie(true)
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // Sized to the screen, not to its content: left at the default "wrap content", the page
                        // sees a zero-high window and Spotify's full-screen sign-in lays itself out as nothing
                        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                        // Present the plain Chrome it is: "Continue with Google" on Spotify's page refuses an app's built-in browser
                        settings.userAgentString = settings.userAgentString.replace("; wv", "").replace(Regex("Version/[0-9.]+ "), "")
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                loading = true
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                loading = false
                                if (checking || url == null || !url.startsWith("https://open.spotify.com")) return
                                val spDc = CookieManager.getInstance().getCookie("https://open.spotify.com")
                                    ?.split(';')?.map { it.trim() }
                                    ?.firstOrNull { it.startsWith("sp_dc=") }
                                    ?.substringAfter('=')
                                    ?.takeIf { it.isNotBlank() } ?: return
                                checking = true
                                scope.launch {
                                    val me = graph.spotifyAccount.link(spDc)
                                    if (me == null) {
                                        checking = false
                                        toast.showSnackbar(context.getString(R.string.spl_failed))
                                        return@launch
                                    }
                                    toast.showSnackbar(context.getString(R.string.spl_done, me.name))
                                    nav.back()
                                }
                            }
                        }
                        loadUrl(SPOTIFY_SIGN_IN)
                    }
                },
            )
        }
    }
}

/**
 * The person's Spotify, live: Liked Songs and their playlists as Spotify has them now.
 * Opening one finds its songs on YouTube Music and keeps them as a hidara playlist.
 */
@Composable
fun SpotifyLibraryScreen() {
    val context = LocalContext.current
    val graph = context.graph
    val nav = LocalNav.current
    val me by graph.spotifyAccount.me.collectAsState()
    val linked by graph.spotifyAccount.linked.collectAsState()
    var opening by remember { mutableStateOf<SpotifyPlaylistRef?>(null) }
    opening?.let { ref ->
        SpotifyImportDialog(onDismiss = { opening = null }, preset = { graph.spotifyAccount.list(ref) })
    }
    val load = rememberLoad(linked) {
        graph.spotifyAccount.playlists()
    }
    TabPage(title = me?.name ?: stringResource(R.string.spl_title), onBack = { nav.back() }, actions = {}) {
        item(key = "note") {
            Text(
                stringResource(R.string.spl_library_note), style = MaterialTheme.typography.bodySmall, color = hidara.fg2,
                modifier = Modifier.padding(horizontal = PageGutter).padding(bottom = 10.dp),
            )
        }
        when (val state = load.state) {
            Load.Loading -> item(key = "loading") { SkeletonRows() }
            is Load.Failed -> item(key = "failed") { ErrorState(state.message, load.retry) }
            is Load.Ready -> items(state.value, key = { it.id ?: "liked" }) { ref ->
                SpotifyListRow(ref) { opening = ref }
            }
        }
    }
}

@Composable
private fun SpotifyListRow(ref: SpotifyPlaylistRef, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = PageGutter, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (ref.id == null) {
            Box(
                Modifier.size(56.dp).clip(RoundedCornerShape(8.dp))
                    .background(Brush.linearGradient(listOf(Color(0xFF4B2BD6), Color(0xFF9FB3E8)))),
                contentAlignment = Alignment.Center,
            ) { Icon(painterResource(R.drawable.ph_heart_fill), null, tint = Color.White, modifier = Modifier.size(24.dp)) }
        } else {
            Cover(ref.cover, Modifier.size(56.dp), shape = RoundedCornerShape(8.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                if (ref.id == null) stringResource(R.string.liked_songs) else ref.name,
                style = MaterialTheme.typography.titleMedium, color = hidara.fg0, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            val songs = if (ref.count >= 0) pluralStringResource(R.plurals.songs_count, ref.count, ref.count) else null
            Text(
                listOfNotNull(songs, ref.owner).joinToString(" · ").ifEmpty { "Spotify" },
                style = MaterialTheme.typography.bodySmall, color = hidara.fg2, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(painterResource(R.drawable.ph_caret_right), null, tint = hidara.fg3, modifier = Modifier.size(16.dp))
    }
}
