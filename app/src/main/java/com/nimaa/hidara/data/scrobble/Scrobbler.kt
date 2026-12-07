package com.nimaa.hidara.data.scrobble

import android.content.Context
import android.util.Log
import com.nimaa.hidara.BuildConfig
import com.nimaa.hidara.data.lyrics.Lrc
import com.nimaa.hidara.data.model.Song
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** One finished listen, waiting to be sent. */
data class Listen(val artist: String, val track: String, val album: String? = null, val durationS: Int? = null, val playedAt: Long, val videoId: String? = null) {
    fun toJson() = buildJsonObject {
        put("artist", artist); put("track", track); put("playedAt", playedAt)
        album?.let { put("album", it) }
        durationS?.let { put("durationS", it) }
        videoId?.let { put("videoId", it) }
    }

    companion object {
        fun fromJson(o: JsonObject): Listen? {
            fun text(k: String) = (o[k] as? JsonPrimitive)?.contentOrNull
            return Listen(
                artist = text("artist") ?: return null,
                track = text("track") ?: return null,
                album = text("album"),
                durationS = (o["durationS"] as? JsonPrimitive)?.intOrNull,
                playedAt = (o["playedAt"] as? JsonPrimitive)?.longOrNull ?: return null,
                videoId = text("videoId"),
            )
        }
    }
}

/** Thrown with Last.fm's own error code, or 16 ("try later") when it couldn't be reached. */
class ScrobbleException(val code: Int, message: String) : IOException(message)

/**
 * Scrobbling to Last.fm and ListenBrainz. Last.fm is approved once in the browser (a token,
 * a yes on last.fm, then a session that doesn't expire); ListenBrainz takes the user token from
 * its settings page. Every counted listen is queued on disk and sent, so plays made offline go
 * out once the phone is back online.
 */
class Scrobbler(context: Context, private val scope: CoroutineScope, http: OkHttpClient) {
    data class State(
        val lastfmHasKey: Boolean = false,
        val lastfmUser: String? = null,
        val lastfmWaiting: Boolean = false,
        val lastfmOn: Boolean = true,
        val lastfmProblem: String? = null,
        val listenBrainzUser: String? = null,
        val listenBrainzOn: Boolean = true,
        val listenBrainzProblem: String? = null,
    )

    private val http = http.newBuilder().callTimeout(20, TimeUnit.SECONDS).build()
    private val prefs = context.getSharedPreferences("scrobble", Context.MODE_PRIVATE)
    private val lastfmQueue = File(context.filesDir, "scrobbles-lastfm.json")
    private val listenBrainzQueue = File(context.filesDir, "scrobbles-listenbrainz.json")
    private val queueLock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    private val _state = MutableStateFlow(read())
    val state: StateFlow<State> = _state.asStateFlow()

    private var waitingFor: String? = null
    private var lastNowPlaying: String? = null
    private var retry: Job? = null

    init {
        // Whatever was left from last time goes out once the app has settled
        scope.launch { delay(20_000); flush() }
    }

    private fun read() = State(
        lastfmHasKey = keys() != null,
        lastfmUser = prefs.getString("lastfmUser", null)?.takeIf { prefs.getString("lastfmSession", null) != null },
        lastfmOn = prefs.getBoolean("lastfmOn", true),
        listenBrainzUser = prefs.getString("lbUser", null)?.takeIf { prefs.getString("lbToken", null) != null },
        listenBrainzOn = prefs.getBoolean("lbOn", true),
    )

    private fun refresh(change: State.() -> State = { this }) {
        val fresh = read()
        _state.value = change(
            fresh.copy(
                lastfmWaiting = waitingFor != null,
                lastfmProblem = _state.value.lastfmProblem,
                listenBrainzProblem = _state.value.listenBrainzProblem,
            ),
        )
    }

    // ---- Last.fm ----

    private fun keys(): Pair<String, String>? {
        val key = prefs.getString("lastfmKey", null).orEmpty()
        val secret = prefs.getString("lastfmSecret", null).orEmpty()
        if (key.length == 32 && secret.length == 32) return key to secret
        return (BuildConfig.LASTFM_KEY to BuildConfig.LASTFM_SECRET).takeIf { it.first.length == 32 && it.second.length == 32 }
    }

    /** The listener's own API account, from last.fm/api/account/create. False when they don't look right. */
    fun setLastfmKeys(key: String, secret: String): Boolean {
        val k = key.trim()
        val s = secret.trim()
        if (!KEY.matches(k) || !KEY.matches(s)) return false
        prefs.edit().putString("lastfmKey", k).putString("lastfmSecret", s).apply()
        refresh { copy(lastfmProblem = null) }
        return true
    }

