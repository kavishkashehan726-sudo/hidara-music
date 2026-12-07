package com.nimaa.hidara.data.spotify

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlin.coroutines.resume
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject

/**
 * A Spotify web player access token and when it stops working. [anonymous] is known only
 * when the player's token answer was seen; null when the token was read off a call.
 */
data class SpotifyToken(val value: String, val expiresAt: Long, val anonymous: Boolean?)

/**
 * One call Spotify's web player made to its own API (`pathfinder`): what it asked, the
 * headers it signed it with, and the answer. [operation] is the query's name.
 */
data class SpotifyCall(
    val url: String,
    val operation: String,
    val body: String,
    val headers: Map<String, String>,
    val answer: String,
)

/**
 * Spotify's own web player, loaded out of sight with the session cookie. A small script
 * added before the player's own watches what the player does and passes it back: the
 * access token it signs its calls with, and the calls it makes to its API with their
 * answers. hidara never builds the token request itself; the player does what it always
 * does when someone opens it.
 */
object SpotifyWebToken {
    private const val PLAYER = "https://open.spotify.com"
    private const val TAG = "SpotifyWebPlayer"

    /** The browser the player sees: desktop Chrome, which gets the full web player. */
    private const val DESKTOP =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36"

    /**
     * Watches the player's calls without changing them: its token (from the token answer when
     * it's fetched in the page, otherwise from the `Authorization: Bearer` on its next calls),
     * and its API queries with their answers.
     */
    private val HOOK = """
        (function () {
          if (window.__hidaraWatch) return;
          window.__hidaraWatch = true;
          var sent = {};
          function out(kind, data) { try { data.kind = kind; hidaraPlayer.postMessage(JSON.stringify(data)); } catch (e) {} }
          function token(value, expires, anonymous) {
            if (!value || sent[value]) return;
            sent[value] = true;
            out('token', { accessToken: value, expires: expires || 0, anonymous: anonymous });
          }
          function answer(t) { if (t && t.accessToken) token(t.accessToken, t.accessTokenExpirationTimestampMs, !!t.isAnonymous); }
          function headersOf(h) {
            var all = {};
            if (!h) return all;
            try {
              if (typeof h.forEach === 'function' && typeof h.get === 'function') h.forEach(function (v, k) { all[String(k).toLowerCase()] = String(v); });
              else if (Array.isArray(h)) h.forEach(function (p) { all[String(p[0]).toLowerCase()] = String(p[1]); });
              else Object.keys(h).forEach(function (k) { all[k.toLowerCase()] = String(h[k]); });
            } catch (e) {}
            return all;
          }
          function bearer(all) {
            var v = all['authorization'] || '';
            if (v.slice(0, 7).toLowerCase() === 'bearer ') token(v.slice(7).trim(), 0, null);
          }
          function isSpotify(url) { return /^https:\/\/[^\/]*spotify\.com\//.test(String(url || '')); }
          function isToken(url) { return String(url || '').indexOf('/api/token') >= 0; }
          function isQuery(url) { return String(url || '').indexOf('/pathfinder/') >= 0; }
          var fetch0 = window.fetch;
          if (fetch0) window.fetch = function (input, init) {
            var result = fetch0.apply(this, arguments);
            try {
              var url = typeof input === 'string' ? input : (input && input.url);
              if (isToken(url)) {
                result.then(function (r) { r.clone().json().then(answer, function () {}); }, function () {});
              } else if (isSpotify(url)) {
                var all = headersOf(init && init.headers);
                if (input && input.headers) { var more = headersOf(input.headers); Object.keys(more).forEach(function (k) { all[k] = more[k]; }); }
                bearer(all);
                var body = init && typeof init.body === 'string' ? init.body : null;
                if (isQuery(url) && body) {
                  result.then(function (r) {
                    r.clone().text().then(function (text) {
                      var name = '';
                      try { name = JSON.parse(body).operationName || ''; } catch (e) {}
                      out('call', { url: String(url), operation: name, body: body, headers: all, answer: text });
                    }, function () {});
                  }, function () {});
                }
              }
            } catch (e) {}
            return result;
          };
          var open0 = XMLHttpRequest.prototype.open;
          var header0 = XMLHttpRequest.prototype.setRequestHeader;
          XMLHttpRequest.prototype.open = function (method, url) {
            this.__hidaraSpotify = isSpotify(url);
            if (isToken(url)) this.addEventListener('load', function () { try { answer(JSON.parse(this.responseText)); } catch (e) {} });
            return open0.apply(this, arguments);
          };
          XMLHttpRequest.prototype.setRequestHeader = function (name, value) {
            try { if (this.__hidaraSpotify && String(name).toLowerCase() === 'authorization') bearer({ authorization: String(value) }); } catch (e) {}
            return header0.apply(this, arguments);
          };
        })();
    """.trimIndent()

