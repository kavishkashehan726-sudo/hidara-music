/*
 * Adapted from NewPipe (https://github.com/TeamNewPipe/NewPipe), app/src/main/java/org/schabi/newpipe/util/potoken,
 * GPL-3.0-or-later, like hidara.
 */
package com.nimaa.hidara.data.stream.potoken

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.annotation.MainThread
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Runs YouTube's BotGuard in a hidden WebView, the way a browser tab would, to mint PO tokens:
 * proof that a real browser is asking, which YouTube wants from connections it doesn't trust
 * (VPNs, datacenter addresses). Made with [create]; once made, [mint] gives a token for any
 * identifier (a video id or a visitor id) until [expired]. Never touches the page's network:
 * BotGuard's two requests go through [http].
 */
@SuppressLint("SetJavaScriptEnabled")
class PoTokenWebView private constructor(
    context: Context,
    private val http: OkHttpClient,
    private val ready: CompletableFuture<PoTokenWebView>,
) {
    private val webView = WebView(context)
    private val waiting = ConcurrentHashMap<String, CompletableFuture<String>>()
    @Volatile private var expiresAt = 0L

    init {
        val settings = webView.settings
        settings.javaScriptEnabled = true
        if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
            WebSettingsCompat.setSafeBrowsingEnabled(settings, false)
        }
        settings.userAgentString = USER_AGENT
        settings.blockNetworkLoads = true
        webView.addJavascriptInterface(this, JS_INTERFACE)
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                // Everything that can fail is guarded, so an uncaught error means a WebView too old for the script
                if (m.message().contains("Uncaught")) {
                    val e = BadWebViewException("\"${m.message()}\", source: ${m.sourceId()} (${m.lineNumber()})")
                    Log.w(TAG, "WebView can't run BotGuard: ${e.message}")
                    fail(e)
                    waiting.keys.toList().forEach { waiting.remove(it)?.completeExceptionally(e) }
                }
                return super.onConsoleMessage(m)
            }
        }
    }

    private fun load(context: Context) {
        io.execute {
            val html = runCatching { context.assets.open("po_token.html").bufferedReader().use { it.readText() } }
                .getOrElse { return@execute fail(it) }
            main {
                webView.loadDataWithBaseURL(
                    "https://www.youtube.com",
                    // Starts BotGuard once the page is in
                    html.replaceFirst("</script>", "\n$JS_INTERFACE.downloadAndRunBotguard()</script>"),
                    "text/html",
                    "utf-8",
                    null,
                )
            }
        }
    }

    @JavascriptInterface
    fun downloadAndRunBotguard() {
        botGuardRequest(CREATE_URL, "[ \"$REQUEST_KEY\" ]") { body ->
            val challenge = BotGuardData.challenge(body)
            webView.evaluateJavascript(
                """try {
                    data = $challenge
                    runBotGuard(data).then(function (result) {
                        this.webPoSignalOutput = result.webPoSignalOutput
                        $JS_INTERFACE.onRunBotguardResult(result.botguardResponse)
                    }, function (error) {
                        $JS_INTERFACE.onJsInitializationError(error + "\n" + error.stack)
                    })
                } catch (error) {
                    $JS_INTERFACE.onJsInitializationError(error + "\n" + error.stack)
                }""",
                null,
            )
        }
    }

    @JavascriptInterface
    fun onJsInitializationError(error: String) = fail(exceptionForJsError(error))

    @JavascriptInterface
    fun onRunBotguardResult(botguardResponse: String) {
        botGuardRequest(GENERATE_IT_URL, "[ \"$REQUEST_KEY\", \"$botguardResponse\" ]") { body ->
            val (token, seconds) = BotGuardData.integrityToken(body)
            // Ten minutes' margin
            expiresAt = System.currentTimeMillis() + (seconds - 600) * 1000
            webView.evaluateJavascript("this.integrityToken = $token") { ready.complete(this) }
        }
    }

    /** A PO token for [identifier]: a video id for the player request, the visitor id for the stream addresses. */
    fun mint(identifier: String): CompletableFuture<String> {
        val result = CompletableFuture<String>()
        // It goes into JavaScript as text: only the characters video and visitor ids use
        if (!SAFE_ID.matches(identifier)) return result.apply { completeExceptionally(PoTokenException("unexpected identifier")) }
        // The same identifier already on its way: that answer will do for both
        waiting.putIfAbsent(identifier, result)?.let { return it }
        main(onFail = { waiting.remove(identifier)?.completeExceptionally(it) }) {
            webView.evaluateJavascript(
                """try {
                    identifier = "$identifier"
                    u8Identifier = ${BotGuardData.uint8Array(identifier)}
                    poTokenU8 = obtainPoToken(webPoSignalOutput, integrityToken, u8Identifier)
                    poTokenU8String = ""
                    for (i = 0; i < poTokenU8.length; i++) {
                        if (i != 0) poTokenU8String += ","
                        poTokenU8String += poTokenU8[i]
                    }
                    $JS_INTERFACE.onObtainPoTokenResult(identifier, poTokenU8String)
                } catch (error) {
                    $JS_INTERFACE.onObtainPoTokenError(identifier, error + "\n" + error.stack)
                }""",
                null,
            )
        }
        return result
    }

    @JavascriptInterface
    fun onObtainPoTokenError(identifier: String, error: String) {
        waiting.remove(identifier)?.completeExceptionally(exceptionForJsError(error))
    }

    @JavascriptInterface
    fun onObtainPoTokenResult(identifier: String, bytes: String) {
        val future = waiting.remove(identifier) ?: return
        runCatching { BotGuardData.poToken(bytes) }.fold(future::complete, future::completeExceptionally)
    }

    /** The integrity token behind every PO token ran out: tokens made now wouldn't be accepted. */
    val expired: Boolean get() = System.currentTimeMillis() > expiresAt

    /** BotGuard's own service: answered off the main thread, the answer handled on it. Only while starting up. */
    private fun botGuardRequest(url: String, data: String, handle: (String) -> Unit) {
        io.execute {
            val body = runCatching {
                val request = Request.Builder().url(url)
                    .post(data.toRequestBody("application/json+protobuf".toMediaType()))
                    .header("User-Agent", USER_AGENT)
                    .header("Accept", "application/json")
                    .header("x-goog-api-key", GOOGLE_API_KEY)
                    .header("x-user-agent", "grpc-web-javascript/0.1")
                    .build()
                http.newCall(request).execute().use { r ->
                    if (r.code != 200) throw PoTokenException("BotGuard answered ${r.code}")
                    r.body.string()
                }
            }.getOrElse { return@execute fail(it) }
            main { runCatching { handle(body) }.onFailure(::fail) }
        }
    }

    /** Starting up failed: let the WebView go and say why. */
    private fun fail(error: Throwable) {
        if (ready.isDone) return
        main(onFail = { ready.completeExceptionally(error) }) {
            close()
            ready.completeExceptionally(error)
        }
    }

    @MainThread
    fun close() {
        webView.loadUrl("about:blank")
        webView.onPause()
        webView.removeAllViews()
        webView.destroy()
    }

    companion object {
        private const val TAG = "hidara"
        // BotGuard's public key and request key, as YouTube's own pages send them
        private const val GOOGLE_API_KEY = "AIzaSyDyT5W0Jh49F30Pqqtyfdf7pDLFKLJoAnw"
        private const val REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
        private const val CREATE_URL = "https://www.youtube.com/api/jnn/v1/Create"
        private const val GENERATE_IT_URL = "https://www.youtube.com/api/jnn/v1/GenerateIT"
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.3"
        private const val JS_INTERFACE = "PoTokenWebView"
        private val SAFE_ID = Regex("^[A-Za-z0-9_%=.-]{1,200}$")

        private val io = Executors.newCachedThreadPool { r -> Thread(r, "hidara-potoken").apply { isDaemon = true } }
        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

        private fun main(onFail: (Throwable) -> Unit = {}, block: () -> Unit) {
            if (!mainHandler.post(block)) onFail(PoTokenException("Couldn't run on the main thread"))
        }

        /** Loads BotGuard, runs it and gets its integrity token; the future completes once tokens can be minted. */
        fun create(context: Context, http: OkHttpClient): CompletableFuture<PoTokenWebView> {
            val ready = CompletableFuture<PoTokenWebView>()
            main(onFail = { ready.completeExceptionally(it) }) {
                runCatching { PoTokenWebView(context.applicationContext, http, ready).load(context.applicationContext) }
                    .onFailure { ready.completeExceptionally(BadWebViewException(it.message ?: it.javaClass.simpleName)) }
            }
            return ready
        }
    }
}
