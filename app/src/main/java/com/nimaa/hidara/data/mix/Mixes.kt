package com.nimaa.hidara.data.mix

import com.nimaa.hidara.data.Settings
import com.nimaa.hidara.data.db.HidaraDb
import com.nimaa.hidara.data.innertube.YouTubeMusic
import com.nimaa.hidara.data.model.AlbumRef
import com.nimaa.hidara.data.model.ArtistRef
import com.nimaa.hidara.data.model.SearchFilter
import com.nimaa.hidara.data.model.Song
import com.nimaa.hidara.data.model.Tuner
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

enum class MixKind { Daily, Mood, Custom }

/** A playlist hidara makes for the person, rebuilt every day. */
data class Mix(
    val id: String,
    val kind: MixKind,
    val title: String,
    val subtitle: String,
    val songs: List<Song>,
    /** What a custom mix was asked for ("calm 90s tamil"). */
    val ask: String? = null,
)

/**
 * Daily mixes, mood and era mixes, and mixes the person asks for, made on the phone
 * from their own plays and YouTube Music radios (no server).
 *
 * - **Daily Mix 1–4:** one per favourite artist. The seed song rotates every day and
 *   the songs from the last two days are left out, so most of a mix is new each day;
 *   a few of the person's own favourites are mixed in.
 * - **Mood and era mixes** (Energetic, Calm, 90s, 2000s...): YouTube Music's radio
 *   tuner for the person's favourite songs ("Pump-up", "Chill", "1990s"...).
 * - **Custom mixes:** words the person types ("calm 90s tamil"), searched, then
 *   tuned the same way.
 */
