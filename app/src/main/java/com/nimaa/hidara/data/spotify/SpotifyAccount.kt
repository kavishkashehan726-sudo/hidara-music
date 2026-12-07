package com.nimaa.hidara.data.spotify

import android.content.Context
import android.util.Log
import android.util.LruCache
import android.webkit.CookieManager
import com.nimaa.hidara.data.account.KeystoreBox
import com.nimaa.hidara.data.model.Song
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Who is signed in to Spotify. */
data class SpotifyMe(val name: String, val photo: String?)

/** One of the person's Spotify playlists, or their Liked Songs ([id] null). [count] is -1 when unknown. */
data class SpotifyPlaylistRef(val id: String?, val name: String, val cover: String?, val count: Int, val owner: String?)

/**
 * The person's own Spotify, linked by signing in on Spotify's page. Only the `sp_dc`
 * session cookie is kept, sealed on this phone.
 *
 * Everything else comes from Spotify's own web player, opened out of sight (see
 * [SpotifyWebToken]): when it shows a page, it asks its API for what's on it, and hidara
 * keeps that query (its name, stored-query hash and the headers the player signed it with)
 * to ask again for the next page of the same list or another search. Queries are taken
 * fresh from the player every [TEMPLATE_LIFE_MS], so they follow the player as it changes.
 *
 * With it: the person's playlists and Liked Songs, to bring into hidara, and Canvas, the
 * looping clip a song shows on Spotify. Spotify's audio is protected, so songs always play
 * from their YouTube Music matches.
 */
class SpotifyAccount(private val context: Context, http: OkHttpClient) {
    private val client = http.newBuilder().callTimeout(25, TimeUnit.SECONDS).build()
    private val prefs = context.getSharedPreferences("spotify", Context.MODE_PRIVATE)
    private val box = KeystoreBox("hidara_spotify")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val lock = Mutex()
    private val templates = java.util.concurrent.ConcurrentHashMap<String, Pair<SpotifyCall, Long>>()
    private val canvases = LruCache<String, String>(120)

    /** The playlist the player keeps Liked Songs in, once it has been seen opening them. */
    @Volatile private var likedUri: String? = null

    private val _linked = MutableStateFlow(prefs.contains(COOKIE))
    val linked: StateFlow<Boolean> = _linked.asStateFlow()

    private val _me = MutableStateFlow(prefs.getString("name", null)?.let { SpotifyMe(it, prefs.getString("photo", null)) })
    val me: StateFlow<SpotifyMe?> = _me.asStateFlow()

    private fun spDc(): String? = prefs.getString(COOKIE, null)?.let { runCatching { box.open(it) }.getOrNull() }

    /**
     * Links the account with the session cookie Spotify's sign-in page left behind. The cookie came
     * from Spotify's own page a moment ago, so it is kept unless the player itself says nobody is
     * signed in with it. The player is opened once to hear that, and whatever it asks about the
     * person's library on the way is kept to ask again later; a player that is slow or doesn't load
     * just now doesn't undo a sign-in. Returns who it is, or null if the player refused the cookie.
     */
    suspend fun link(spDc: String): SpotifyMe? {
        val look = SpotifyWebToken.look(
            context, spDc, LIKED_PATH,
            operations = setOf(LIBRARY, PLAYLIST, PROFILE),
            proof = setOf(LIBRARY, PLAYLIST),
        )
        if (look.signedIn == false) return null
        val seen = look.calls
        val now = System.currentTimeMillis()
        lock.withLock {
            templates.clear()
            seen.forEach { (op, call) -> templates[op] = call to now }
            likedUri = seen[PLAYLIST]?.let(::askedAbout)
        }
        val me = seen[PROFILE]?.let { call -> runCatching { SpotifyGraph.profile(json.parseToJsonElement(call.answer)) }.getOrNull() }
            ?: SpotifyMe("Spotify", null)
        withContext(Dispatchers.IO) {
            prefs.edit().putString(COOKIE, box.seal(spDc)).putString("name", me.name).putString("photo", me.photo).commit()
        }
        _me.value = me
        _linked.value = true
        return me
    }