    private suspend fun call(method: String, params: Map<String, String>, withSession: Boolean = false): JsonObject = withContext(Dispatchers.IO) {
        val (key, secret) = keys() ?: throw ScrobbleException(10, "No Last.fm API key.")
        val all = LinkedHashMap(params)
        all["method"] = method
        all["api_key"] = key
        if (withSession) prefs.getString("lastfmSession", null)?.let { all["sk"] = it }
        all["api_sig"] = lastfmSignature(all, secret)
        all["format"] = "json"
        val form = FormBody.Builder().apply { all.forEach { (k, v) -> add(k, v) } }.build()
        val body = try {
            http.newCall(Request.Builder().url(LASTFM_API).post(form).build()).execute().use { it.body.string() }
        } catch (e: IOException) {
            throw ScrobbleException(16, "Last.fm couldn't be reached: ${e.message}")
        }
        val answer = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: throw ScrobbleException(16, "Last.fm sent something unreadable")
        (answer["error"] as? JsonPrimitive)?.intOrNull?.let { code ->
            throw ScrobbleException(code, (answer["message"] as? JsonPrimitive)?.contentOrNull ?: "Last.fm refused the call")
        }
        answer
    }

    /** Starts Last.fm's approval: returns the page to open, and waits for the yes there. */
    suspend fun connectLastfm(): String? {
        val (key, _) = keys() ?: return null
        refresh { copy(lastfmProblem = null) }
        return try {
            val token = (call("auth.getToken", emptyMap())["token"] as? JsonPrimitive)?.contentOrNull
                ?: throw ScrobbleException(8, "Last.fm sent no token")
            waitingFor = token
            refresh()
            scope.launch { awaitApproval(token) }
            "$LASTFM_AUTH?api_key=$key&token=$token"
        } catch (e: ScrobbleException) {
            refresh { copy(lastfmProblem = e.message) }
            null
        }
    }

