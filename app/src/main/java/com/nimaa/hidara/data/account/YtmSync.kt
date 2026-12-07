package com.nimaa.hidara.data.account

import com.nimaa.hidara.data.Library
import com.nimaa.hidara.data.Settings
import com.nimaa.hidara.data.innertube.InnerTube
import com.nimaa.hidara.data.innertube.InnerTubeException
import com.nimaa.hidara.data.innertube.Parse
import com.nimaa.hidara.data.innertube.YouTubeMusic
import com.nimaa.hidara.data.innertube.arr
import com.nimaa.hidara.data.innertube.at
import com.nimaa.hidara.data.innertube.find
import com.nimaa.hidara.data.innertube.str
import com.nimaa.hidara.data.innertube.text
import com.nimaa.hidara.data.model.PlaylistItem
import com.nimaa.hidara.data.model.Song
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.add
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The bridge between hidara on this phone and the person's YouTube Music
 * account, which is also how plays travel between the phone and hidara on a
 * computer: each app reports its own plays to the account's history and counts
 * the other's when it reads that history back.
 */
class YtmSync(
    private val scope: CoroutineScope,
    private val api: InnerTube,
    private val music: YouTubeMusic,
    private val store: AccountStore,
    private val library: Library,
    private val settings: Settings,
) {
    data class State(val syncing: Boolean = false, val lastSync: Long? = null, val counted: Int = 0, val problem: String? = null)

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val lock = Mutex()

    val signedIn: Boolean get() = store.current != null

    /** Who is signed in; null when the cookies no longer sign anyone in. */
    suspend fun fetchAccountInfo(): AccountInfo? {
        val menu = api.call("account/account_menu") {}
        val header = menu.find("activeAccountHeaderRenderer") ?: return null
        val info = AccountInfo(
            name = header.at("accountName").text ?: return null,
            handle = header.at("channelHandle").text,
            photo = header.at("accountPhoto", "thumbnails").arr?.lastOrNull().at("url").str,
        )
        store.setInfo(info)
        return info
    }

    /**
     * Every profile the signed-in Google accounts can use: each account and each of its
     * channels (brand accounts). The one in use is marked selected.
     */
    suspend fun profiles(): List<YtmProfile> {
        val answer = api.call("account/accounts_list") {
            put("requestType", "ACCOUNTS_LIST_REQUEST_TYPE_CHANNEL_SWITCHER")
            put("callCircumstance", "SWITCHING_USERS_FULL")
        }
        return YtmProfiles.parse(answer)
    }

    /**
     * Speak for [profile] from now on: its library, likes and history. What was synced from the
     * profile before is forgotten, like signing in afresh, so nothing of one leaks into the other's
     * sync. Returns who is now signed in, or null (and the old profile back) if it doesn't take.
     */
    suspend fun useProfile(profile: YtmProfile): AccountInfo? {
        val before = store.current?.profile ?: return null
        store.useProfile(profile.id)
        val info = runCatching { fetchAccountInfo() }.getOrNull()
        if (info == null) {
            store.useProfile(before)
            runCatching { fetchAccountInfo() }
            return null
        }
        lock.withLock {
            settings.putRaw(SNAPSHOT, null)
            settings.putRaw(OWN, null)
        }
        _state.value = State()
        syncSoon()
        return info
    }

    fun signOut() {
        store.signOut()
        scope.launch {
            settings.putRaw(SNAPSHOT, null)
            settings.putRaw(OWN, null)
        }
        _state.value = State()
    }

    // hidara → YouTube Music

    /** A play on this phone: YouTube Music hears of it, so its history and recommendations include it. */
    fun reportPlay(song: Song) {
        if (!signedIn || song.isLocalFile || !settings.prefs.value.ytmReportPlays) return
        scope.launch {
            lock.withLock {
                val own = readOwn() + PlayHistory.OwnPlay(song.id, System.currentTimeMillis())
                writeOwn(own.takeLast(200))
            }
            runCatching {
                val player = api.player(song.id)
                val base = player.at("playbackTracking", "videostatsPlaybackUrl", "baseUrl").str ?: return@runCatching
                val cpn = (1..16).map { CPN_ALPHABET.random() }.joinToString("")
                api.ping("$base&ver=2&c=WEB_REMIX&cpn=$cpn")
            }
        }
    }

    /** A like or unlike here goes to YouTube Music too. */
    fun rate(song: Song, liked: Boolean) {
        if (!signedIn || song.isLocalFile || !settings.prefs.value.ytmSyncLikes) return
        scope.launch {
            runCatching {
                api.call(if (liked) "like/like" else "like/removelike") {
                    putJsonObject("target") { put("videoId", song.id) }
                }
            }
        }
    }

    suspend fun addToPlaylist(playlistId: String, songs: List<Song>) {
        api.call("browse/edit_playlist") {
            put("playlistId", playlistId.removePrefix("VL"))
            putJsonArray("actions") {
                songs.filterNot { it.isLocalFile }.forEach { song ->
                    add(
                        kotlinx.serialization.json.buildJsonObject {
                            put("action", "ACTION_ADD_VIDEO")
                            put("addedVideoId", song.id)
                            put("dedupeOption", "DEDUPE_OPTION_SKIP")
                        },
                    )
                }
            }
        }
    }

    suspend fun libraryPlaylists(): List<PlaylistItem> {
        val response = api.browse("FEmusic_liked_playlists")
        return response.find("gridRenderer").at("items").arr.orEmpty()
            .mapNotNull { Parse.twoRowItem(it) as? PlaylistItem }
    }

    // YouTube Music → hidara

    fun syncSoon() {
        if (signedIn) scope.launch { sync() }
    }

    suspend fun sync() {
        if (!signedIn) return
        lock.withLock {
            _state.value = _state.value.copy(syncing = true)
            try {
                val prefs = settings.prefs.value
                var counted = 0
                if (prefs.ytmCountElsewhere) counted = readHistory()
                if (prefs.ytmSyncLikes) readLikes()
                _state.value = State(syncing = false, lastSync = System.currentTimeMillis(), counted = _state.value.counted + counted)
            } catch (e: InnerTubeException) {
                val problem = if (e.code == 401 || e.code == 403) {
                    "YouTube Music signed you out. Sign in again to keep your account in hidara."
                } else {
                    "Couldn't reach YouTube Music (${e.message})."
                }
                _state.value = _state.value.copy(syncing = false, problem = problem)
            } catch (e: Exception) {
                _state.value = _state.value.copy(syncing = false, problem = "Couldn't reach YouTube Music.")
            }
        }
    }

    private data class Entry(val label: String, val song: Song)

    private suspend fun history(): List<Entry> {
        val response = api.browse("FEmusic_history")
        val sections = response.at("contents", "singleColumnBrowseResultsRenderer", "tabs", 0, "tabRenderer", "content",
            "sectionListRenderer", "contents").arr.orEmpty()
        return sections.flatMap { section ->
            val shelf = section.at("musicShelfRenderer") ?: return@flatMap emptyList()
            val label = shelf.at("title").text.orEmpty()
            shelf.at("contents").arr.orEmpty().mapNotNull { (Parse.responsiveItem(it) as? Song)?.let { s -> Entry(label, s) } }
        }
    }

    /** Count plays that happened elsewhere since the last look. Returns how many were added. */
    private suspend fun readHistory(): Int {
        val entries = history()
        val now = System.currentTimeMillis()
        val ids = entries.map { it.song.id }
        val before = settings.getRaw(SNAPSHOT)?.split(',')?.filter { it.isNotEmpty() }
        settings.putRaw(SNAPSHOT, ids.take(300).joinToString(","))
        // The first look after signing in is the starting line
        if (before == null) return 0
        val count = PlayHistory.newPlayCount(before, ids)
        if (count == 0) return 0
        var fresh = entries.take(count)
        // Nothing in common with the last look: only trust what the list says is recent
        if (count == ids.size && before.isNotEmpty()) {
            fresh = fresh.filter { now - PlayHistory.playedAt(it.label, now) < 2 * PlayHistory.DAY }
        }
        val (elsewhere, waiting) = PlayHistory.withoutOwn(fresh.map { it.song.id }, readOwn(), now)
        writeOwn(waiting)
        // Oldest first, so the plays land in the order they happened
        val left = elsewhere.toMutableList()
        var added = 0
        for (entry in fresh.reversed()) {
            val i = left.lastIndexOf(entry.song.id)
            if (i < 0) continue
            left.removeAt(i)
            library.recordPlay(
                song = entry.song,
                msPlayed = entry.song.durationMs ?: GUESS_MS,
                skipped = false,
                source = SOURCE,
                at = PlayHistory.playedAt(entry.label, now),
            )
            added++
        }
        return added
    }

    private suspend fun readLikes() {
        val liked = music.playlist("LM", maxSongs = 1000).songs
        val known = library.db.songs().getAll(liked.map { it.id }).associateBy { it.id }
        val now = System.currentTimeMillis()
        liked.forEachIndexed { i, song ->
            if (known[song.id]?.likedAt == null) library.setLiked(song, true, at = now - i)
        }
    }

    private suspend fun readOwn(): List<PlayHistory.OwnPlay> =
        settings.getRaw(OWN)?.split(',')?.mapNotNull { part ->
            val id = part.substringBefore(':')
            val at = part.substringAfter(':').toLongOrNull()
            if (id.isEmpty() || at == null) null else PlayHistory.OwnPlay(id, at)
        }.orEmpty()

    private suspend fun writeOwn(own: List<PlayHistory.OwnPlay>) =
        settings.putRaw(OWN, own.joinToString(",") { "${it.id}:${it.at}" })

    companion object {
        /** Where plays counted from the account's history come from, as on desktop. */
        const val SOURCE = "ytmusic"
        private const val SNAPSHOT = "ytm_snapshot"
        private const val OWN = "ytm_own"
        private const val GUESS_MS = 180_000L
        private const val CPN_ALPHABET = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_"
    }
}