    fun unlink() {
        prefs.edit().clear().commit()
        templates.clear()
        likedUri = null
        canvases.evictAll()
        _linked.value = false
        _me.value = null
        // The web views' copy of the session goes too, or the next "Connect" would walk straight back in
        com.nimaa.hidara.data.account.BrowserCookies.forgetSpotify()
    }

    /** Liked Songs first, then the person's playlists, as Spotify lists them now. */
    suspend fun playlists(): List<SpotifyPlaylistRef> {
        val out = mutableListOf(SpotifyPlaylistRef(null, LIKED, null, -1, null))
        val seen = HashSet<String>()
        var offset = 0
        while (out.size < MAX_PLAYLISTS) {
            val page = query(
                LIBRARY, LIKED_PATH,
                mapOf("offset" to num(offset), "limit" to num(PAGE), "flatten" to JsonPrimitive(true)),
            )
            // The library's first page says how many Liked Songs there are, so they cost no question of their own
            if (offset == 0) SpotifyGraph.likedCount(page)?.let { out[0] = out[0].copy(count = it) }
            val found = SpotifyGraph.playlists(page).filter { seen.add(it.id!!) }
            out += found
            val total = SpotifyGraph.total(page) ?: 0
            offset += PAGE
            if (found.isEmpty() || offset >= total) break
        }
        return out
    }

    /** The songs of a playlist (or Liked Songs), ready to be matched on YouTube Music. */
    suspend fun list(ref: SpotifyPlaylistRef): SpotifyList {
        val tracks = LinkedHashMap<String, SpotifyTrack>()
        var offset = 0
        while (tracks.size < MAX_TRACKS) {
            val page = if (ref.id == null) {
                likedPage(offset)
            } else {
                query(
                    PLAYLIST, "/playlist/${ref.id}",
                    mapOf("uri" to JsonPrimitive("spotify:playlist:${ref.id}"), "offset" to num(offset), "limit" to num(PAGE)),
                )
            }
            val found = SpotifyGraph.tracks(page).filter { it.uri !in tracks }
            found.forEach { tracks[it.uri] = it.plain() }
            offset += PAGE
            val total = SpotifyGraph.total(page) ?: 0
            if (found.isEmpty() || offset >= total) break
        }
        if (tracks.isEmpty()) throw IOException("There are no songs to bring in from ${ref.name}.")
        return SpotifyList(if (ref.id == null) "liked" else "playlist", ref.id ?: "liked", ref.name, ref.owner, ref.cover, tracks.values.toList())
    }

    /**
     * One page of Liked Songs. The player keeps them in a playlist of their own and opens it like
     * any other; an older player asked for them with a query of its own, which still works here.
     */
    private suspend fun likedPage(offset: Int): JsonObject {
        val paging = mapOf("offset" to num(offset), "limit" to num(PAGE))
        val uri = likedList() ?: return query(LIKED_TRACKS, LIKED_PATH, paging)
        return query(PLAYLIST, LIKED_PATH, paging + ("uri" to JsonPrimitive(uri)))
    }

    /**
     * The playlist Liked Songs are kept in, learnt by watching the player open them. Null when the
     * player lists them the older way instead.
     */
    private suspend fun likedList(): String? = lock.withLock {
        likedUri?.let { return@withLock it }
        val now = System.currentTimeMillis()
        if (templates[LIKED_TRACKS]?.let { (_, at) -> now - at < TEMPLATE_LIFE_MS } == true) return@withLock null
        val cookie = spDc() ?: throw IOException("Connect Spotify first.")
        val seen = SpotifyWebToken.calls(context, cookie, LIKED_PATH, setOf(PLAYLIST, LIKED_TRACKS), all = false)
        seen.forEach { (op, call) -> templates[op] = call to now }
        if (seen.isEmpty()) throw IOException("Spotify isn't answering for your account right now. If it keeps happening, connect it again.")
        seen[PLAYLIST]?.let(::askedAbout).also { likedUri = it }
    }

    private fun askedAbout(call: SpotifyCall): String? =
        runCatching { SpotifyGraph.uriOf(json.parseToJsonElement(call.body)) }.getOrNull()

