package com.nimaa.hidara.data.stream

import com.nimaa.hidara.data.innertube.YtmAuth
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.exceptions.SignInConfirmNotBotException
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo

/** NewPipeExtractor's network access, done with the app's OkHttp client. */
class NewPipeDownloader(private val client: OkHttpClient) : Downloader() {
    override fun execute(request: org.schabi.newpipe.extractor.downloader.Request): Response {
        val body = request.dataToSend()?.toRequestBody()
            ?: if (request.httpMethod() == "POST") ByteArray(0).toRequestBody() else null
        val builder = Request.Builder()
            .url(request.url())
            .method(request.httpMethod(), body)
            .header("User-Agent", USER_AGENT)
        for ((name, values) in request.headers()) {
            builder.removeHeader(name)
            values.forEach { builder.addHeader(name, it) }
        }
        // Building a stream asks YouTube what plays next as well. Nothing here reads that answer, and
        // it is the slowest request of the lot, so it gets an empty one straight away.
        if (NEXT_PATH in request.url()) return Response(200, "OK", emptyMap(), NO_NEXT, request.url())
        val saved = playerFile(request)
        saved?.takeIf { it.isFile }?.let { file ->
            runCatching { file.readText() }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { text ->
                file.setLastModified(System.currentTimeMillis())
                return Response(200, "OK", emptyMap(), text, request.url())
            }
        }
        client.newCall(builder.build()).execute().use { response ->
            if (response.code == 429) throw ReCaptchaException("reCaptcha challenge requested", request.url())
            val text = response.body.string()
            if (saved != null && response.code == 200 && text.isNotEmpty()) keep(saved, text)
            return Response(
                response.code,
                response.message,
                response.headers.toMultimap(),
                text,
                response.request.url.toString(),
            )
        }
    }

    /**
     * YouTube's player code is a few megabytes and the first solve of it takes seconds, so each
     * version of it is kept on disk. Its address names the version, so a kept copy is never stale.
     */
    private fun playerFile(request: org.schabi.newpipe.extractor.downloader.Request): java.io.File? {
        val dir = playerDir ?: return null
        if (request.httpMethod() != "GET") return null
        val version = PLAYER_JS.find(request.url())?.groupValues ?: return null
        val name = (version[1] + "-" + version[2]).replace(Regex("[^A-Za-z0-9_.-]"), "_").take(120)
        return java.io.File(dir, "$name.js")
    }

    private fun keep(file: java.io.File, text: String) = runCatching {
        file.parentFile?.mkdirs()
        val part = java.io.File(file.parentFile, file.name + ".part")
        part.writeText(text)
        part.renameTo(file)
        // Only the newest few versions are worth keeping
        file.parentFile?.listFiles { f -> f.name.endsWith(".js") }
            ?.sortedByDescending { it.lastModified() }?.drop(3)?.forEach { it.delete() }
    }

    companion object {
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"

        /** Where YouTube's player code is kept between launches; set once by the app. */
        @Volatile var playerDir: java.io.File? = null

        private val PLAYER_JS = Regex("""/s/player/([A-Za-z0-9_-]+)/(.+?\.js)(?:$|\?)""")

        private const val NEXT_PATH = "/youtubei/v1/next"

        /** An up-next answer with nothing in it. The extractor refuses bodies under fifty characters. */
        private const val NO_NEXT = """{"responseContext":{},"contents":{},"currentVideoEndpoint":{},"trackingParams":""}"""
    }
}

/** A playable audio URL for one song, the headers to fetch it with, and when YouTube stops honouring it. */
data class ResolvedStream(
    val videoId: String,
    val url: String,
    val mimeType: String,
    val bitrate: Int,
    val expiresAt: Long,
    val durationMs: Long,
    /** Extra request headers the stream needs (the client's own User-Agent). */
    val headers: Map<String, String> = emptyMap(),
    /** Which route got it, for logs and tests. */
    val via: String = "newpipe",
) {
    /**
     * What the audio cache files this stream's bytes under. It names the format as well as the song:
     * the same song at another quality is a different file, and the two must never be stitched together.
     */
    val cacheKey: String
        get() = if (via == "jiosaavn") "saavn:$videoId:${bitrate}"
            else "yt:$videoId:" + (ITAG.find(url)?.groupValues?.get(1) ?: mimeType.substringAfter('/').ifBlank { "audio" })

    private companion object {
        val ITAG = Regex("""[?&]itag=(\d+)""")
    }
}