    val supported: Boolean
        get() = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)

    /**
     * Loads the player with [spDc] (or none, for a token without an account) and waits for
     * its token, at most [timeoutMs]. Null when the player never asked or the web view can't.
     */
    suspend fun take(context: Context, spDc: String?, timeoutMs: Long = 25_000): SpotifyToken? =
        watch(context, spDc, "/", timeoutMs) { token, _ -> token }

    /**
     * Opens [path] in the player and waits, at most [timeoutMs], for a call [want] accepts
     * (with the token the player held by then).
     */
    suspend fun call(context: Context, spDc: String?, path: String, timeoutMs: Long = 30_000, want: (SpotifyCall) -> Boolean): Pair<SpotifyCall, SpotifyToken?>? {
        var latest: SpotifyToken? = null
        return watch(context, spDc, path, timeoutMs) { token, call ->
            if (token != null) latest = token
            if (call != null && want(call)) call to latest else null
        }
    }

    /**
     * Opens [path] and collects the player's calls named in [operations], returning once it has
     * them all (or the first of them, with [all] off) or [timeoutMs] has passed, with whatever it
     * has by then.
     */
    suspend fun calls(
        context: Context,
        spDc: String?,
        path: String,
        operations: Set<String>,
        timeoutMs: Long = 30_000,
        all: Boolean = true,
    ): Map<String, SpotifyCall> {
        val seen = java.util.concurrent.ConcurrentHashMap<String, SpotifyCall>()
        watch(context, spDc, path, timeoutMs) { _, call ->
            if (call != null && call.operation in operations && !seen.containsKey(call.operation)) seen[call.operation] = call
            val enough = if (all) seen.keys.containsAll(operations) else seen.isNotEmpty()
            if (enough) true else null
        }
        return HashMap(seen)
    }

    /**
     * What one look at the player with a session cookie showed. [signedIn] is true when the player
     * said someone is (its token, or a question only a signed-in player asks), false when it said
     * nobody is, and null when it never said either way (it didn't load in time).
     */
    class Look(val signedIn: Boolean?, val calls: Map<String, SpotifyCall>)

    /**
     * Opens [path] to see whether [spDc] is a live session, collecting the calls named in
     * [operations] on the way. It ends as soon as the player says nobody is signed in, when every
     * call has been seen, or [graceMs] after the player showed someone is: the calls are a bonus,
     * and a slow page is no reason to keep a person waiting who is plainly signed in.
     */
    suspend fun look(
        context: Context,
        spDc: String,
        path: String,
        operations: Set<String>,
        proof: Set<String>,
        timeoutMs: Long = 30_000,
        graceMs: Long = 6_000,
    ): Look = kotlinx.coroutines.coroutineScope {
        val seen = java.util.concurrent.ConcurrentHashMap<String, SpotifyCall>()
        val signedIn = java.util.concurrent.atomic.AtomicReference<Boolean?>(null)
        val since = java.util.concurrent.atomic.AtomicLong(0)
        val watching = launch {
            watch(context, spDc, path, timeoutMs) { token, call ->
                token?.anonymous?.let { anonymous ->
                    // A "someone is signed in" is never taken back by a later anonymous token
                    if (signedIn.get() != true) signedIn.set(!anonymous)
                }
                if (call != null && call.operation in operations) {
                    seen.putIfAbsent(call.operation, call)
                    if (call.operation in proof) signedIn.set(true)
                }
                if (signedIn.get() == true) since.compareAndSet(0, System.currentTimeMillis())
                if (signedIn.get() == false || seen.keys.containsAll(operations)) true else null
            }
        }
        // The grace is timed here, not from the player's next call: a stalled page makes no more calls
        while (watching.isActive) {
            kotlinx.coroutines.delay(250)
            val at = since.get()
            if (at != 0L && System.currentTimeMillis() - at > graceMs) watching.cancel()
        }
        Look(signedIn.get(), HashMap(seen))
    }

    /** Opens the player at [path] and hands each token and call to [pick] until it returns something. */
    private suspend fun <T> watch(context: Context, spDc: String?, path: String, timeoutMs: Long, pick: (SpotifyToken?, SpotifyCall?) -> T?): T? {
        if (!supported) return null
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        var view: WebView? = null
        try {
            return withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine { cont ->
                    main.post {
                        runCatching {
                            view = open(app, spDc, path) { token, call ->
                                if (!cont.isActive) return@open
                                val result = runCatching { pick(token, call) }.getOrNull()
                                if (result != null) cont.resume(result)
                            }
                        }.onFailure {
                            Log.w(TAG, "The web player couldn't be loaded", it)
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                }
            }
        } finally {
            // Also when the wait is called off: the page must never be left running out of sight
            main.post {
                view?.let {
                    it.stopLoading()
                    it.destroy()
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "RequiresFeature")
    private fun open(context: Context, spDc: String?, path: String, onEvent: (SpotifyToken?, SpotifyCall?) -> Unit): WebView {
        val cookies = CookieManager.getInstance()
        cookies.setAcceptCookie(true)
        if (spDc != null) cookies.setCookie(PLAYER, "sp_dc=$spDc; Domain=.spotify.com; Path=/; Secure; HttpOnly")
        val view = WebView(context)
        view.settings.javaScriptEnabled = true
        view.settings.domStorageEnabled = true
        view.settings.mediaPlaybackRequiresUserGesture = true
        view.settings.userAgentString = DESKTOP
        // Never on screen, so give it a desktop-sized window of its own: at no size at all the player's
        // full-screen layout collapses, and lists that load as they scroll into view may never ask for anything
        view.measure(
            View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 1280, 800)
        val origins = setOf(PLAYER)
        WebViewCompat.addWebMessageListener(view, "hidaraPlayer", origins) { _, message, _, _, _ ->
            val data = runCatching { JSONObject(message.data ?: return@addWebMessageListener) }.getOrNull() ?: return@addWebMessageListener
            when (data.optString("kind")) {
                "token" -> {
                    val value = data.optString("accessToken").takeIf { it.isNotBlank() } ?: return@addWebMessageListener
                    val expires = data.optLong("expires").takeIf { it > 0 } ?: (System.currentTimeMillis() + 50 * 60_000L)
                    val anonymous = if (!data.has("anonymous") || data.isNull("anonymous")) null else data.optBoolean("anonymous")
                    onEvent(SpotifyToken(value, expires, anonymous), null)
                }
                "call" -> {
                    val headers = data.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { h.optString(it) } }.orEmpty()
                    onEvent(
                        null,
                        SpotifyCall(data.optString("url"), data.optString("operation"), data.optString("body"), headers, data.optString("answer")),
                    )
                }
            }
        }
        WebViewCompat.addDocumentStartJavaScript(view, HOOK, origins)
        view.webViewClient = WebViewClient()
        view.webChromeClient = object : WebChromeClient() {
            override fun onPermissionRequest(request: PermissionRequest) {
                // The player draws nothing, and so asks its API nothing, until it may use the phone's
                // own protected playback, as any browser lets it. Only that is allowed, only to the
                // player, and nothing is ever played here.
                val wanted = arrayOf(PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID)
                val player = request.origin?.host == "open.spotify.com"
                if (player && request.resources.any { it in wanted }) request.grant(wanted) else request.deny()
            }
        }
        view.loadUrl(PLAYER + path)
        return view
    }
}