class Mixes(
    private val scope: CoroutineScope,
    private val music: YouTubeMusic,
    private val db: HidaraDb,
    private val settings: Settings,
) {
    private val _mixes = MutableStateFlow<List<Mix>>(emptyList())
    val mixes: StateFlow<List<Mix>> = _mixes

    private val _building = MutableStateFlow(false)
    val building: StateFlow<Boolean> = _building

    private val lock = Mutex()
    private val calls = Semaphore(3)
    private var loaded = false

    /** Song ids each mix had in its last two builds, left out of the next one. */
    private var recent = mapOf<String, List<String>>()
    private var builtDay = -1L

    fun get(id: String): Mix? = _mixes.value.firstOrNull { it.id == id }

    /**
     * Home opened: show the saved mixes. They're only made here the very first time (or when
     * asked to); the daily remake waits for a quiet moment while music plays ([whilePlaying]),
     * so opening hidara never has to wait for it.
     */
    fun refreshIfStale(force: Boolean = false) {
        scope.launch {
            load()
            if (force || _mixes.value.isEmpty()) rebuild()
        }
    }

    private val startedAt = System.currentTimeMillis()
    private var songsSinceBuild = 0

    /**
     * A new song started. When the mixes are a day old, or enough has been listened to since
     * they were made, they're remade now: hidara has been open a while, the connection is good
     * and nothing busy (a lively chat) is going on.
     */
    fun whilePlaying(goodConnection: Boolean, busy: Boolean) {
        songsSinceBuild++
        if (System.currentTimeMillis() - startedAt < QUIET_AFTER_START_MS || !goodConnection || busy || _building.value) return
        scope.launch {
            load()
            if (builtDay != today() || songsSinceBuild >= REBUILD_AFTER_SONGS) rebuild()
        }
    }

    /** A new mix from the person's words. Returns it once it's made. */
    suspend fun create(ask: String): Mix? {
        val words = ask.trim().replace(Regex("\\s+"), " ")
        if (words.isEmpty()) return null
        load()
        val id = "c" + System.currentTimeMillis()
        val asks = customAsks() + (id to words)
        settings.putRaw(KEY_CUSTOM, encodeAsks(asks))
        val mix = runCatching { buildCustom(id, words, emptySet()) }.getOrNull() ?: return null
        lock.withLock {
            _mixes.value = _mixes.value + mix
            save()
        }
        return mix
    }

    suspend fun delete(id: String) {
        settings.putRaw(KEY_CUSTOM, encodeAsks(customAsks().filterNot { it.first == id }))
        lock.withLock {
            _mixes.value = _mixes.value.filterNot { it.id == id }
            save()
        }
    }

    private suspend fun load() {
        if (loaded) return
        lock.withLock {
            if (loaded) return
            settings.getRaw(KEY_MIXES)?.let(::decode)
            loaded = true
        }
    }

    private suspend fun rebuild() {
        if (_building.value) return
        _building.value = true
        try {
            val made = withContext(Dispatchers.IO) { buildAll() }
            lock.withLock {
                // Each mix remembers what it had, so tomorrow's leaves those out
                recent = made.associate { mix ->
                    mix.id to (mix.songs.map { it.id } + recent[mix.id].orEmpty()).distinct().take(MIX_SIZE * 2)
                }
                builtDay = today()
                songsSinceBuild = 0
                if (made.isNotEmpty()) _mixes.value = made
                save()
            }
        } catch (_: Exception) {
            // Offline: yesterday's mixes stay
        } finally {
            _building.value = false
        }
    }

    private suspend fun buildAll(): List<Mix> = coroutineScope {
        val day = today()
        val now = System.currentTimeMillis()
        val stats = db.plays().songStats(now - 90L * DAY_MS, now + DAY_MS)
        val plays = stats.associate { it.songId to it.plays }
        val played = db.songs().getAll(stats.map { it.songId }.take(400)).map { it.toSong() }
            .filterNot { it.isLocalFile }
            .sortedByDescending { plays[it.id] ?: 0 }
        val liked = db.songs().liked().first().map { it.toSong() }.filterNot { it.isLocalFile }
        val favourites = (played + liked).distinctBy { it.id }
        val dailies = if (favourites.size >= 3) dailyMixes(day, favourites, plays) else emptyList()
        val tuners = dailies.flatMap { it.second }
        val moods = moodMixes(day, tuners)
        val customs = customAsks().map { (id, ask) -> async { runCatching { buildCustom(id, ask, previous(id)) }.getOrNull() } }
            .awaitAll().filterNotNull()
        val local = localMixes(now)
        dailies.map { it.first } + local + moods + customs
    }

    /**
     * Two mixes made only from the person's own plays, no network needed:
     * On repeat (what they've played most this month) and Rediscover (old
     * favourites they haven't played for a month or more).
     */
    private suspend fun localMixes(now: Long): List<Mix> {
        val out = mutableListOf<Mix>()
        val month = db.plays().songStats(now - 30L * DAY_MS, now + DAY_MS)
        val onRepeat = db.songs().getAll(month.filter { it.plays >= 2 }.map { it.songId }.take(60))
            .map { it.toSong() }.filterNot { it.isLocalFile }
            .sortedByDescending { song -> month.firstOrNull { it.songId == song.id }?.plays ?: 0 }
            .take(MIX_SIZE)
        if (onRepeat.size >= 8) out += Mix("on-repeat", MixKind.Daily, "On repeat", artistLine(onRepeat), onRepeat)
        val year = db.plays().songStats(now - 365L * DAY_MS, now - 30L * DAY_MS)
        val playedLately = month.map { it.songId }.toSet()
        val forgotten = year.filter { it.plays >= 2 && it.songId !in playedLately }
        val rediscover = db.songs().getAll(forgotten.map { it.songId }.take(80))
            .map { it.toSong() }.filterNot { it.isLocalFile }
            .shuffled(java.util.Random(today()))
            .take(MIX_SIZE)
        if (rediscover.size >= 8) out += Mix("rediscover", MixKind.Daily, "Rediscover", artistLine(rediscover), rediscover)
        return out
    }

    /** One mix per favourite artist; also returns the radio tuners found on the way. */
    private suspend fun dailyMixes(day: Long, favourites: List<Song>, plays: Map<String, Int>): List<Pair<Mix, List<Tuner>>> =
        coroutineScope {
            val byArtist = favourites.groupBy { it.artists.firstOrNull()?.name?.lowercase() ?: "" }
                .filterKeys { it.isNotEmpty() }
                .entries.sortedByDescending { (_, songs) -> songs.sumOf { (plays[it.id] ?: 0) + 1 } }
                .take(DAILY_MIXES)
            byArtist.mapIndexed { i, (_, songs) ->
                async {
                    val id = "daily-${i + 1}"
                    val seeds = songs.take(6)
                    val seed = seeds[((day + i) % seeds.size).toInt()]
                    val first = radio(seed.id, null, null) ?: return@async null
                    // Every other day the "Discover" take on the same radio, for songs not heard yet
                    val discover = first.second.firstOrNull { it.label == "Discover" }
                        ?.takeIf { day % 2 == 1L }
                        ?.let { radio(null, it.playlistId, it.params)?.first }
                        .orEmpty()
                    val familiar = rotate(songs.filter { it.id != seed.id }, day).take(FAMILIAR)
                    // One radio is about 25 songs: a second seed fills the mix to about 30
                    val second = if (first.first.size + discover.size < MIX_SIZE) {
                        seeds.getOrNull(((day + i + 1) % seeds.size).toInt())?.takeIf { it.id != seed.id }
                            ?.let { radio(it.id, null, null)?.first }.orEmpty()
                    } else emptyList()
                    val fresh = (first.first + discover + second).filter { s -> songs.none { it.id == s.id } }
                    val list = blend(listOf(seed) + familiar, fresh, previous(id))
                    if (list.size < 10) return@async null
                    Mix(id, MixKind.Daily, "Daily Mix ${i + 1}", artistLine(list), list) to first.second
                }
            }.awaitAll().filterNotNull()
        }

    /** Mood and era mixes from the tuners YouTube Music offers for the person's favourites. */
    private suspend fun moodMixes(day: Long, tuners: List<Tuner>): List<Mix> = coroutineScope {
        val byLabel = tuners.groupBy { it.label }
        MOODS.mapNotNull { mood ->
            val options = mood.labels.flatMap { byLabel[it].orEmpty() }
            if (options.isEmpty()) null else mood to options
        }.take(MAX_MOODS).map { (mood, options) ->
            async {
                val id = "mood-${mood.key}"
                val picks = rotate(options, day).take(2)
                val songs = picks.map { tuner -> async { radio(null, tuner.playlistId, tuner.params)?.first.orEmpty() } }
                    .awaitAll().flatten()
                val list = blend(emptyList(), songs, previous(id))
                if (list.size < 10) null else Mix(id, MixKind.Mood, mood.title, artistLine(list), list)
            }
        }.awaitAll().filterNotNull()
    }

    /** "calm 90s tamil": search it, then tune the radios of what came up to the words that name a mood or era. */
    private suspend fun buildCustom(id: String, ask: String, previous: Set<String>): Mix? = coroutineScope {
        val words = ask.lowercase()
        fun said(mood: Mood) = mood.words.any { Regex("(?<![\\w'])${Regex.escape(it)}(?![\\w'])").containsMatchIn(words) }
        val asked = MOODS.filter(::said)
        // Moods first: "calm 90s" wants the calm take on 90s songs
        val wanted = asked.sortedBy { it.era }.flatMap { it.labels }
        // Mood words only steer the radio; the rest (eras included) is what to search for
        val topic = asked.filterNot { it.era }.flatMap { it.words }
            .fold(words) { text, w -> text.replace(Regex("(?<![\\w'])${Regex.escape(w)}(?![\\w'])"), " ") }
            .replace(Regex("\\b(mix|songs?|music|playlist)\\b"), " ").trim().replace(Regex("\\s+"), " ")
        val query = "${topic.ifEmpty { words }} songs"
        val found = calls.withPermit { runCatching { music.search(query, SearchFilter.Songs) }.getOrNull() }
            ?.shelves?.flatMap { it.items }?.filterIsInstance<Song>().orEmpty()
        if (found.isEmpty()) return@coroutineScope null
        val radios = found.take(3).map { seed ->
            async {
                val plain = radio(seed.id, null, null) ?: return@async emptyList()
                val tuned = plain.second.firstOrNull { it.label in wanted }
                tuned?.let { radio(null, it.playlistId, it.params)?.first } ?: plain.first
            }
        }.awaitAll().flatten()
        val list = blend(found.take(FAMILIAR), radios, previous)
        if (list.isEmpty()) null else Mix(id, MixKind.Custom, ask.replaceFirstChar { it.titlecase() }, artistLine(list), list, ask)
    }

    private suspend fun radio(videoId: String?, playlistId: String?, params: String?): Pair<List<Song>, List<Tuner>>? =
        calls.withPermit {
            runCatching { music.next(videoId, playlistId, params) }.getOrNull()?.let { it.songs to it.tuners }
        }

    private fun previous(id: String): Set<String> = recent[id].orEmpty().toSet()


    private fun <T> rotate(list: List<T>, day: Long): List<T> {
        if (list.isEmpty()) return list
        val start = (day % list.size).toInt()
        return list.drop(start) + list.take(start)
    }

    private fun artistLine(songs: List<Song>): String {
        val names = songs.flatMap { it.artists.take(1) }.map { it.name }.filter { it.isNotBlank() }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }.take(3)
        return if (names.size >= 3) "${names[0]}, ${names[1]}, ${names[2]} and more" else names.joinToString(", ")
    }

    private fun today(): Long = LocalDate.now().toEpochDay()

    private suspend fun customAsks(): List<Pair<String, String>> = settings.getRaw(KEY_CUSTOM)?.let { text ->
        runCatching {
            Json.parseToJsonElement(text).jsonArray.map {
                val o = it.jsonObject
                o["id"]!!.jsonPrimitive.content to o["ask"]!!.jsonPrimitive.content
            }
        }.getOrNull()
    }.orEmpty()

    private fun encodeAsks(asks: List<Pair<String, String>>): String =
        JsonArray(asks.map { (id, ask) -> buildJsonObject { put("id", id); put("ask", ask) } }).toString()

    private suspend fun save() {
        val text = buildJsonObject {
            put("day", builtDay)
            putJsonArray("mixes") {
                for (mix in _mixes.value) addJsonObject {
                    put("id", mix.id)
                    put("kind", mix.kind.name)
                    put("title", mix.title)
                    put("subtitle", mix.subtitle)
                    mix.ask?.let { put("ask", it) }
                    putJsonArray("songs") { mix.songs.forEach { add(encodeSong(it)) } }
                }
            }
            put("recent", JsonObject(recent.mapValues { (_, ids) -> JsonArray(ids.map { kotlinx.serialization.json.JsonPrimitive(it) }) }))
        }.toString()
        settings.putRaw(KEY_MIXES, text)
    }

    private fun decode(text: String) = runCatching {
        val root = Json.parseToJsonElement(text).jsonObject
        builtDay = root["day"]?.jsonPrimitive?.longOrNull ?: -1
        _mixes.value = root["mixes"]!!.jsonArray.map { element ->
            val o = element.jsonObject
            fun s(key: String) = o[key]?.jsonPrimitive?.contentOrNull
            Mix(
                id = s("id")!!,
                kind = MixKind.valueOf(s("kind")!!),
                title = s("title").orEmpty(),
                subtitle = s("subtitle").orEmpty(),
                songs = o["songs"]!!.jsonArray.mapNotNull { decodeSong(it.jsonObject) },
                ask = s("ask"),
            )
        }
        recent = root["recent"]?.jsonObject?.mapValues { (_, ids) -> ids.jsonArray.map { it.jsonPrimitive.content } }.orEmpty()
    }

    private fun encodeSong(song: Song) = buildJsonObject {
        put("id", song.id)
        put("title", song.title)
        putJsonArray("artists") { song.artists.forEach { a -> addJsonObject { put("name", a.name); a.id?.let { put("id", it) } } } }
        song.album?.let { put("album", it.title); put("albumId", it.id) }
        song.durationMs?.let { put("duration", it) }
        song.thumbnail?.let { put("thumb", it) }
        put("video", song.isVideo)
    }

    private fun decodeSong(o: JsonObject): Song? {
        fun s(key: String) = o[key]?.jsonPrimitive?.contentOrNull
        val albumId = s("albumId")
        return Song(
            id = s("id") ?: return null,
            title = s("title").orEmpty(),
            artists = o["artists"]?.jsonArray?.map { a ->
                val ao = a.jsonObject
                ArtistRef(ao["name"]?.jsonPrimitive?.contentOrNull.orEmpty(), ao["id"]?.jsonPrimitive?.contentOrNull)
            }.orEmpty(),
            album = if (albumId != null) AlbumRef(s("album").orEmpty(), albumId) else null,
            durationMs = o["duration"]?.jsonPrimitive?.longOrNull,
            thumbnail = s("thumb"),
            isVideo = o["video"]?.jsonPrimitive?.booleanOrNull == true,
        )
    }

    /** A mood or era: YouTube Music's tuner names for it, and the words a person might type. */
    private data class Mood(val key: String, val title: String, val labels: List<String>, val words: List<String>) {
        val era: Boolean get() = labels.all { it.endsWith("0s") }
    }

    companion object {
        private const val KEY_MIXES = "mixes"
        private const val KEY_CUSTOM = "mix_custom"
        private const val MIX_SIZE = 30
        /** Mixes are remade while music plays, never in hidara's first minutes */
        private const val QUIET_AFTER_START_MS = 4 * 60_000L
        private const val REBUILD_AFTER_SONGS = 40
        private const val FAMILIAR = 6
        private const val DAILY_MIXES = 4
        private const val MAX_MOODS = 8
        private const val DAY_MS = 24 * 60 * 60_000L

        private val MOODS = listOf(
            Mood("energetic", "Energetic", listOf("Pump-up", "Upbeat", "Party", "Workout"),
                listOf("energetic", "energy", "hype", "pump", "pump-up", "upbeat", "workout", "gym", "party", "dance")),
            Mood("calm", "Calm", listOf("Chill", "Downbeat", "Sleep", "Relax"),
                listOf("calm", "chill", "relax", "relaxing", "soft", "slow", "sleep", "sad", "lofi", "lo-fi")),
            Mood("90s", "90s", listOf("1990s"), listOf("90s", "90's", "1990s", "nineties")),
            Mood("2000s", "2000s", listOf("2000s"), listOf("2000", "2000s", "00s", "2000's")),
            Mood("2010s", "2010s", listOf("2010s"), listOf("2010", "2010s", "10s")),
            Mood("80s", "80s", listOf("1980s"), listOf("80s", "80's", "1980s", "eighties")),
            Mood("romance", "Romance", listOf("Romance"), listOf("romance", "romantic", "love")),
            Mood("focus", "Focus", listOf("Focus"), listOf("focus", "study", "studying", "work")),
            Mood("2020s", "2020s", listOf("2020s"), listOf("2020s", "new", "latest")),
        )
    }
}

/**
 * The mix: a few known songs spread through new ones. Songs from the last two
 * days are left out while there are enough others; no artist more than three times.
 */
internal fun blend(known: List<Song>, fresh: List<Song>, previous: Set<String>, size: Int = 30): List<Song> {
    val knownIds = known.map { it.id }.toSet()
    val candidates = fresh.distinctBy { it.id }.filter { it.id !in knownIds }
    val unheard = candidates.filter { it.id !in previous }
    val pool = if (unheard.size >= size - known.size) unheard else unheard + candidates.filter { it.id in previous }
    val perArtist = mutableMapOf<String, Int>()
    fun fits(song: Song): Boolean {
        val artist = song.artists.firstOrNull()?.name?.lowercase() ?: return true
        val count = perArtist[artist] ?: 0
        if (count >= 3) return false
        perArtist[artist] = count + 1
        return true
    }
    val newOnes = pool.filter(::fits)
    val out = mutableListOf<Song>()
    var k = 0
    var n = 0
    while (out.size < size && (k < known.size || n < newOnes.size)) {
        // A known song first, then one every five
        if (k < known.size && (out.size % 5 == 0 || n >= newOnes.size)) out += known[k++] else if (n < newOnes.size) out += newOnes[n++]
    }
    return out
}