    /**
     * The Canvas for [song], found by searching Spotify the way its player does (only a close
     * title and artist match counts). Null when there's none, Spotify isn't linked, or it fails.
     */
    suspend fun canvas(song: Song): String? {
        if (!_linked.value || song.isLocalFile || song.isVideo) return null
        canvases.get(song.id)?.let { return it.ifEmpty { null } }
        val url = runCatching { findCanvas(song) }
            .onFailure { Log.w(TAG, "No Canvas for ${song.id}: ${it.message}") }
            .getOrNull()
        canvases.put(song.id, url.orEmpty())
        return url
    }

    private suspend fun findCanvas(song: Song): String? {
        val artist = song.artists.firstOrNull()?.name?.removeSuffix(" - Topic") ?: return null
        val title = SpotifyImport.clean(song.title)
        val answer = query(
            SEARCH, "/search/" + android.net.Uri.encode("$title $artist"),
            mapOf("searchTerm" to JsonPrimitive("$title $artist"), "offset" to num(0), "limit" to num(6), "numberOfTopResults" to num(3)),
        )
        val wanted = SpotifyImport.norm(title)
        val who = SpotifyImport.norm(artist)
        val uri = SpotifyGraph.tracks(answer).firstOrNull { hit ->
            val name = SpotifyImport.norm(SpotifyImport.clean(hit.title))
            val titleOk = name == wanted || name.startsWith("$wanted ") || wanted.startsWith("$name ")
            val artistOk = hit.artists.map(SpotifyImport::norm).any { it == who || it.contains(who) || who.contains(it) }
            titleOk && artistOk
        }?.uri ?: return null
        val signed = lock.withLock { templates[SEARCH]?.first } ?: return null
        return withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url("https://spclient.wg.spotify.com/canvaz-cache/v0/canvases")
                .post(Canvaz.request(uri).toRequestBody(PROTOBUF))
                .apply { signed.headers.forEach { (k, v) -> if (k in PASS_ON) header(k, v) } }
                .header("Accept", "application/protobuf")
                .header("Origin", ORIGIN)
                .header("Referer", "$ORIGIN/")
                .header("User-Agent", BROWSER)
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use null
                Canvaz.firstVideo(response.body.bytes())
            }
        }
    }

    /**
     * Asks the player's query [operation] again with [changes] to its variables. The query is
     * taken from the player (opened at [path]) when there's none yet, it's old, or Spotify
     * turned the last one down.
     */
    private suspend fun query(operation: String, path: String, changes: Map<String, JsonElement>, retried: Boolean = false): JsonObject {
        val template = template(operation, path)
        val body = SpotifyGraph.rewrite(json.parseToJsonElement(template.body) as JsonObject, changes, add = setOf("offset", "limit"))
        val (code, text) = withContext(Dispatchers.IO) {
            val request = Request.Builder().url(template.url)
                .post(body.toString().toRequestBody(JSON_TYPE))
                .apply { template.headers.forEach { (k, v) -> if (k in PASS_ON) header(k, v) } }
                .header("Accept", "application/json")
                .header("Origin", ORIGIN)
                .header("Referer", "$ORIGIN/")
                .header("User-Agent", BROWSER)
                .build()
            client.newCall(request).execute().use { it.code to it.body.string() }
        }
        if ((code == 401 || code == 403) && !retried) {
            lock.withLock { templates.clear() }
            return query(operation, path, changes, retried = true)
        }
        if (code !in 200..299) throw SpotifyHttpException(code)
        val answer = json.parseToJsonElement(text) as? JsonObject ?: throw IOException("Spotify answered oddly.")
        if (answer["data"] == null) throw IOException("Spotify didn't answer that just now. Try again.")
        return answer
    }

    private suspend fun template(operation: String, path: String): SpotifyCall = lock.withLock {
        val now = System.currentTimeMillis()
        templates[operation]?.let { (call, at) -> if (now - at < TEMPLATE_LIFE_MS) return@withLock call }
        val cookie = spDc() ?: throw IOException("Connect Spotify first.")
        val seen = SpotifyWebToken.calls(context, cookie, path, setOf(operation))
        val call = seen[operation]
            ?: throw IOException("Spotify isn't answering for your account right now. If it keeps happening, connect it again.")
        templates[operation] = call to now
        call
    }

    private fun num(value: Int) = JsonPrimitive(value)

    companion object {
        private const val TAG = "SpotifyAccount"
        private const val COOKIE = "sp_dc"
        const val LIKED = "Liked Songs"

        /** Where the player shows Liked Songs, with the library beside them. */
        private const val LIKED_PATH = "/collection/tracks"

        // The player's own query names
        private const val LIBRARY = "libraryV3"
        private const val LIKED_TRACKS = "fetchLibraryTracks"
        private const val PROFILE = "profileAttributes"
        private const val PLAYLIST = "fetchPlaylist"
        private const val SEARCH = "searchDesktop"

        private const val PAGE = 50
        private const val MAX_PLAYLISTS = 300
        private const val MAX_TRACKS = 2_000
        private const val TEMPLATE_LIFE_MS = 40 * 60_000L
        private const val ORIGIN = "https://open.spotify.com"

        /** The player's headers worth passing on: who it is and how it's signed. */
        private val PASS_ON = setOf("authorization", "client-token", "app-platform", "spotify-app-version", "accept-language")
        private val PROTOBUF = "application/x-protobuf".toMediaType()
        private val JSON_TYPE = "application/json;charset=UTF-8".toMediaType()
        private const val BROWSER =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/142.0.0.0 Safari/537.36"
    }
}

