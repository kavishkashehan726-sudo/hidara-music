package com.nimaa.hidara.data.stream

import android.content.Context
import java.io.File
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException

/**
 * Debug builds only: YouTube's bot check on demand, since a real one needs a
 * VPN. With files/debug-botcheck containing "default", the extractor's route
 * is walled (the direct ones still answer); with "all", every route is.
 *
 *   adb shell run-as com.nimaa.hidara sh -c 'echo all > files/debug-botcheck'
 */
internal object DebugBotCheck {
    private const val WALL = """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm you're not a bot"}}"""

    private fun mode(context: Context): String? =
        File(context.filesDir, "debug-botcheck").takeIf { it.exists() }?.readText()?.trim()

    fun wrap(context: Context, http: OkHttpClient): OkHttpClient = http.newBuilder().addInterceptor { chain ->
        val request = chain.request()
        if (mode(context) == "all" && request.url.encodedPath.endsWith("/youtubei/v1/player")) {
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(WALL.toResponseBody("application/json".toMediaType()))
                .build()
        } else {
            chain.proceed(request)
        }
    }.build()

    fun attach(context: Context, resolver: StreamResolver) {
        resolver.newPipeRoute = { _, _ ->
            if (mode(context) != null) throw SignInConfirmNotBotException("Sign in to confirm you're not a bot")
            null
        }
    }
}