/**
 * How much data a stream may use. High tries JioSaavn first (up to 320 kbps AAC without any
 * premium) and falls back to YouTube. Medium takes YouTube's best free audio. Low saves data.
 */
enum class StreamQuality(val maxKbps: Int) {
    High(Int.MAX_VALUE),
    Medium(Int.MAX_VALUE),
    Low(64),
    ;

    /** About how much an hour of listening downloads, in megabytes. */
    val megabytesPerHour: Int
        get() = when (this) {
            High -> 144
            Medium -> 77
            Low -> 29
        }

    /** Whether this quality should try JioSaavn before YouTube. */
    val useJioSaavn: Boolean get() = this == High

    companion object {
        /** By its saved name; the names older versions saved still read. */
        fun named(name: String?): StreamQuality? = when (name) {
            "Normal" -> Medium
            "DataSaver" -> Low
            "Max" -> High
            "Lossless" -> High
            else -> entries.firstOrNull { it.name == name }
        }
    }
}

open class StreamUnavailableException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * YouTube's "Sign in to confirm you're not a bot", after every route was
 * tried. It happens a lot on VPNs and datacenter addresses. The message says
 * what helps, in the same words as the desktop app.
 */
class BotCheckException(val signedIn: Boolean, val onVpn: Boolean = false) : StreamUnavailableException(
    when {
        onVpn -> "YouTube is blocking this VPN server. Switch to another server, or let hidara skip the VPN " +
            "(Split tunneling in your VPN app), then tap Retry."
        signedIn -> "YouTube wants this connection to prove it isn't a bot, even with your account. That happens a lot on " +
            "VPNs: let hidara skip the VPN (split tunneling) or switch servers, then tap Retry."
        else -> "YouTube wants this connection to prove it isn't a bot, which happens a lot on VPNs. Let hidara skip the " +
            "VPN (split tunneling) or switch servers, or connect your YouTube Music account."
    },
)

/**
 * Turns a YouTube video id into an audio stream URL.
 *
 * The usual route asks YouTube directly, as one of its own apps would: a
 * single small request whose answer already holds a plain address, so a song
 * starts without the watch page or YouTube's player code being fetched.
 * NewPipeExtractor, which does read both, is next. When YouTube answers with
 * its bot check (common on VPNs) the rest of the ladder is walked, as the
 * desktop app does: other clients, and the account's cookies when signed in.
 * Each candidate URL must serve real bytes before it's used. Whatever gets
 * through is tried first for the next 30 minutes; when nothing does, songs
 * fail straight away for 5 minutes rather than walking the whole ladder each
 * time.
 */
