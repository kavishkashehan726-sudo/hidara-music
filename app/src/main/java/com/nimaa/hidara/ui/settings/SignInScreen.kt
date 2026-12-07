package com.nimaa.hidara.ui.settings

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import com.nimaa.hidara.R
import com.nimaa.hidara.graph
import com.nimaa.hidara.ui.LocalNav
import com.nimaa.hidara.ui.Nav
import com.nimaa.hidara.ui.components.LocalToast
import com.nimaa.hidara.ui.components.PageGutter
import com.nimaa.hidara.ui.components.PrimaryPill
import com.nimaa.hidara.ui.theme.hidara
import kotlinx.coroutines.launch

/** Google's sign-in in its YouTube Music dress, asking which account, then on to YouTube Music. */
private const val SIGN_IN_URL =
    "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&prompt=select_account" +
        "&continue=https%3A%2F%2Fmusic.youtube.com%2F"

/**
 * Google's own sign-in page in a web view. When it lands on YouTube Music the page stays open:
 * an account with more than one channel is still choosing which one to be, in the page's own
 * account menu, and only the listener knows when that's done. "Use this account" then takes the
 * session as the page has it (the cookies, and which account and channel the page says it is),
 * hidara checks that YouTube answers to it, and keeps it encrypted on this phone. hidara never
 * sees the password.
 *
 * The web view is used as it is. If Google turns the sign-in away ("This browser or app may not
 * be secure"), "Try again" presents it as the plain Chrome it's built on, which some phones need,
 * and the page offers to bring playlists in by link instead.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SignInScreen() {
    val context = LocalContext.current
    val graph = context.graph
    val nav = LocalNav.current
    val toast = LocalToast.current
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var refused by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    // The page is on YouTube Music with a session in the jar: it can be taken when the listener says so
    var ready by remember { mutableStateOf(false) }
    var taking by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    var importing by remember { mutableStateOf(false) }
    if (importing) ImportLinkDialog(onDismiss = { importing = false })
    // Signed in, and the account has channels: which one is the YouTube Music to use
    var profiles by remember { mutableStateOf<List<com.nimaa.hidara.data.account.YtmProfile>?>(null) }
    fun done(name: String) {
        profiles = null
        graph.ytm.syncSoon()
        scope.launch {
            toast.showSnackbar(context.getString(R.string.signin_done, name))
            nav.back()
        }
    }
    profiles?.let { list ->
        ProfilePickerDialog(
            profiles = list,
            onPick = { picked ->
                scope.launch {
                    val info = if (picked.selected) graph.account.info.value else graph.ytm.useProfile(picked)
                    if (info == null) toast.showSnackbar(context.getString(R.string.profile_failed))
                    done((info ?: graph.account.info.value)?.name.orEmpty())
                }
            },
            onDismiss = { done(graph.account.info.value?.name.orEmpty()) },
        )
    }

    fun take() {
        val view = web ?: return
        val cookies = CookieManager.getInstance().getCookie(MUSIC_ORIGIN)
        if (taking || cookies == null || !hasSession(cookies)) return
        taking = true
        // Written out now: the page closes in a moment, and a jar saved after that is the one the next sign-in reads
        CookieManager.getInstance().flush()
        view.evaluateJavascript(WHO_IS_THIS) { raw ->
            val who = PageIdentity.parse(raw)
            if (who == null) {
                taking = false
                scope.launch { toast.showSnackbar(context.getString(R.string.signin_not_yet)) }
                return@evaluateJavascript
            }
            graph.account.signIn(cookies, who.profile)
            scope.launch {
                // Checked against YouTube before it counts: once more if the first ask stumbles
                val info = runCatching { graph.ytm.fetchAccountInfo() }.getOrNull()
                    ?: runCatching { kotlinx.coroutines.delay(1_200); graph.ytm.fetchAccountInfo() }.getOrNull()
                if (info == null) {
                    graph.ytm.signOut()
                    taking = false
                    ready = false
                    // A fresh page in the same dress
                    attempt += 2
                    toast.showSnackbar(context.getString(R.string.signin_failed))
                    return@launch
                }
                val choices = runCatching { graph.ytm.profiles() }.getOrDefault(emptyList())
                if (choices.size > 1) profiles = choices else done(info.name)
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.statusBars).padding(start = 12.dp, top = 8.dp, bottom = 8.dp)) {
            com.nimaa.hidara.ui.components.GlassButton(R.drawable.ph_caret_left, stringResource(R.string.back), { nav.back() })
        }
        Text(
            stringResource(R.string.signin_title), style = MaterialTheme.typography.headlineSmall, color = hidara.fg0,
            modifier = Modifier.padding(horizontal = PageGutter),
        )
        Text(
            stringResource(if (ready) R.string.signin_ready_note else R.string.signin_note), style = MaterialTheme.typography.bodySmall, color = hidara.fg2,
            modifier = Modifier.padding(horizontal = PageGutter, vertical = 6.dp),
        )
        Spacer(Modifier.height(4.dp))
        if (refused) {
            Column(Modifier.padding(horizontal = PageGutter, vertical = 16.dp)) {
                Text(stringResource(R.string.signin_refused_title), style = MaterialTheme.typography.titleMedium, color = hidara.fg0)
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.signin_refused_body), style = MaterialTheme.typography.bodyMedium, color = hidara.fg1)
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryPill(stringResource(R.string.signin_try_again), {
                        refused = false
                        // The other dress for the next try: Chrome if it was the plain web view, and the other way round
                        attempt++
                    })
                    TextButton(onClick = { importing = true }) { Text(stringResource(R.string.import_link), color = hidara.fg0) }
                }
            }
            return@Column
        }
        if (loading || taking) {
            LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = hidara.accent, trackColor = hidara.bg2)
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            // A new web view for every attempt, so "Try again" starts clean
            androidx.compose.runtime.key(attempt) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        // Whoever the pages were signed in as before is forgotten first (Google's cookies only),
                        // or Google would wave the old account straight through without asking
                        com.nimaa.hidara.data.account.BrowserCookies.forgetGoogle()
                        CookieManager.getInstance().setAcceptCookie(true)
                        WebView(ctx).apply {
                            // Sized to the screen, not to its content, so pages built to fill the window lay out
                            layoutParams = android.view.ViewGroup.LayoutParams(
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            clearCache(true)
                            clearHistory()
                            clearFormData()
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            if (attempt % 2 == 1) looksLikeChrome(this)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    loading = true
                                    if (url != null && isRefusal(url)) refused = true
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    loading = false
                                    if (url != null && isRefusal(url)) {
                                        refused = true
                                        return
                                    }
                                    // Arriving on YouTube Music only makes the session takeable. Nothing is taken
                                    // here: a listener with several channels may still be picking one on this page.
                                    val cookies = CookieManager.getInstance().getCookie(MUSIC_ORIGIN)
                                    ready = url?.startsWith(MUSIC_ORIGIN) == true && cookies != null && hasSession(cookies)
                                }
                            }
                            web = this
                            loadUrl(SIGN_IN_URL)
                        }
                    },
                    onRelease = { if (web === it) web = null },
                )
            }
        }
        if (ready) {
            Column(
                Modifier.fillMaxWidth().background(hidara.bg1).navigationBarsPadding().padding(horizontal = PageGutter, vertical = 12.dp),
            ) {
                PrimaryPill(stringResource(R.string.signin_use_this), { take() }, Modifier.fillMaxWidth())
            }
        } else {
            Spacer(Modifier.navigationBarsPadding())
        }
    }
}

private const val MUSIC_ORIGIN = "https://music.youtube.com"

/** Whether a cookie jar holds the cookie YouTube's requests are signed with. */
private fun hasSession(cookies: String): Boolean =
    cookies.split(';').any { it.trim().startsWith("SAPISID=") || it.trim().startsWith("__Secure-3PAPISID=") }