    private suspend fun awaitApproval(token: String) {
        val until = System.currentTimeMillis() + APPROVAL_WAIT_MS
        var problem: String? = null
        while (waitingFor == token && System.currentTimeMillis() < until) {
            delay(3_000)
            if (waitingFor != token) return
            try {
                val session = call("auth.getSession", mapOf("token" to token))["session"] as? JsonObject
                val key = (session?.get("key") as? JsonPrimitive)?.contentOrNull ?: throw ScrobbleException(8, "Last.fm sent no session")
                val name = (session["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                prefs.edit().putString("lastfmSession", key).putString("lastfmUser", name).apply()
                waitingFor = null
                refresh { copy(lastfmProblem = null) }
                flush()
                return
            } catch (e: ScrobbleException) {
                if (e.code == NOT_APPROVED_YET || e.code in RETRY_LATER) continue
                problem = e.message
                break
            }
        }
        if (waitingFor == token) {
            waitingFor = null
            refresh { copy(lastfmProblem = problem ?: "Last.fm wasn't approved in time. Try Connect again.") }
        }
    }

    fun cancelLastfm() {
        waitingFor = null
        refresh()
    }

    fun disconnectLastfm() {
        waitingFor = null
        prefs.edit().remove("lastfmSession").remove("lastfmUser").apply()
        scope.launch { queueLock.withLock { lastfmQueue.delete() } }
        refresh { copy(lastfmProblem = null) }
    }

    fun setLastfmOn(on: Boolean) {
        prefs.edit().putBoolean("lastfmOn", on).apply()
        refresh()
        if (on) scope.launch { flush() }
    }

    private val lastfmActive get() = _state.value.lastfmOn && prefs.getString("lastfmSession", null) != null && keys() != null

    // ---- ListenBrainz ----

    /** Checks the token with ListenBrainz and keeps it. False when it was refused. */
    suspend fun connectListenBrainz(token: String): Boolean = withContext(Dispatchers.IO) {
        val t = token.trim()
        if (t.isEmpty()) return@withContext false
        val answer = runCatching {
            http.newCall(Request.Builder().url("$LB_API/1/validate-token").header("Authorization", "Token $t").build())
                .execute().use { json.parseToJsonElement(it.body.string()).jsonObject }
        }.getOrNull()
        val valid = (answer?.get("valid") as? JsonPrimitive)?.contentOrNull == "true"
        if (!valid) {
            refresh { copy(listenBrainzProblem = if (answer == null) "ListenBrainz couldn't be reached." else "ListenBrainz didn't accept that token.") }
            return@withContext false
        }
        val user = (answer?.get("user_name") as? JsonPrimitive)?.contentOrNull.orEmpty()
        prefs.edit().putString("lbToken", t).putString("lbUser", user).apply()
        refresh { copy(listenBrainzProblem = null) }
        flush()
        true
    }

    /** Forget a refused token's message, once the listener has seen it. */
    fun clearListenBrainzProblem() = refresh { copy(listenBrainzProblem = null) }

    fun disconnectListenBrainz() {
        prefs.edit().remove("lbToken").remove("lbUser").apply()
        scope.launch { queueLock.withLock { listenBrainzQueue.delete() } }
        refresh { copy(listenBrainzProblem = null) }
    }

    fun setListenBrainzOn(on: Boolean) {
        prefs.edit().putBoolean("lbOn", on).apply()
        refresh()
        if (on) scope.launch { flush() }
    }

    private val listenBrainzActive get() = _state.value.listenBrainzOn && prefs.getString("lbToken", null) != null

    private fun listenBrainzPost(body: JsonObject): Int {
        val token = prefs.getString("lbToken", null) ?: return 401
        val request = Request.Builder().url("$LB_API/1/submit-listens")
            .header("Authorization", "Token $token")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return try {
            http.newCall(request).execute().use { it.code }
        } catch (_: IOException) {
            -1
        }
    }

    private fun lbMetadata(listen: Listen) = buildJsonObject {
        put("artist_name", listen.artist)
        put("track_name", listen.track)
        listen.album?.let { put("release_name", it) }
        put("additional_info", buildJsonObject {
            listen.durationS?.let { put("duration_ms", it * 1000L) }
            put("media_player", "hidara")
            put("submission_client", "hidara")
            put("submission_client_version", BuildConfig.VERSION_NAME)
            listen.videoId?.let { put("origin_url", "https://music.youtube.com/watch?v=$it"); put("music_service", "music.youtube.com") }
        })
    }

    // ---- Listening ----

    /** What's on right now; purely for show, so failures are dropped. */
    fun nowPlaying(song: Song) {
        if (song.id == lastNowPlaying) return
        if (!lastfmActive && !listenBrainzActive) return
        lastNowPlaying = song.id
        val listen = listenOf(song, System.currentTimeMillis()) ?: return
        scope.launch(Dispatchers.IO) {
            if (lastfmActive) runCatching {
                call(
                    "track.updateNowPlaying",
                    buildMap {
                        put("artist", listen.artist); put("track", listen.track)
                        listen.album?.let { put("album", it) }
                        listen.durationS?.let { put("duration", it.toString()) }
                    },
                    withSession = true,
                )
            }
            if (listenBrainzActive) listenBrainzPost(
                buildJsonObject {
                    put("listen_type", "playing_now")
                    put("payload", buildJsonArray { add(buildJsonObject { put("track_metadata", lbMetadata(listen)) }) })
                },
            )
        }
    }

    /** Files a finished listen: sent now, or as soon as the services can be reached. */
    fun scrobble(song: Song, heardMs: Long, endedAt: Long = System.currentTimeMillis()) {
        if (song.id == lastNowPlaying) lastNowPlaying = null
        if (!lastfmActive && !listenBrainzActive) return
        if (!countsAsScrobble(song.durationMs, heardMs)) return
        val listen = listenOf(song, (endedAt - heardMs) / 1000) ?: return
        scope.launch {
            queueLock.withLock {
                if (lastfmActive) append(lastfmQueue, listen)
                if (listenBrainzActive) append(listenBrainzQueue, listen)
            }
            flush()
        }
    }

    private fun listenOf(song: Song, playedAtSeconds: Long): Listen? {
        val (artist, track) = scrobbleNames(song)
        if (artist.isBlank() || track.isBlank()) return null
        return Listen(
            artist = artist, track = track,
            album = song.album?.title?.takeIf { it.isNotBlank() },
            durationS = song.durationMs?.let { (it / 1000).toInt() }?.takeIf { it > 0 },
            playedAt = playedAtSeconds,
            videoId = song.id.takeIf { !song.isLocalFile },
        )
    }

    private fun load(file: File): List<Listen> =
        runCatching { (json.parseToJsonElement(file.readText()) as JsonArray).mapNotNull { (it as? JsonObject)?.let(Listen::fromJson) } }.getOrDefault(emptyList())

    private fun store(file: File, listens: List<Listen>) {
        if (listens.isEmpty()) { file.delete(); return }
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(JsonArray(listens.map { it.toJson() }).toString())
        tmp.renameTo(file)
    }

    private fun append(file: File, listen: Listen) = store(file, (load(file) + listen).takeLast(MAX_QUEUED))

    private val flushing = Mutex()

    /** Sends waiting listens, oldest first, in batches. */
    suspend fun flush() {
        if (!flushing.tryLock()) return
        try {
            withContext(Dispatchers.IO) {
                if (lastfmActive) flushLastfm()
                if (listenBrainzActive) flushListenBrainz()
            }
        } finally {
            flushing.unlock()
        }
    }

    private suspend fun flushLastfm() {
        while (true) {
            val batch = queueLock.withLock { load(lastfmQueue).take(LASTFM_BATCH) }
            if (batch.isEmpty()) return
            val params = buildMap {
                batch.forEachIndexed { i, l ->
                    put("artist[$i]", l.artist); put("track[$i]", l.track); put("timestamp[$i]", l.playedAt.toString())
                    l.album?.let { put("album[$i]", it) }
                    l.durationS?.let { put("duration[$i]", it.toString()) }
                }
            }
            try {
                call("track.scrobble", params, withSession = true)
                refresh { copy(lastfmProblem = null) }
            } catch (e: ScrobbleException) {
                when {
                    e.code == SESSION_GONE -> {
                        prefs.edit().remove("lastfmSession").apply()
                        refresh { copy(lastfmProblem = "Last.fm signed hidara out. Connect again to keep scrobbling.") }
                        return
                    }
                    // Down or unreachable: the listens stay queued and are tried again in a while
                    e.code in RETRY_LATER -> { retryLater(); return }
                    // Anything else would fail forever, so it goes
                    else -> Log.w("hidara", "Last.fm refused ${batch.size} listens: ${e.message}")
                }
            }
            queueLock.withLock { store(lastfmQueue, load(lastfmQueue).drop(batch.size)) }
        }
    }

    private suspend fun flushListenBrainz() {
        while (true) {
            val batch = queueLock.withLock { load(listenBrainzQueue).take(LB_BATCH) }
            if (batch.isEmpty()) return
            val code = listenBrainzPost(
                buildJsonObject {
                    put("listen_type", if (batch.size == 1) "single" else "import")
                    put("payload", buildJsonArray {
                        batch.forEach { l -> add(buildJsonObject { put("listened_at", l.playedAt); put("track_metadata", lbMetadata(l)) }) }
                    })
                },
            )
            when {
                code in 200..299 -> refresh { copy(listenBrainzProblem = null) }
                code == 401 -> {
                    prefs.edit().remove("lbToken").apply()
                    refresh { copy(listenBrainzProblem = "ListenBrainz no longer accepts the token. Add it again to keep submitting.") }
                    return
                }
                code == -1 || code == 429 || code >= 500 -> { retryLater(); return }
                else -> Log.w("hidara", "ListenBrainz refused ${batch.size} listens ($code)")
            }
            queueLock.withLock { store(listenBrainzQueue, load(listenBrainzQueue).drop(batch.size)) }
        }
    }

    private fun retryLater() {
        if (retry?.isActive == true) return
        retry = scope.launch { delay(RETRY_MS); flush() }
    }

    companion object {
        private const val LASTFM_API = "https://ws.audioscrobbler.com/2.0/"
        private const val LASTFM_AUTH = "https://www.last.fm/api/auth/"
        private const val LB_API = "https://api.listenbrainz.org"
        private const val APPROVAL_WAIT_MS = 5 * 60_000L
        private const val RETRY_MS = 5 * 60_000L
        private const val LASTFM_BATCH = 50
        private const val LB_BATCH = 100
        private const val MAX_QUEUED = 5_000
        /** Last.fm's own codes for "try again later" */
        private val RETRY_LATER = setOf(11, 16, 29)
        private const val NOT_APPROVED_YET = 14
        private const val SESSION_GONE = 9
        private val KEY = Regex("[0-9a-fA-F]{32}")

        /** Last.fm signs a call with the md5 of its sorted parameters and the account's secret. */
        fun lastfmSignature(params: Map<String, String>, secret: String): String {
            val base = params.filterKeys { it != "format" && it != "callback" }.toSortedMap().entries.joinToString("") { it.key + it.value }
            return MessageDigest.getInstance("MD5").digest((base + secret).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        }

        /** The artist and title a listen should be filed under. */
        fun scrobbleNames(song: Song): Pair<String, String> {
            var title = Lrc.cleanTitle(song.title)
            var artist = song.artists.firstOrNull()?.name.orEmpty().removeSuffix(" - Topic").trim()
            // A plain YouTube upload is titled "Artist - Song" under its channel's name
            if (song.isVideo && " - " in title) {
                artist = title.substringBefore(" - ").trim()
                title = title.substringAfter(" - ").trim()
            }
            return artist to title
        }

        /** A listen of a song over 30 s counts once half of it, or four minutes, was heard. */
        fun countsAsScrobble(durationMs: Long?, heardMs: Long): Boolean {
            if (durationMs == null || durationMs <= 0) return heardMs >= 4 * 60_000
            return durationMs > 30_000 && heardMs >= minOf(durationMs / 2, 4 * 60_000L)
        }
    }
}
