package com.nimaa.hidara.data.cloud

import com.nimaa.hidara.data.Library
import com.nimaa.hidara.data.db.HidaraDb
import com.nimaa.hidara.data.db.PlayEntity
import com.nimaa.hidara.data.db.PlaylistEntity
import com.nimaa.hidara.data.db.SavedAlbumEntity
import com.nimaa.hidara.data.db.SavedArtistEntity
import com.nimaa.hidara.data.db.SongEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

data class SyncState(val running: Boolean = false, val error: String? = null)

/**
 * Keeps this phone and the account in step. What changed here goes up, what changed
 * elsewhere comes down, and where both changed the same thing the later edit wins.
 * Plays are only ever added (each has a name of its own, so none is counted twice);
 * likes, playlists and saved albums and artists carry the time of their last change.
 *
 * It never gets in the way: a failure (no network, a slow server) leaves everything
 * where it was and the next attempt picks up from the same place.
 */
class CloudSync(
    private val scope: CoroutineScope,
    private val account: CloudAccount,
    private val api: CloudApi,
    private val db: HidaraDb,
) {
    private val _state = MutableStateFlow(SyncState())
    val state: StateFlow<SyncState> = _state.asStateFlow()

    private val lock = Mutex()
    private var pending: Job? = null

    /** Something changed here: send it soon, after a short wait so a burst of changes goes up together. */
    fun poke() {
        if (!account.signedIn) return
        pending?.cancel()
        pending = scope.launch {
            delay(12_000)
            run()
        }
    }

    /** Sync now, e.g. right after signing in or when the person asks. */
    fun now() {
        pending?.cancel()
        scope.launch { run() }
    }

    /** The app came to the front: catch up, unless that was done a moment ago. */
    fun resumed() {
        if (!account.signedIn) return
        if (System.currentTimeMillis() - account.lastSyncAt < 3 * 60_000) return
        scope.launch { run() }
    }

    private suspend fun run() {
        if (!lock.tryLock()) return
        try {
            val token = account.token ?: return
            _state.value = SyncState(running = true)
            if (account.cursor == 0L) prepareFirst()
            var rounds = 0
            while (rounds++ < 40) {
                val more = round(token)
                if (!more) break
            }
            account.lastSyncAt = System.currentTimeMillis()
            _state.value = SyncState()
        } catch (error: CloudException) {
            if (error.status == 401) account.refresh()
            _state.value = SyncState(error = error.message)
        } catch (error: Exception) {
            _state.value = SyncState(error = "Couldn't reach your account just now.")
        } finally {
            if (_state.value.running) _state.value = SyncState()
            lock.unlock()
        }
    }

    /** A first sync (or the first for this account): everything here counts as new to the account. */
    private suspend fun prepareFirst() {
        db.songs().markAllLikesDirty()
        db.plays().markAllUnpushed()
        db.playlists().markAllDirty()
        db.saved().markAllAlbumsDirty()
        db.saved().markAllArtistsDirty()
    }

    /** One exchange; true when there is more to send or fetch. */
    private suspend fun round(token: String): Boolean {
        val likes = db.songs().dirtyLikes()
        val plays = db.plays().unpushed(PLAYS_PER_ROUND)
        val playlists = db.playlists().dirty()
        val albums = db.saved().dirtyAlbums()
        val artists = db.saved().dirtyArtists()

        val playSongs = db.songs().getAll(plays.map { it.songId }.distinct()).associateBy { it.id }
        // Plays of files on this phone mean nothing elsewhere
        val sendablePlays = plays.filter { playSongs[it.songId]?.localUri == null }
        val songIds = LinkedHashSet<String>().apply {
            likes.forEach { add(it.id) }
            sendablePlays.forEach { add(it.songId) }
        }
        val playlistSongs = playlists.associate { it.uid to db.playlists().songIds(it.id) }
        playlistSongs.values.forEach { songIds.addAll(it) }
        val known = db.songs().getAll(songIds.toList()).filter { it.localUri == null }

        val body = buildJsonObject {
            put("since", JsonPrimitive(account.cursor))
            put("songs", JsonArray(known.map { buildJsonObject { put("id", JsonPrimitive(it.id)); put("data", songData(it)) } }))
            put("likes", JsonArray(likes.filter { it.localUri == null }.map {
                buildJsonObject {
                    put("id", JsonPrimitive(it.id))
                    put("liked", JsonPrimitive(it.likedAt != null))
                    put("at", JsonPrimitive(it.likeChangedAt.takeIf { at -> at > 0 } ?: it.likedAt ?: System.currentTimeMillis()))
                }
            }))
            put("plays", JsonArray(sendablePlays.map {
                buildJsonObject {
                    put("id", JsonPrimitive(it.uid)); put("songId", JsonPrimitive(it.songId)); put("at", JsonPrimitive(it.playedAt))
                    put("ms", JsonPrimitive(it.msPlayed)); put("skipped", JsonPrimitive(it.skipped)); put("source", JsonPrimitive(it.source))
                }
            }))
            put("playlists", JsonArray(playlists.map { p ->
                buildJsonObject {
                    put("uid", JsonPrimitive(p.uid)); put("name", JsonPrimitive(p.name)); put("description", JsonPrimitive(p.description))
                    // A picture chosen on this phone stays on it; only links go to the account
                    put("thumbnail", p.thumbnail?.takeIf { it.startsWith("http") }?.let(::JsonPrimitive) ?: JsonNull)
                    put("ytmId", p.ytmId?.let(::JsonPrimitive) ?: JsonNull)
                    put("songs", JsonArray((playlistSongs[p.uid] ?: emptyList()).filterNot { id -> id.startsWith("local") }.map(::JsonPrimitive)))
                    put("updatedAt", JsonPrimitive(p.updatedAt)); put("deleted", JsonPrimitive(p.deleted))
                }
            }))
            put("saved", buildJsonArray {
                albums.forEach {
                    add(buildJsonObject {
                        put("kind", JsonPrimitive("album")); put("id", JsonPrimitive(it.id)); put("saved", JsonPrimitive(!it.deleted)); put("at", JsonPrimitive(it.savedAt))
                        put("data", buildJsonObject {
                            put("title", JsonPrimitive(it.title)); put("artists", JsonPrimitive(it.artistNames))
                            put("year", it.year?.let(::JsonPrimitive) ?: JsonNull); put("thumbnail", it.thumbnail?.let(::JsonPrimitive) ?: JsonNull)
                        })
                    })
                }
                artists.forEach {
                    add(buildJsonObject {
                        put("kind", JsonPrimitive("artist")); put("id", JsonPrimitive(it.id)); put("saved", JsonPrimitive(!it.deleted)); put("at", JsonPrimitive(it.savedAt))
                        put("data", buildJsonObject {
                            put("name", JsonPrimitive(it.name)); put("thumbnail", it.thumbnail?.let(::JsonPrimitive) ?: JsonNull)
                        })
                    })
                }
            })
        }

        val answer = api.sync(token, body)

        // Sent: what was dirty stays dirty only if it changed again while this was in flight
        db.songs().likesSent(likes.map { it.id }, likes.maxOfOrNull { it.likeChangedAt } ?: 0)
        db.plays().markPushed(plays.map { it.uid })
        playlists.forEach { db.playlists().sent(it.uid, it.updatedAt) }
        albums.forEach { db.saved().albumSent(it.id, it.savedAt) }
        artists.forEach { db.saved().artistSent(it.id, it.savedAt) }

        apply(answer)
        (answer["cursor"] as? JsonPrimitive)?.longOrNull?.let { account.cursor = it }
        val more = (answer["more"] as? JsonPrimitive)?.booleanOrNull == true
        return more || plays.size >= PLAYS_PER_ROUND
    }

    // What the account sent back

    private suspend fun apply(answer: JsonObject) {
        for (item in answer["songs"].array()) {
            val song = item as? JsonObject ?: continue
            db.songs().insertIfNew(songFromSync(song) ?: continue)
        }
        for (item in answer["likes"].array()) {
            val like = item as? JsonObject ?: continue
            val id = like.text("id") ?: continue
            val at = like.long("at") ?: continue
            val liked = (like["liked"] as? JsonPrimitive)?.booleanOrNull == true
            db.songs().applyLike(id, if (liked) at else null, at)
        }
        val fresh = answer["plays"].array().mapNotNull { item ->
            val play = item as? JsonObject ?: return@mapNotNull null
            PlayEntity(
                songId = play.text("songId") ?: return@mapNotNull null,
                playedAt = play.long("at") ?: return@mapNotNull null,
                msPlayed = play.long("ms") ?: 0,
                skipped = (play["skipped"] as? JsonPrimitive)?.booleanOrNull == true,
                source = play.text("source").orEmpty(),
                uid = play.text("id") ?: return@mapNotNull null,
                pushed = true,
            )
        }
        if (fresh.isNotEmpty()) db.plays().insertAll(fresh)
        for (item in answer["playlists"].array()) (item as? JsonObject)?.let { mergePlaylist(it) }
        for (item in answer["saved"].array()) (item as? JsonObject)?.let { mergeSaved(it) }
    }

    private suspend fun mergePlaylist(remote: JsonObject) {
        val uid = remote.text("uid") ?: return
        val updatedAt = remote.long("updatedAt") ?: return
        val deleted = (remote["deleted"] as? JsonPrimitive)?.booleanOrNull == true
        val songs = remote["songs"].array().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
        val local = db.playlists().byUid(uid)
        if (local == null) {
            if (deleted) return
            val id = db.playlists().insert(
                PlaylistEntity(
                    name = remote.text("name") ?: "Untitled", createdAt = updatedAt, ytmId = remote.text("ytmId"),
                    thumbnail = remote.text("thumbnail"), uid = uid, description = remote.text("description").orEmpty(),
                    updatedAt = updatedAt, deleted = false, dirty = false, origin = if (remote.text("ytmId") != null) "ytmusic" else null,
                ),
            )
            db.playlists().replaceSongsQuietly(id, songs)
            return
        }
        // This phone's own newer edit wins and goes up next round; otherwise take what the account has
        if (updatedAt <= local.updatedAt) return
        // A picture chosen on this phone isn't replaced by a playlist with no picture of its own
        val thumbnail = remote.text("thumbnail") ?: local.thumbnail?.takeIf { it.startsWith("file") }
        db.playlists().applyRemote(local.id, remote.text("name") ?: local.name, remote.text("description").orEmpty(), thumbnail, remote.text("ytmId"), updatedAt, deleted)
        db.playlists().replaceSongsQuietly(local.id, songs)
    }

    private suspend fun mergeSaved(remote: JsonObject) {
        val id = remote.text("id") ?: return
        val at = remote.long("at") ?: return
        val saved = (remote["saved"] as? JsonPrimitive)?.booleanOrNull == true
        val data = remote["data"] as? JsonObject ?: return
        when (remote.text("kind")) {
            "album" -> {
                val local = db.saved().album(id)
                if (local != null && local.savedAt >= at) return
                db.saved().saveAlbum(
                    SavedAlbumEntity(id, data.text("title").orEmpty(), data.text("artists").orEmpty(), data.text("year"), data.text("thumbnail"), at, deleted = !saved, dirty = false),
                )
            }
            "artist" -> {
                val local = db.saved().artist(id)
                if (local != null && local.savedAt >= at) return
                db.saved().saveArtist(SavedArtistEntity(id, data.text("name").orEmpty(), data.text("thumbnail"), at, deleted = !saved, dirty = false))
            }
        }
    }

    private companion object {
        const val PLAYS_PER_ROUND = 1500
    }
}