/**
 * Asks the YouTube Music page who it is signed in as. It answers with an object, which the web
 * view hands over as JSON; a page that isn't YouTube Music yet answers null.
 */
private const val WHO_IS_THIS = """
(function () {
  try {
    var cfg = window.ytcfg;
    if (!cfg || !cfg.get) return null;
    var text = function (key) {
      var v = cfg.get(key);
      return (v === undefined || v === null || v === '') ? null : String(v);
    };
    return { signedIn: !!cfg.get('LOGGED_IN'), page: text('DELEGATED_SESSION_ID'), sync: text('DATASYNC_ID'), index: text('SESSION_INDEX') };
  } catch (e) {
    return null;
  }
})()
"""

/** Which account and channel the sign-in page says it is. */
internal class PageIdentity(val profile: com.nimaa.hidara.data.innertube.YtmProfileId) {
    companion object {
        /** From the page's answer; null unless the page says it is signed in. */
        fun parse(raw: String?): PageIdentity? {
            val answer = runCatching { kotlinx.serialization.json.Json.parseToJsonElement(raw.orEmpty()) }.getOrNull()
                as? kotlinx.serialization.json.JsonObject ?: return null
            fun text(key: String): String? =
                (answer[key] as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content?.takeIf { it.isNotBlank() }
            val signedIn = (answer["signedIn"] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
            if (!signedIn) return null
            val page = text("page")
            // The sync id reads "channel||account" for a channel and "account||" for the account itself
            val sync = page ?: text("sync")?.substringBefore("||")?.takeIf { it.isNotBlank() }
            return PageIdentity(
                com.nimaa.hidara.data.innertube.YtmProfileId(
                    authUser = text("index")?.toIntOrNull() ?: 0,
                    pageId = page,
                    dataSyncId = sync,
                ),
            )
        }
    }
}

/** Google's "Couldn't sign you in / This browser or app may not be secure" page. */
private fun isRefusal(url: String): Boolean {
    if (!url.startsWith("https://accounts.google.com")) return false
    return "/signin/rejected" in url || "disallowed_useragent" in url || "/CookieMismatch" in url
}

/** The web view as the Chrome it's built on, without the marks of an app's built-in browser. */
private fun looksLikeChrome(view: WebView) {
    val stock = WebSettings.getDefaultUserAgent(view.context)
    val chrome = Regex("""Chrome/([\d.]+)""").find(stock)?.groupValues?.get(1) ?: "142.0.0.0"
    view.settings.userAgentString = stock.replace("; wv", "").replace(Regex("""Version/[\d.]+ """), "")
    if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
        WebSettingsCompat.setRequestedWithHeaderOriginAllowList(view.settings, emptySet())
    }
    if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
        fun brand(name: String, version: String) =
            UserAgentMetadata.BrandVersion.Builder().setBrand(name).setMajorVersion(version.substringBefore('.')).setFullVersion(version).build()
        val metadata = UserAgentMetadata.Builder(WebSettingsCompat.getUserAgentMetadata(view.settings))
            .setBrandVersionList(listOf(brand("Chromium", chrome), brand("Google Chrome", chrome), brand("Not.A/Brand", "99.0.0.0")))
            .setFullVersion(chrome)
            .build()
        runCatching { WebSettingsCompat.setUserAgentMetadata(view.settings, metadata) }
    }
}

