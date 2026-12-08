/*
 * Adapted from NewPipe (https://github.com/TeamNewPipe/NewPipe), app/src/main/java/org/schabi/newpipe/util/potoken,
 * GPL-3.0-or-later, like hidara.
 */
package com.nimaa.hidara.data.stream.potoken

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * PO tokens for a song, made on this phone by [PoTokenWebView]. YouTube asks connections it
 * doesn't trust, VPNs above all, to prove they're a real browser; a player request that carries
 * [Tokens.player] and stream addresses that carry [Tokens.streaming] are let through.
 */
class PoTokens(private val context: Context, private val http: OkHttpClient) {
    /** A song's tokens: [player] is for its player request, [streaming] for its addresses, both tied to [visitor]. */
    class Tokens(val visitor: String, val player: String, val streaming: String)

    private val lock = Any()
    private var generator: PoTokenWebView? = null
    /** The streaming token for each visitor id: made once per visitor and generator. */
    private val streaming = HashMap<String, String>()
    /** This phone's WebView can't run BotGuard: don't try again until the app restarts. */
    @Volatile private var broken = false

    /** Whether there's a WebView to make tokens with at all. */
    private val webViewThere by lazy { runCatching { CookieManager.getInstance() }.isSuccess }

    /** Tokens for [videoId] under [visitor], or null when they can't be made here. Blocking, never on the main thread. */
    fun forSong(videoId: String, visitor: String): Tokens? {
        if (broken || !webViewThere) return null
        return try {
            make(videoId, visitor, again = false)
        } catch (e: Exception) {
            val cause = (e as? ExecutionException)?.cause ?: e
            if (cause is BadWebViewException) broken = true
            Log.i("hidara", "po token: ${cause.javaClass.simpleName}: ${cause.message?.take(160)}")
            null
        }
    }

    private fun make(videoId: String, visitor: String, again: Boolean): Tokens {
        val (gen, fresh) = synchronized(lock) {
            val current = generator
            if (current == null || again || current.expired) {
                current?.let { old -> Handler(Looper.getMainLooper()).post { old.close() } }
                generator = null
                streaming.clear()
                val made = PoTokenWebView.create(context, http).get(START_S, TimeUnit.SECONDS)
                generator = made
                made to true
            } else {
                current to false
            }
        }
        return try {
            // The streaming token has to be made before any player token
            val streamingToken = synchronized(lock) {
                streaming[visitor] ?: gen.mint(visitor).get(MINT_S, TimeUnit.SECONDS).also { streaming[visitor] = it }
            }
            val player = gen.mint(videoId).get(MINT_S, TimeUnit.SECONDS)
            Tokens(visitor, player, streamingToken)
        } catch (e: Exception) {
            // The page may have been lost while hidara was in the background: once more from scratch
            if (fresh) throw e
            make(videoId, visitor, again = true)
        }
    }

    private companion object {
        /** Loading BotGuard, running it, and its two requests: slow tunnels included. */
        const val START_S = 30L
        const val MINT_S = 10L
    }
}
