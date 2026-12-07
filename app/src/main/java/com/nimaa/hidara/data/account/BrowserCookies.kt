package com.nimaa.hidara.data.account

import android.webkit.CookieManager
import android.webkit.WebStorage

/**
 * The sign-in pages' own cookie jar. It is one jar for every page the app opens, and it is not
 * where hidara keeps a session, so signing out of hidara leaves Google's copy behind: the next
 * sign-in would be waved straight through as the account that was just signed out. This forgets
 * one service's cookies without touching another's (Spotify's sign-in lives in the same jar).
 */
object BrowserCookies {
    private val GOOGLE = listOf(
        "https://music.youtube.com",
        "https://www.youtube.com",
        "https://youtube.com",
        "https://accounts.google.com",
        "https://www.google.com",
        "https://google.com",
    )

    private val SPOTIFY = listOf(
        "https://open.spotify.com",
        "https://accounts.spotify.com",
        "https://www.spotify.com",
        "https://spotify.com",
    )

    /** Forgets the Google and YouTube sign-in the pages are holding. Safe to call from any thread. */
    fun forgetGoogle() = forget(GOOGLE) { host -> listOf(host, "." + host.removePrefix("www.")) }

    /** Forgets the Spotify sign-in the pages are holding, and what its player stored. */
    fun forgetSpotify() = forget(SPOTIFY) { listOf(".spotify.com") }

    private fun forget(origins: List<String>, domains: (String) -> List<String>) {
        // No web view on this phone right now (it can be mid-update): nothing to forget
        val jar = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
        runCatching {
            for (origin in origins) {
                val host = origin.substringAfter("://")
                val names = jar.getCookie(origin).orEmpty().split(';').map { it.substringBefore('=').trim() }.filter { it.isNotEmpty() }
                for (name in names) {
                    // There is no "remove this site's cookies": each one is replaced by an expired one. A cookie
                    // may have been set for the host alone or for the whole domain, and the jar doesn't say which.
                    val gone = "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/"
                    jar.setCookie(origin, gone)
                    domains(host).forEach { jar.setCookie(origin, "$gone; Domain=$it") }
                }
            }
            origins.forEach { WebStorage.getInstance().deleteOrigin(it) }
            jar.flush()
        }
    }
}