class SpotifyHttpException(val code: Int) : IOException(
    when (code) {
        429 -> "Spotify asks to slow down. Try again in a minute."
        403 -> "Spotify didn't allow that for your account."
        else -> "Spotify answered $code."
    },
)

/**
 * The few bytes of protobuf Spotify's Canvas service speaks: a request naming one track,
 * and an answer whose canvases carry a clip address (field 2) and kind (field 4).
 */
internal object Canvaz {
    fun request(trackUri: String): ByteArray {
        val entity = field(1, trackUri.toByteArray())
        return field(1, entity)
    }

    /** The first looping clip's address in an answer, or null. */
    fun firstVideo(answer: ByteArray): String? {
        for ((number, value) in fields(answer)) {
            if (number != 1 || value !is ByteArray) continue
            val canvas = fields(value)
            val url = canvas.firstOrNull { it.first == 2 }?.second as? ByteArray ?: continue
            val kind = canvas.firstOrNull { it.first == 4 }?.second as? Long ?: 0L
            val address = String(url)
            if (!address.startsWith("https://")) continue
            // 0 is a still image, 4 a gif; the rest are videos
            if (kind != 0L && kind != 4L) return address
            if (address.endsWith(".mp4")) return address
        }
        return null
    }

    private fun field(number: Int, bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        varint(out, (number.toLong() shl 3) or 2L)
        varint(out, bytes.size.toLong())
        out.write(bytes)
        return out.toByteArray()
    }

    private fun varint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (v and 0x7FL.inv() != 0L) {
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
        out.write(v.toInt())
    }

    /** (field number, Long for varints or ByteArray for length-delimited) pairs; stops at anything it can't read. */
    fun fields(bytes: ByteArray): List<Pair<Int, Any>> {
        val out = mutableListOf<Pair<Int, Any>>()
        var i = 0
        fun readVarint(): Long? {
            var shift = 0
            var result = 0L
            while (i < bytes.size && shift < 64) {
                val b = bytes[i++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
            return null
        }
        while (i < bytes.size) {
            val key = readVarint() ?: break
            val number = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> out += number to (readVarint() ?: break)
                1 -> { if (i + 8 > bytes.size) break; i += 8 }
                2 -> {
                    val length = readVarint()?.toInt() ?: break
                    if (length < 0 || i + length > bytes.size) break
                    out += number to bytes.copyOfRange(i, i + length)
                    i += length
                }
                5 -> { if (i + 4 > bytes.size) break; i += 4 }
                else -> break
            }
        }
        return out
    }
}