/** A song as the account stores it: `{id, data: {title, artists, ...}}`, the same shape on phone and PC. */
internal fun songData(song: SongEntity) = buildJsonObject {
    put("title", JsonPrimitive(song.title))
    put("artists", JsonPrimitive(song.artistNames)); put("artistIds", JsonPrimitive(song.artistIds))
    put("albumTitle", song.albumTitle?.let(::JsonPrimitive) ?: JsonNull); put("albumId", song.albumId?.let(::JsonPrimitive) ?: JsonNull)
    put("durationMs", song.durationMs?.let(::JsonPrimitive) ?: JsonNull)
    put("thumbnail", song.thumbnail?.let(::JsonPrimitive) ?: JsonNull)
    put("isVideo", JsonPrimitive(song.isVideo))
}

/** The other way: a song the account sent, or null when it can't be read. */
internal fun songFromSync(song: JsonObject): SongEntity? {
    val id = song.text("id") ?: return null
    val data = song["data"] as? JsonObject ?: return null
    val title = data.text("title") ?: return null
    return SongEntity(
        id = id, title = title,
        artistNames = data.text("artists").orEmpty(), artistIds = data.text("artistIds").orEmpty(),
        albumTitle = data.text("albumTitle"), albumId = data.text("albumId"),
        durationMs = data.long("durationMs"), thumbnail = data.text("thumbnail"),
        isVideo = (data["isVideo"] as? JsonPrimitive)?.booleanOrNull == true, localUri = null,
    )
}

internal fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
internal fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