class StreamResolver(
    private val client: OkHttpClient,
    private val quality: () -> StreamQuality = { StreamQuality.High },
    private val downloadQuality: () -> StreamQuality = { StreamQuality.High },
    private val auth: () -> YtmAuth? = { null },
    /** Whether the phone's connection goes through a VPN, for the message. */
    private val onVpn: () -> Boolean = { false },
    /** Title and artist for a song id, so JioSaavn can be searched. Blocking, called off the main thread. */
    private val songInfo: (String) -> Pair<String, String>? = { null },
    /**
     * PO tokens for a song id under a visitor id (see data/stream/potoken), or null when they can't
     * be made. Blocking, called off the main thread; only asked for once YouTube has shown its bot check.
     */
    private val poTokens: (videoId: String, visitor: String) -> com.nimaa.hidara.data.stream.potoken.PoTokens.Tokens? = { _, _ -> null },
) {
    /** A stream that was found, the quality it was found for, and when the player last read from it (0: never). */
    private class Held(val stream: ResolvedStream, val quality: StreamQuality, @Volatile var playedAt: Long = 0)

    private val cache = ConcurrentHashMap<String, Held>()

    /** Songs being looked up right now, so playback and the read-ahead never both walk the ladder for one song. */
    private val walks = ConcurrentHashMap<String, java.util.concurrent.FutureTask<ResolvedStream>>()
    private val json = Json { ignoreUnknownKeys = true }

    /** For tests and debug builds: replaces the NewPipe route (null result = the usual route), e.g. to simulate a bot check. */
    internal var newPipeRoute: ((String, StreamQuality) -> ResolvedStream?)? = null

    @Volatile private var winner: Route? = null
    @Volatile private var winnerAt = 0L
    @Volatile private var allFailedAt = 0L

    /** Songs YouTube said it can't play (removed, private, region-locked), and when, so asking again waits a while. */
    private val unplayable = ConcurrentHashMap<String, Pair<Long, StreamUnavailableException>>()

    /** YouTube's visitor id. Without one, several clients answer with the bot check even on a home connection. */
    @Volatile private var visitor: String? = null
    @Volatile private var visitorAt = 0L

    /**
     * Forget what the last tries learned: the connection changed (a VPN turned on or off, another
     * network) or the person pressed Retry, so the bot check may be gone.
     */
    fun reset() {
        allFailedAt = 0
        winner = null
        visitor = null
        unplayable.clear()
    }

    /**
     * The phone's connection changed: a VPN turned on or off, or another network. Besides [reset],
     * YouTube addresses found on the old connection are dropped, since YouTube ties each one to the
     * IP that asked for it and would refuse it from the new one. The song playing right now keeps
     * its address (the player asks for a fresh one if it's refused); JioSaavn's aren't tied to an IP.
     */
    fun connectionChanged() {
        reset()
        val now = System.currentTimeMillis()
        cache.entries.removeIf { (_, held) -> held.stream.via != "jiosaavn" && now - held.playedAt > PLAYING_MS }
    }

    /**
     * Gets what the first song needs before one is pressed: the visitor id, and on Wi-Fi or another
     * unmetered link YouTube's player code too (it's kept on disk, so this is usually free). Blocking.
     */
    fun warmUp(unmetered: Boolean) {
        runCatching { visitor() }
        if (unmetered) runCatching { YoutubeJavaScriptPlayerManager.getSignatureTimestamp(WARM_VIDEO) }
    }

    init {
        initNewPipe(client)
    }

    /**
     * The stream already found for a song, while its address is still good. After the quality setting
     * changes (Wi-Fi to mobile data, say) a song found under the old one is found again, except one
     * the player read from in the last few minutes: a song that is playing keeps the file it started
     * with, since the rest of another file can't be joined onto it.
     */
    fun cached(videoId: String): ResolvedStream? {
        val held = cache[videoId] ?: return null
        val now = System.currentTimeMillis()
        if (held.stream.expiresAt - now <= MARGIN_MS) return null
        if (held.quality != quality() && now - held.playedAt > PIN_MS) return null
        return held.stream
    }

    /** The player is reading this song's stream: it keeps this one until it has been left alone a while. */
    fun playing(videoId: String) {
        cache[videoId]?.playedAt = System.currentTimeMillis()
    }

    /** The stream last found for a song, if it's still known. */
    fun known(videoId: String): ResolvedStream? = cache[videoId]?.stream

    private fun find(videoId: String): ResolvedStream {
        val quality = quality()
        return extract(videoId, quality).also { cache[videoId] = Held(it, quality) }
    }

    fun forget(videoId: String) {
        cache.remove(videoId)
    }

    /** Blocking; call off the main thread (ExoPlayer's loader threads are fine). */
    fun resolveBlocking(videoId: String): ResolvedStream {
        cached(videoId)?.let { return it }
        val mine = java.util.concurrent.FutureTask { find(videoId) }
        val running = walks.putIfAbsent(videoId, mine)
        if (running == null) {
            try {
                mine.run()
            } finally {
                walks.remove(videoId, mine)
            }
            return try {
                mine.get()
            } catch (e: java.util.concurrent.ExecutionException) {
                throw e.cause ?: e
            }
        }
        // Someone else is already asking for this song: wait for their answer. If their try was
        // cut short (the read-ahead is dropped whenever the queue changes), ask for ourselves.
        return try {
            running.get()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw java.io.InterruptedIOException("interrupted while finding $videoId")
        } catch (e: Exception) {
            cached(videoId) ?: find(videoId)
        }
    }

    /** A fresh URL at the download quality; not cached, downloads ask once. */
    fun resolveForDownload(videoId: String): ResolvedStream = extract(videoId, downloadQuality())

    suspend fun resolve(videoId: String): ResolvedStream = withContext(Dispatchers.IO) { resolveBlocking(videoId) }

    /**
     * JioSaavn: search by title+artist, and return its AAC stream when found: 320 kbps for High,
     * and no more than [quality] allows otherwise. On a VPN its answers are given longer to arrive.
     */
    private fun tryJioSaavn(videoId: String, quality: StreamQuality): ResolvedStream? = runCatching {
        val (title, artist) = songInfo(videoId) ?: return null
        val stream = JioSaavnService.resolve(title, artist, maxKbps = quality.maxKbps, patient = onVpn()) ?: return null
        val resolved = ResolvedStream(
            videoId = videoId,
            url = stream.url,
            mimeType = "audio/mp4",
            bitrate = stream.kbps ?: 320,
            expiresAt = System.currentTimeMillis() + 24 * 3600_000L,
            durationMs = 0,
            via = "jiosaavn",
        )
        probeSaavn(resolved)
        resolved
    }.onFailure {
        runCatching { android.util.Log.i("hidara", "jiosaavn: ${it.javaClass.simpleName}: ${it.message?.take(160)}") }
    }.getOrNull()

    private fun probeSaavn(stream: ResolvedStream) {
        val request = Request.Builder().url(stream.url).header("Range", "bytes=0-1").build()
        client.newCall(request).execute().use { r ->
            if (r.code != 206 && r.code != 200) throw StreamUnavailableException("jiosaavn stream answered ${r.code}")
        }
    }

    // The ladder

    enum class Route { NewPipe, Account, VisionOs, AndroidVr, IosProducer, Android, TvSimply, WebMusic, Attested }

    private fun routes(quality: StreamQuality): List<Route> {
        val signedIn = auth() != null
        val ladder = buildList {
            add(Route.VisionOs)
            add(Route.AndroidVr)
            add(Route.NewPipe)
            if (signedIn) add(Route.Account)
            add(Route.IosProducer)
            add(Route.Android)
            add(Route.TvSimply)
            add(Route.WebMusic)
            // Last: proves to YouTube that a real browser is asking, which gets past the bot check
            // that walls off VPNs. Making the proof starts a hidden WebView, so it waits its turn.
            add(Route.Attested)
        }
        val sticky = winner?.takeIf { System.currentTimeMillis() - winnerAt < STICKY_MS }
        return if (sticky != null) listOf(sticky) + (ladder - sticky) else ladder
    }

    private fun extract(videoId: String, quality: StreamQuality): ResolvedStream {
        unplayable[videoId]?.let { (at, verdict) ->
            if (System.currentTimeMillis() - at < UNPLAYABLE_MS) throw verdict
            unplayable.remove(videoId)
        }
        // JioSaavn first for High quality: 320 kbps AAC without any premium
        if (quality.useJioSaavn) {
            tryJioSaavn(videoId, quality)?.let { return it }
        }
        // YouTube's bot check walls off many VPN and datacenter addresses. JioSaavn doesn't, so when
        // YouTube refuses, the song comes from there instead, whatever the quality setting, and
        // the person only sees the bot check if JioSaavn doesn't have the song either.
        val fallBack: () -> ResolvedStream? = { if (quality.useJioSaavn) null else tryJioSaavn(videoId, quality) }
        val signedIn = auth() != null
        if (System.currentTimeMillis() - allFailedAt < FAIL_FAST_MS) {
            fallBack()?.let { return it }
            throw BotCheckException(signedIn, onVpn())
        }
        var botCheck = false
        var last: Exception? = null
        // After a full miss, once more with a brand-new visitor id: YouTube often lets a fresh one through
        val second = listOf(Route.VisionOs, Route.AndroidVr, Route.IosProducer, Route.Android)
        val tries = routes(quality).map { it to false } + second.map { it to true }
        for ((route, fresh) in tries) {
            if (fresh && !botCheck) break
            // Only worth its cost once YouTube has asked for proof (or it's what worked last time)
            if (route == Route.Attested && !botCheck && winner != Route.Attested) continue
            if (fresh && route == second.first()) visitor(fresh = true)
            try {
                val stream = attempt(route, videoId, quality)
                if (route != Route.NewPipe) probe(stream)
                // Timed from the first win, so after 30 minutes the usual order gets its turn again.
                val won = route.takeIf { it != Route.Account }
                if (won != null && won != winner) {
                    winner = won
                    winnerAt = System.currentTimeMillis()
                }
                allFailedAt = 0
                return stream
            } catch (e: Exception) {
                last = e
                runCatching { android.util.Log.i("hidara", "route $route${if (fresh) " (fresh)" else ""}: ${e.javaClass.simpleName}: ${e.message?.take(160)}") }
                val bot = isBotCheck(e)
                botCheck = botCheck || bot
                // A song that's private, removed or region-locked won't play by any other route either
                if (route == Route.NewPipe && !bot && e is ContentNotAvailableException) {
                    val verdict = StreamUnavailableException("This song isn't available on YouTube: ${e.message}", e)
                    unplayable[videoId] = System.currentTimeMillis() to verdict
                    throw verdict
                }
            }
        }
        if (botCheck) {
            allFailedAt = System.currentTimeMillis()
            fallBack()?.let { return it }
            throw BotCheckException(signedIn, onVpn())
        }
        // Not a bot check, but nothing from YouTube served (a slow or filtering tunnel, like V2Ray's,
        // refusing or timing out its addresses): JioSaavn, before giving up
        fallBack()?.let { return it }
        throw StreamUnavailableException("Couldn't get this song from YouTube: ${last?.message}", last)
    }

    /** For tests: one route on its own, checked the same way the ladder checks it. */
    internal fun viaRoute(route: Route, videoId: String): ResolvedStream =
        attempt(route, videoId, quality()).also { if (route != Route.NewPipe) probe(it) }

    private fun isBotCheck(e: Throwable): Boolean = generateSequence(e) { it.cause }.any {
        it is SignInConfirmNotBotException || it is BotWall ||
            (it.message?.contains("not a bot", ignoreCase = true) == true)
    }

    private fun attempt(route: Route, videoId: String, quality: StreamQuality): ResolvedStream = when (route) {
        Route.NewPipe -> newPipeRoute?.invoke(videoId, quality) ?: newPipe(videoId, quality)
        Route.Account -> innerTube(WEB_MUSIC, videoId, quality, auth())
        Route.VisionOs -> innerTube(VISIONOS, videoId, quality, null)
        Route.AndroidVr -> innerTube(ANDROID_VR, videoId, quality, null)
        Route.IosProducer -> innerTube(IOS_PRODUCER, videoId, quality, null)
        Route.Android -> innerTube(ANDROID, videoId, quality, null)
        Route.TvSimply -> innerTube(TV_SIMPLY, videoId, quality, null)
        Route.WebMusic -> innerTube(WEB_MUSIC, videoId, quality, null)
        Route.Attested -> {
            val visitorId = visitor() ?: throw StreamUnavailableException("no visitor id for a PO token")
            val tokens = poTokens(videoId, visitorId) ?: throw StreamUnavailableException("no PO token")
            innerTube(WEB_MUSIC, videoId, quality, null, visitorId = visitorId, tokens = tokens)
        }
    }

    private fun newPipe(videoId: String, quality: StreamQuality): ResolvedStream {
        val info = StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$videoId")
        val streams = info.audioStreams.filter { it.isUrl && it.content.isNotBlank() }
        val original = streams.filter { it.audioTrackType == null || it.audioTrackType?.name == "ORIGINAL" }.ifEmpty { streams }
        val byRate = original.sortedBy { kbps(it) }
        val stream = pick(byRate, quality) { kbps(it) } ?: throw StreamUnavailableException("YouTube offered no audio for this song")
        val url = stream.content
        return ResolvedStream(
            videoId = videoId,
            url = url,
            mimeType = stream.format?.mimeType ?: "audio/webm",
            bitrate = kbps(stream),
            expiresAt = expiry(url),
            durationMs = info.duration * 1000,
            headers = headersFor(url),
        )
    }

    /** NewPipe gives the average in kbit/s and the nominal rate in bit/s. */
    private fun kbps(stream: AudioStream): Int =
        if (stream.averageBitrate > 0) stream.averageBitrate else stream.bitrate / 1000

    /** The best stream under the quality's ceiling; when even the smallest is over it, the smallest. */
    private fun <T> pick(byRate: List<T>, quality: StreamQuality, kbps: (T) -> Int): T? =
        byRate.lastOrNull { kbps(it) <= quality.maxKbps } ?: byRate.firstOrNull()

    private fun expiry(url: String): Long =
        EXPIRE.find(url)?.groupValues?.get(1)?.toLongOrNull()?.times(1000) ?: (System.currentTimeMillis() + 5 * 3600_000L)

    // Other YouTube apps' clients (the same set and versions yt-dlp uses)

    private class Client(
        val name: String,
        val version: String,
        val id: Int,
        val host: String,
        val userAgent: String?,
        val needsPlayerJs: Boolean,
        val extra: Map<String, String> = emptyMap(),
        val androidSdk: Int? = null,
    )

    /** The bot check, as an InnerTube player answer says it. */
    private class BotWall(reason: String) : Exception(reason)

    /** A visitor id from YouTube itself (cached for a few hours; [fresh] asks for a new one). */
    private fun visitor(fresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        visitor?.takeIf { !fresh && now - visitorAt < VISITOR_TTL_MS }?.let { return it }
        val id = runCatching {
            val request = Request.Builder().url("https://www.youtube.com/sw.js_data").header("User-Agent", NewPipeDownloader.USER_AGENT).build()
            client.newCall(request).execute().use { r -> VISITOR.find(r.body.string())?.groupValues?.get(1) }
        }.getOrNull()
        if (id != null) {
            visitor = id
            visitorAt = now
        }
        return id ?: visitor
    }

    private fun innerTube(
        c: Client,
        videoId: String,
        quality: StreamQuality,
        account: YtmAuth?,
        visitorId: String? = if (account == null) visitor() else null,
        /** PO tokens: the player one goes in the request, the streaming one on the address. */
        tokens: com.nimaa.hidara.data.stream.potoken.PoTokens.Tokens? = null,
    ): ResolvedStream {
        val sts = if (c.needsPlayerJs) YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId) else null
        val body = buildJsonObject {
            putJsonObject("context") {
                putJsonObject("client") {
                    put("clientName", c.name)
                    put("clientVersion", c.version)
                    put("hl", "en")
                    put("gl", "US")
                    visitorId?.let { put("visitorData", it) }
                    c.extra.forEach { (k, v) -> put(k, v) }
                    c.androidSdk?.let { put("androidSdkVersion", it) }
                }
                account?.profile?.pageId?.let { page -> putJsonObject("user") { put("onBehalfOfUser", page) } }
            }
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            tokens?.let { t -> putJsonObject("serviceIntegrityDimensions") { put("poToken", t.player) } }
            if (sts != null) {
                putJsonObject("playbackContext") {
                    putJsonObject("contentPlaybackContext") {
                        put("html5Preference", "HTML5_PREF_WANTS")
                        put("signatureTimestamp", sts)
                    }
                }
            }
        }
        val origin = "https://${c.host}"
        val request = Request.Builder()
            .url("$origin/youtubei/v1/player?prettyPrint=false")
            .post(body.toString().toRequestBody(JSON_TYPE))
            .header("X-YouTube-Client-Name", c.id.toString())
            .header("X-YouTube-Client-Version", c.version)
            .header("Origin", origin)
            .apply {
                header("User-Agent", c.userAgent ?: NewPipeDownloader.USER_AGENT)
                visitorId?.let { header("X-Goog-Visitor-Id", it) }
                account?.sign(this, origin)
            }
            .build()
        val response = client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw StreamUnavailableException("${c.name} answered ${r.code}")
            json.parseToJsonElement(r.body.string()).jsonObject
        }
        val playability = response["playabilityStatus"]?.jsonObject
        val status = playability?.get("status")?.jsonPrimitive?.contentOrNull
        if (status != "OK") {
            val reason = playability?.get("reason")?.jsonPrimitive?.contentOrNull ?: status.orEmpty()
            if (status == "LOGIN_REQUIRED" || reason.contains("bot", ignoreCase = true)) throw BotWall(reason)
            throw StreamUnavailableException("${c.name}: $reason")
        }
        val data = response["streamingData"]?.jsonObject ?: throw StreamUnavailableException("${c.name}: no streams")
        // Formats without an address are for YouTube's own streaming protocol, which isn't usable here
        val addressed = { f: JsonObject -> f["url"] != null || f["signatureCipher"] != null }
        val formats = (data["adaptiveFormats"] as? JsonArray).orEmpty().map { it.jsonObject }.filter(addressed)
        val audio = formats.filter { it.mime().startsWith("audio/") }
            .sortedBy { it["bitrate"]?.jsonPrimitive?.intOrNull ?: 0 }
        // Some clients offer only the 360p file with sound (itag 18); it plays fine as audio
        val chosen = pick(audio, quality) { (it["bitrate"]?.jsonPrimitive?.intOrNull ?: 0) / 1000 }
            ?: (data["formats"] as? JsonArray).orEmpty().map { it.jsonObject }.filter(addressed).firstOrNull { it.itag() == 18 }
            ?: throw StreamUnavailableException("${c.name}: no audio")
        val url = streamUrl(chosen, videoId, c.needsPlayerJs).let { u -> tokens?.let { "$u&pot=${it.streaming}" } ?: u }
        val duration = (chosen["approxDurationMs"]?.jsonPrimitive?.contentOrNull?.toLongOrNull())
            ?: (response["videoDetails"]?.jsonObject?.get("lengthSeconds")?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.times(1000))
            ?: 0
        return ResolvedStream(
            videoId = videoId,
            url = url,
            mimeType = chosen.mime(),
            bitrate = (chosen["bitrate"]?.jsonPrimitive?.intOrNull ?: 0) / 1000,
            expiresAt = expiry(url),
            durationMs = duration,
            headers = headersFor(url),
            via = c.name.lowercase() + (if (account != null) "+account" else "") + (if (tokens != null) "+pot" else ""),
        )
    }

    private fun JsonObject.mime(): String = this["mimeType"]?.jsonPrimitive?.contentOrNull?.substringBefore(';')?.trim().orEmpty()

    private fun JsonObject.itag(): Int = this["itag"]?.jsonPrimitive?.intOrNull ?: 0

    /** The format's URL, its signature and throttling parameter worked out when the client needs YouTube's player code. */
    private fun streamUrl(format: JsonObject, videoId: String, needsPlayerJs: Boolean): String {
        format["url"]?.jsonPrimitive?.contentOrNull?.let { plain ->
            if (!needsPlayerJs) return plain
            // When YouTube's player code can't be read, try the address as it is; the probe decides
            return runCatching { YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(videoId, plain) }
                .getOrDefault(plain)
        }
        val cipher = format["signatureCipher"]?.jsonPrimitive?.contentOrNull
            ?: throw StreamUnavailableException("stream has no address")
        val parts = cipher.split('&').associate {
            it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
        }
        val base = parts["url"] ?: throw StreamUnavailableException("stream has no address")
        val signature = YoutubeJavaScriptPlayerManager.deobfuscateSignature(videoId, parts["s"].orEmpty())
        val signed = "$base&${parts["sp"] ?: "signature"}=$signature"
        return YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(videoId, signed)
    }

    /**
     * A candidate must actually serve audio bytes before it's trusted (some routes give URLs that 403).
     * The two bytes asked for sit past the first megabyte: some addresses serve the start of a song
     * and then refuse the rest, which would stop the song partway.
     */
    private fun probe(stream: ResolvedStream) {
        val size = CLEN.find(stream.url)?.groupValues?.get(1)?.toLongOrNull() ?: 0
        val at = if (size > DEEP_PROBE + 2) DEEP_PROBE else 0
        val request = Request.Builder().url(stream.url).header("Range", "bytes=$at-${at + 1}")
            .apply { stream.headers.forEach { (k, v) -> header(k, v) } }
            .build()
        client.newCall(request).execute().use { r ->
            if (r.code != 206 && r.code != 200) throw StreamUnavailableException("${stream.via} stream answered ${r.code}")
        }
    }

    companion object {
        private const val MARGIN_MS = 10 * 60_000L
        private const val PIN_MS = 15 * 60_000L
        /** A song the player read from this recently is taken to be the one playing. */
        private const val PLAYING_MS = 60_000L
        private const val STICKY_MS = 30 * 60_000L
        private const val FAIL_FAST_MS = 5 * 60_000L
        private const val VISITOR_TTL_MS = 6 * 3600_000L
        private const val UNPLAYABLE_MS = 10 * 60_000L
        private const val DEEP_PROBE = 1_100_000L
        private val CLEN = Regex("""[?&]clen=(\d+)""")

        /** Any long-lived public video; only used to fetch the current player code. */
        private const val WARM_VIDEO = "jNQXAC9IVRw"
        private val EXPIRE = Regex("""[?&]expire=(\d+)""")
        private val VISITOR = Regex(""""(Cg[A-Za-z0-9_%-]{20,})"""")
        private val JSON_TYPE = "application/json".toMediaType()

        private const val IOS_AGENT = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

        /**
         * The headers to fetch a stream address with. YouTube checks that the bytes are asked for by
         * the same kind of app that asked for the address (the address names it in its c= part), so a
         * phone app's address gets that app's User-Agent and a web address gets a browser's, with the
         * page it came from.
         */
        fun headersFor(url: String): Map<String, String> {
            val client = CLIENT_PARAM.find(url)?.groupValues?.get(1)?.uppercase().orEmpty()
            val app = listOf(IOS_PRODUCER, VISIONOS, ANDROID_VR, ANDROID).firstOrNull { it.name == client }
            return when {
                app?.userAgent != null -> mapOf("User-Agent" to app.userAgent)
                client.startsWith("IOS") -> mapOf("User-Agent" to IOS_AGENT)
                client.startsWith("ANDROID") -> mapOf("User-Agent" to ANDROID.userAgent!!)
                client == "WEB_REMIX" -> web("https://music.youtube.com")
                else -> web("https://www.youtube.com")
            }
        }

        private fun web(origin: String) = mapOf(
            "User-Agent" to NewPipeDownloader.USER_AGENT,
            "Origin" to origin,
            "Referer" to "$origin/",
        )

        private val CLIENT_PARAM = Regex("""[?&]c=([A-Za-z0-9_]+)""")

        private val IOS_PRODUCER = Client(
            name = "IOS_PRODUCER", version = "0.147.945", id = 92, host = "www.youtube.com",
            userAgent = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            needsPlayerJs = false,
            extra = mapOf("deviceMake" to "Apple", "deviceModel" to "iPhone16,2", "osName" to "iPhone", "osVersion" to "18.3.2.22D82"),
        )
        private val VISIONOS = Client(
            name = "VISIONOS", version = "1.02", id = 101, host = "www.youtube.com",
            userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
            needsPlayerJs = false,
            extra = mapOf("deviceMake" to "Apple", "deviceModel" to "RealityDevice17,1", "osName" to "visionOS", "osVersion" to "26.5.23O471"),
        )
        private val ANDROID_VR = Client(
            name = "ANDROID_VR", version = "1.65.10", id = 28, host = "www.youtube.com",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            needsPlayerJs = false,
            extra = mapOf("deviceMake" to "Oculus", "deviceModel" to "Quest 3", "osName" to "Android", "osVersion" to "12L"),
            androidSdk = 32,
        )
        private val ANDROID = Client(
            name = "ANDROID", version = "21.26.364", id = 3, host = "www.youtube.com",
            userAgent = "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip",
            needsPlayerJs = false,
            extra = mapOf("osName" to "Android", "osVersion" to "11"),
            androidSdk = 30,
        )
        private val TV_SIMPLY = Client(
            name = "TVHTML5_SIMPLY", version = "1.0", id = 75, host = "www.youtube.com",
            userAgent = null, needsPlayerJs = true,
        )
        private val WEB_MUSIC = Client(
            name = "WEB_REMIX", version = "1.20260707.12.00", id = 67, host = "music.youtube.com",
            userAgent = null, needsPlayerJs = true,
        )

        @Volatile private var initialised = false

        fun initNewPipe(client: OkHttpClient) {
            if (initialised) return
            synchronized(this) {
                if (initialised) return
                NewPipe.init(NewPipeDownloader(client), Localization("en", "US"))
                initialised = true
            }
        }
    }
}
