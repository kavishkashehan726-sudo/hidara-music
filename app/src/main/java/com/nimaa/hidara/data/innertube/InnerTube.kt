package com.nimaa.hidara.data.innertube

import java.security.MessageDigest
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Which of the signed-in Google accounts ([authUser], 0 for the first) and which of its
 * channels ([pageId], null for the account's own) requests speak for. [dataSyncId] is the
 * id YouTube's web client keeps per profile.
 */
data class YtmProfileId(val authUser: Int = 0, val pageId: String? = null, val dataSyncId: String? = null)

/** A signed-in YouTube Music session: the cookies the sign-in page left behind, and the profile in use. */
class YtmAuth(val cookie: String, val profile: YtmProfileId = YtmProfileId()) {
    /** The cookie YouTube's own web client signs requests with. */
    val sapisid: String? = cookieValue("SAPISID") ?: cookieValue("__Secure-3PAPISID")

    private fun cookieValue(name: String): String? = cookie.split(';')
        .map { it.trim() }
        .firstOrNull { it.startsWith("$name=") }
        ?.substringAfter('=')

    /** `SAPISIDHASH <time>_<sha1(time sapisid origin)>`, as music.youtube.com sends it. */
    fun authorization(origin: String, nowSeconds: Long = System.currentTimeMillis() / 1000): String? {
        val id = sapisid ?: return null
        val digest = MessageDigest.getInstance("SHA-1").digest("$nowSeconds $id $origin".toByteArray())
        val hex = digest.joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${nowSeconds}_$hex"
    }

    /** Signs a request to [origin] as this session and profile. */
    fun sign(request: Request.Builder, origin: String): Request.Builder = request.apply {
        header("Cookie", cookie)
        authorization(origin)?.let { header("Authorization", it) }
        header("X-Goog-AuthUser", profile.authUser.toString())
        profile.pageId?.let { header("X-Goog-PageId", it) }
    }

    /** The `context.user` part of a request body, speaking for the chosen channel. */
    fun user(builder: JsonObjectBuilder) {
        profile.pageId?.let { builder.put("onBehalfOfUser", it) }
    }
}

class InnerTubeException(message: String, val code: Int = 0) : Exception(message)

/**
 * YouTube Music's own web API (the WEB_REMIX client), used for everything
 * except the audio itself: search, home, albums, artists, playlists, up next,
 * lyrics and, when signed in, the account's library and history.
 */
class InnerTube(
    private val http: OkHttpClient,
    private val auth: () -> YtmAuth? = { null },
    private val locale: Locale = Locale.getDefault(),
    /** Cookies YouTube set on a signed-in answer. */
    private val onCookies: (List<String>) -> Unit = {},
) {
    /** YouTube's anonymous session id; sent back so results stay consistent. */
    @Volatile var visitorData: String? = null

    private val json = Json { ignoreUnknownKeys = true }

    private val clientVersion: String =
        "1." + LocalDate.now(ZoneOffset.UTC).minusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE) + ".01.00"

    private fun JsonObjectBuilder.context(account: YtmAuth?) {
        putJsonObject("context") {
            putJsonObject("client") {
                put("clientName", "WEB_REMIX")
                put("clientVersion", clientVersion)
                put("hl", locale.language.ifBlank { "en" })
                put("gl", locale.country.ifBlank { "US" })
                visitorData?.let { put("visitorData", it) }
            }
            putJsonObject("user") {
                put("lockedSafetyMode", false)
                account?.user(this)
            }
        }
    }

    /** POST to a youtubei/v1 endpoint. Signed when there's an account, unless [anonymous]. */
    suspend fun call(
        endpoint: String,
        anonymous: Boolean = false,
        body: JsonObjectBuilder.() -> Unit,
    ): JsonObject = withContext(Dispatchers.IO) {
        val account = if (anonymous) null else auth()
        val payload = buildJsonObject {
            context(account)
            body()
        }
        val request = Request.Builder()
            .url("$BASE/youtubei/v1/$endpoint?prettyPrint=false")
            .post(payload.toString().toRequestBody(JSON))
            .header("User-Agent", USER_AGENT)
            .header("Origin", ORIGIN)
            .header("Referer", "$ORIGIN/")
            .header("X-Origin", ORIGIN)
            .header("X-YouTube-Client-Name", "67")
            .header("X-YouTube-Client-Version", clientVersion)
            .apply {
                visitorData?.let { header("X-Goog-Visitor-Id", it) }
                account?.sign(this, ORIGIN)
            }
            .build()
        http.newCall(request).execute().use { response ->
            // Google refreshes some session cookies as it answers; keep them so the session lasts
            if (request.header("Cookie") != null) response.headers("Set-Cookie").takeIf { it.isNotEmpty() }?.let(onCookies)
            val text = response.body.string()
            if (!response.isSuccessful) {
                throw InnerTubeException("YouTube Music answered ${response.code} to $endpoint", response.code)
            }
            val parsed = json.parseToJsonElement(text).jsonObject
            parsed.at("responseContext", "visitorData").str?.let { if (visitorData == null) visitorData = it }
            parsed
        }
    }

    suspend fun browse(browseId: String, params: String? = null, anonymous: Boolean = false) =
        call("browse", anonymous) {
            put("browseId", browseId)
            params?.let { put("params", it) }
        }

    suspend fun continuation(endpoint: String, token: String) = call(endpoint) { put("continuation", token) }

    suspend fun search(query: String, params: String?) = call("search") {
        put("query", query)
        params?.let { put("params", it) }
    }

    suspend fun suggestions(input: String) = call("music/get_search_suggestions") { put("input", input) }

    /** Up next for a song, or the start of a playlist or radio when there's no song. */
    suspend fun next(videoId: String?, playlistId: String? = null, params: String? = null) = call("next") {
        videoId?.let { put("videoId", it) }
        put("playlistId", playlistId ?: "RDAMVM$videoId")
        params?.let { put("params", it) }
        put("isAudioOnly", true)
        put("enablePersistentPlaylistPanel", true)
        put("tunerSettingValue", "AUTOMIX_SETTING_NORMAL")
    }

    suspend fun player(videoId: String) = call("player") {
        put("videoId", videoId)
        putJsonObject("playbackContext") {
            putJsonObject("contentPlaybackContext") { put("signatureTimestamp", 0) }
        }
    }

    /**
     * youtube.com's own "next" for a video, asked anonymously: the replay heat map behind the
     * Best Part only comes with the web client's answer, never YouTube Music's.
     */
    suspend fun webNext(videoId: String): JsonObject = withContext(Dispatchers.IO) {
        val version = "2." + LocalDate.now(ZoneOffset.UTC).minusDays(1).format(DateTimeFormatter.BASIC_ISO_DATE) + ".01.00"
        val payload = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", "WEB")
                    put("clientVersion", version)
                    put("hl", "en")
                    put("gl", locale.country.ifBlank { "US" })
                    visitorData?.let { put("visitorData", it) }
                }
            }
            put("videoId", videoId)
        }
        val request = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/next?prettyPrint=false")
            .post(payload.toString().toRequestBody(JSON))
            .header("User-Agent", USER_AGENT)
            .header("Origin", "https://www.youtube.com")
            .header("Referer", "https://www.youtube.com/")
            .header("X-YouTube-Client-Name", "1")
            .header("X-YouTube-Client-Version", version)
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw InnerTubeException("YouTube answered ${response.code} to next", response.code)
            json.parseToJsonElement(response.body.string()).jsonObject
        }
    }

    /** A plain GET with the account's cookies, for YouTube's play-tracking URLs. */
    suspend fun ping(url: String): Int = withContext(Dispatchers.IO) {
        val account = auth()
        val request = Request.Builder().url(url).get()
            .header("User-Agent", USER_AGENT)
            .header("Origin", ORIGIN)
            .header("Referer", "$ORIGIN/")
            .apply { if (account != null) header("Cookie", account.cookie) }
            .build()
        http.newCall(request).execute().use { it.code }
    }

    companion object {
        const val ORIGIN = "https://music.youtube.com"
        private const val BASE = ORIGIN
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36"
        private val JSON = "application/json".toMediaType()
    }
}