/**
 * Brings a YouTube Music playlist, album or artist in by its link (Share › Copy link
 * in YouTube Music), for when signing in isn't possible.
 */
@Composable
fun ImportLinkDialog(onDismiss: () -> Unit) {
    val nav = LocalNav.current
    var link by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = hidara.bg1,
        title = { Text(stringResource(R.string.import_link), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column {
                Text(stringResource(R.string.import_link_body), style = MaterialTheme.typography.bodySmall, color = hidara.fg1)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = link,
                    onValueChange = { link = it; wrong = false },
                    singleLine = true,
                    placeholder = { Text("music.youtube.com/playlist?list=…", color = hidara.fg2) },
                    isError = wrong,
                    supportingText = if (wrong) ({ Text(stringResource(R.string.import_link_wrong)) }) else null,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = hidara.fg1, unfocusedBorderColor = hidara.bg3,
                        focusedTextColor = hidara.fg0, unfocusedTextColor = hidara.fg0, cursorColor = hidara.fg0,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(enabled = link.isNotBlank(), onClick = {
                if (openLink(link, nav)) onDismiss() else wrong = true
            }) { Text(stringResource(R.string.import_open), color = hidara.fg0) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = hidara.fg1) } },
    )
}

/** Opens a playlist, album or artist link; false when the text isn't one. */
private fun openLink(text: String, nav: Nav): Boolean {
    val raw = Regex("""https?://\S+""").find(text)?.value ?: "https://${text.trim()}"
    val uri = runCatching { Uri.parse(raw) }.getOrNull() ?: return false
    val path = uri.path.orEmpty()
    val list = runCatching { uri.getQueryParameter("list") }.getOrNull()
    return when {
        !list.isNullOrBlank() -> { nav.playlist(list); true }
        path.startsWith("/browse/MPREb") -> { nav.album(path.removePrefix("/browse/")); true }
        path.startsWith("/browse/VL") -> { nav.playlist(path.removePrefix("/browse/VL")); true }
        path.startsWith("/channel/") -> { nav.artist(path.removePrefix("/channel/")); true }
        else -> false
    }
}
