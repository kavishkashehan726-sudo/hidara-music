package com.nimaa.hidara.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

/** A song with how often and how long it was played in a period. */
data class SongStat(val songId: String, val plays: Int, val ms: Long)

data class HourStat(val hour: Int, val plays: Int)

data class DayStat(val day: String, val plays: Int)

data class SourceStat(val source: String, val ms: Long)

/**
 * Plays that count in Wrapped. A play read from YouTube Music's history is left out on a day
 * when the same song was also played in hidara (on this phone or a synced PC): it's the same
 * listen, seen twice. The same rule on every device keeps phone and PC showing the same numbers.
 */
const val COUNTED_PLAYS = """skipped = 0 AND NOT (source = 'ytmusic' AND EXISTS (
    SELECT 1 FROM plays o WHERE o.songId = plays.songId AND o.source != 'ytmusic'
    AND strftime('%Y-%m-%d', o.playedAt / 1000, 'unixepoch', 'localtime') = strftime('%Y-%m-%d', plays.playedAt / 1000, 'unixepoch', 'localtime')))"""

data class PlaylistSummary(val id: Long, val name: String, val ytmId: String?, val thumbnail: String?, val count: Int, val origin: String? = null)

@Dao
interface SongDao {
    @Query("SELECT * FROM songs WHERE id = :id")
    suspend fun get(id: String): SongEntity?

    @Query("SELECT * FROM songs WHERE id IN (:ids)")
    suspend fun getAll(ids: List<String>): List<SongEntity>

    @Query("SELECT * FROM songs WHERE id = :id")
    fun observe(id: String): Flow<SongEntity?>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfNew(song: SongEntity)

    /** Refresh what we know about a song without losing its like. */
    @Query(
        """UPDATE songs SET title = :title, artistNames = :artistNames, artistIds = :artistIds,
           albumTitle = COALESCE(:albumTitle, albumTitle), albumId = COALESCE(:albumId, albumId),
           durationMs = COALESCE(:durationMs, durationMs), thumbnail = COALESCE(:thumbnail, thumbnail)
           WHERE id = :id""",
    )
    suspend fun refresh(
        id: String, title: String, artistNames: String, artistIds: String,
        albumTitle: String?, albumId: String?, durationMs: Long?, thumbnail: String?,
    )

    @Query("UPDATE songs SET likedAt = :at, likeChangedAt = :now, likeDirty = 1 WHERE id = :id")
    suspend fun setLiked(id: String, at: Long?, now: Long)

    @Query("SELECT * FROM songs WHERE likeDirty = 1")
    suspend fun dirtyLikes(): List<SongEntity>

    @Query("UPDATE songs SET likeDirty = 0 WHERE id IN (:ids) AND likeChangedAt <= :upTo")
    suspend fun likesSent(ids: List<String>, upTo: Long)

    /** A like or un-like that happened on another device, when it is newer than what this one knows. */
    @Query("UPDATE songs SET likedAt = :at, likeChangedAt = :changed, likeDirty = 0 WHERE id = :id AND likeChangedAt < :changed")
    suspend fun applyLike(id: String, at: Long?, changed: Long)

    @Query("UPDATE songs SET likeDirty = 1 WHERE likedAt IS NOT NULL OR likeChangedAt > 0")
    suspend fun markAllLikesDirty()

    @Query("SELECT * FROM songs WHERE likedAt IS NOT NULL ORDER BY likedAt DESC")
    fun liked(): Flow<List<SongEntity>>

    @Query("SELECT id FROM songs WHERE likedAt IS NOT NULL")
    fun likedIds(): Flow<List<String>>
}

@Dao
interface PlayDao {
    @Insert
    suspend fun insert(play: PlayEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(plays: List<PlayEntity>)

    /** Plays the account hasn't heard of. Plays counted from YouTube Music's own history stay out: each device reads that itself. */
    @Query("SELECT * FROM plays WHERE pushed = 0 AND source != 'ytmusic' ORDER BY id LIMIT :limit")
    suspend fun unpushed(limit: Int): List<PlayEntity>

    @Query("UPDATE plays SET pushed = 1 WHERE uid IN (:uids)")
    suspend fun markPushed(uids: List<String>)

    @Query("UPDATE plays SET pushed = 0 WHERE source != 'ytmusic'")
    suspend fun markAllUnpushed()

    @Query(
        """SELECT s.* FROM songs s JOIN (SELECT songId, MAX(playedAt) AS lastPlayed FROM plays WHERE skipped = 0
           GROUP BY songId) p ON p.songId = s.id ORDER BY p.lastPlayed DESC LIMIT :limit""",
    )
    fun recentSongs(limit: Int): Flow<List<SongEntity>>

    @Query("SELECT * FROM plays ORDER BY playedAt DESC LIMIT :limit")
    fun recentPlays(limit: Int): Flow<List<PlayEntity>>

    @Query(
        "SELECT songId, COUNT(*) AS plays, SUM(msPlayed) AS ms FROM plays WHERE " + COUNTED_PLAYS +
            " AND playedAt >= :from AND playedAt < :to GROUP BY songId ORDER BY plays DESC, ms DESC",
    )
    suspend fun songStats(from: Long, to: Long): List<SongStat>

    @Query(
        "SELECT CAST(strftime('%H', playedAt / 1000, 'unixepoch', 'localtime') AS INTEGER) AS hour, COUNT(*) AS plays " +
            "FROM plays WHERE " + COUNTED_PLAYS + " AND playedAt >= :from AND playedAt < :to GROUP BY hour",
    )
    suspend fun hours(from: Long, to: Long): List<HourStat>

    @Query(
        "SELECT strftime('%Y-%m-%d', playedAt / 1000, 'unixepoch', 'localtime') AS day, COUNT(*) AS plays " +
            "FROM plays WHERE " + COUNTED_PLAYS + " AND playedAt >= :from AND playedAt < :to GROUP BY day ORDER BY day",
    )
    suspend fun days(from: Long, to: Long): List<DayStat>

    @Query("SELECT COUNT(*) FROM plays WHERE " + COUNTED_PLAYS + " AND source = :source AND playedAt >= :from AND playedAt < :to")
    suspend fun countFrom(source: String, from: Long, to: Long): Int

    /** Listening time by where it happened ("phone" here, "hidara" on a PC, "ytmusic" and "takeout" from history). */
    @Query("SELECT source, SUM(msPlayed) AS ms FROM plays WHERE " + COUNTED_PLAYS + " AND playedAt >= :from AND playedAt < :to GROUP BY source")
    suspend fun bySource(from: Long, to: Long): List<SourceStat>

    @Query("SELECT COUNT(*) FROM plays WHERE skipped = 0")
    fun totalPlays(): Flow<Int>
}

@Dao
interface PlaylistDao {
    @Query(
        """SELECT p.id, p.name, p.ytmId, p.origin,
           COALESCE(p.thumbnail, (SELECT s.thumbnail FROM playlist_songs f JOIN songs s ON s.id = f.songId
             WHERE f.playlistId = p.id AND s.thumbnail IS NOT NULL ORDER BY f.position LIMIT 1)) AS thumbnail,
           COUNT(ps.songId) AS count FROM playlists p
           LEFT JOIN playlist_songs ps ON ps.playlistId = p.id WHERE p.deleted = 0 GROUP BY p.id ORDER BY p.createdAt DESC""",
    )
    fun all(): Flow<List<PlaylistSummary>>

    @Query("SELECT * FROM playlists WHERE id = :id")
    fun observe(id: Long): Flow<PlaylistEntity?>

    @Insert
    suspend fun insert(playlist: PlaylistEntity): Long

    @Query("UPDATE playlists SET name = :name, updatedAt = :now, dirty = 1 WHERE id = :id")
    suspend fun rename(id: Long, name: String, now: Long)

    @Query("UPDATE playlists SET description = :description, updatedAt = :now, dirty = 1 WHERE id = :id")
    suspend fun setDescription(id: Long, description: String, now: Long)

    @Query("UPDATE playlists SET thumbnail = :thumbnail, updatedAt = :now, dirty = 1 WHERE id = :id")
    suspend fun setThumbnail(id: Long, thumbnail: String?, now: Long)

    @Query("UPDATE playlists SET updatedAt = :now, dirty = 1 WHERE id = :id")
    suspend fun touch(id: Long, now: Long)

    /** Removed from view at once; the row stays until the account has been told. */
    @Query("UPDATE playlists SET deleted = 1, updatedAt = :now, dirty = 1 WHERE id = :id")
    suspend fun softDelete(id: Long, now: Long)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylist(id: Long)

    @Query("SELECT * FROM playlists WHERE dirty = 1")
    suspend fun dirty(): List<PlaylistEntity>

    @Query("SELECT * FROM playlists WHERE uid = :uid")
    suspend fun byUid(uid: String): PlaylistEntity?

    @Query("UPDATE playlists SET dirty = 0 WHERE uid = :uid AND updatedAt <= :upTo")
    suspend fun sent(uid: String, upTo: Long)

    @Query("UPDATE playlists SET dirty = 1")
    suspend fun markAllDirty()

    @Query("SELECT COUNT(*) FROM playlists WHERE deleted = 0")
    suspend fun liveCount(): Int

    @Query("UPDATE playlists SET name = :name, description = :description, thumbnail = :thumbnail, ytmId = :ytmId, updatedAt = :updatedAt, deleted = :deleted, dirty = 0 WHERE id = :id")
    suspend fun applyRemote(id: Long, name: String, description: String, thumbnail: String?, ytmId: String?, updatedAt: Long, deleted: Boolean)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :id")
    suspend fun clear(id: Long)

    @Insert
    suspend fun insertSongs(rows: List<PlaylistSongEntity>)

    @Query("SELECT s.* FROM playlist_songs ps JOIN songs s ON s.id = ps.songId WHERE ps.playlistId = :id ORDER BY ps.position")
    fun songs(id: Long): Flow<List<SongEntity>>

    @Query("SELECT songId FROM playlist_songs WHERE playlistId = :id ORDER BY position")
    suspend fun songIds(id: Long): List<String>

    @Transaction
    suspend fun replaceSongs(id: Long, songIds: List<String>, now: Long = System.currentTimeMillis()) {
        clear(id)
        insertSongs(songIds.mapIndexed { i, songId -> PlaylistSongEntity(id, i, songId) })
        touch(id, now)
    }

    /** The songs as another device left them: replaced without marking the playlist as changed here. */
    @Transaction
    suspend fun replaceSongsQuietly(id: Long, songIds: List<String>) {
        clear(id)
        insertSongs(songIds.mapIndexed { i, songId -> PlaylistSongEntity(id, i, songId) })
    }

    @Transaction
    suspend fun delete(id: Long) {
        clear(id)
        deletePlaylist(id)
    }
}

@Dao
interface SavedDao {
    @Upsert
    suspend fun saveAlbum(album: SavedAlbumEntity)

    @Query("UPDATE saved_albums SET deleted = 1, dirty = 1, savedAt = :now WHERE id = :id")
    suspend fun forgetAlbum(id: String, now: Long)

    @Query("SELECT * FROM saved_albums WHERE deleted = 0 ORDER BY savedAt DESC")
    fun albums(): Flow<List<SavedAlbumEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM saved_albums WHERE id = :id AND deleted = 0)")
    fun isAlbumSaved(id: String): Flow<Boolean>

    @Query("SELECT * FROM saved_albums WHERE dirty = 1")
    suspend fun dirtyAlbums(): List<SavedAlbumEntity>

    @Query("SELECT * FROM saved_albums WHERE id = :id")
    suspend fun album(id: String): SavedAlbumEntity?

    @Query("UPDATE saved_albums SET dirty = 0 WHERE id = :id AND savedAt <= :upTo")
    suspend fun albumSent(id: String, upTo: Long)

    @Query("UPDATE saved_albums SET dirty = 1")
    suspend fun markAllAlbumsDirty()

    @Query("SELECT * FROM saved_artists WHERE dirty = 1")
    suspend fun dirtyArtists(): List<SavedArtistEntity>

    @Query("SELECT * FROM saved_artists WHERE id = :id")
    suspend fun artist(id: String): SavedArtistEntity?

    @Query("UPDATE saved_artists SET dirty = 0 WHERE id = :id AND savedAt <= :upTo")
    suspend fun artistSent(id: String, upTo: Long)

    @Query("UPDATE saved_artists SET dirty = 1")
    suspend fun markAllArtistsDirty()

    @Upsert
    suspend fun saveArtist(artist: SavedArtistEntity)

    @Query("UPDATE saved_artists SET deleted = 1, dirty = 1, savedAt = :now WHERE id = :id")
    suspend fun forgetArtist(id: String, now: Long)

    @Query("SELECT * FROM saved_artists WHERE deleted = 0 ORDER BY savedAt DESC")
    fun artists(): Flow<List<SavedArtistEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM saved_artists WHERE id = :id AND deleted = 0)")
    fun isArtistSaved(id: String): Flow<Boolean>
}

@Dao
interface DownloadDao {
    @Upsert
    suspend fun put(download: DownloadEntity)

    @Query("SELECT * FROM downloads WHERE songId = :id")
    suspend fun get(id: String): DownloadEntity?

    @Query("SELECT * FROM downloads WHERE songId = :id")
    fun observe(id: String): Flow<DownloadEntity?>

    @Query("SELECT path FROM downloads WHERE songId = :id AND state = 'Done'")
    fun donePathBlocking(id: String): String?

    @Query("SELECT * FROM downloads ORDER BY addedAt DESC")
    fun all(): Flow<List<DownloadEntity>>

    @Query("SELECT s.* FROM downloads d JOIN songs s ON s.id = d.songId WHERE d.state = 'Done' ORDER BY d.addedAt DESC")
    fun doneSongs(): Flow<List<SongEntity>>

    @Query("DELETE FROM downloads WHERE songId = :id")
    suspend fun delete(id: String)

    @Query("SELECT COALESCE(SUM(bytes), 0) FROM downloads WHERE state = 'Done'")
    fun doneBytes(): Flow<Long>

    @Query("SELECT songId FROM downloads")
    suspend fun allIds(): List<String>

    @Query("UPDATE downloads SET bytes = :bytes, totalBytes = :total, state = :state WHERE songId = :id")
    suspend fun progress(id: String, bytes: Long, total: Long, state: DownloadState)
}

@Dao
interface LyricsDao {
    @Query("SELECT * FROM lyrics WHERE songId = :id")
    suspend fun get(id: String): LyricsEntity?

    @Upsert
    suspend fun put(lyrics: LyricsEntity)

    @Query("UPDATE lyrics SET offsetMs = :offset WHERE songId = :id")
    suspend fun setOffset(id: String, offset: Long)
}

@Dao
interface SearchDao {
    @Upsert
    suspend fun remember(search: SearchEntity)

    @Query("SELECT query FROM searches ORDER BY at DESC LIMIT 12")
    fun recent(): Flow<List<String>>

    @Query("DELETE FROM searches WHERE query = :query")
    suspend fun forget(query: String)

    @Query("DELETE FROM searches")
    suspend fun clear()
}

@Database(
    entities = [
        SongEntity::class, PlayEntity::class, PlaylistEntity::class, PlaylistSongEntity::class,
        SavedAlbumEntity::class, SavedArtistEntity::class, DownloadEntity::class, LyricsEntity::class, SearchEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class HidaraDb : RoomDatabase() {
    abstract fun songs(): SongDao
    abstract fun plays(): PlayDao
    abstract fun playlists(): PlaylistDao
    abstract fun saved(): SavedDao
    abstract fun downloads(): DownloadDao
    abstract fun lyrics(): LyricsDao
    abstract fun searches(): SearchDao

    companion object {
        fun open(context: Context): HidaraDb =
            Room.databaseBuilder(context, HidaraDb::class.java, "hidara.db").addMigrations(MIGRATION_1_2).build()
    }
}

/**
 * Accounts: everything that can be shared between devices gets a name that is the same
 * on all of them and a note of whether the account has heard of it. What was already
 * here is marked as not yet sent, so the first sign-in carries all of it across.
 */
private val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE songs ADD COLUMN likeChangedAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE songs ADD COLUMN likeDirty INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE songs SET likeChangedAt = likedAt, likeDirty = 1 WHERE likedAt IS NOT NULL")

        db.execSQL("ALTER TABLE plays ADD COLUMN uid TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE plays ADD COLUMN pushed INTEGER NOT NULL DEFAULT 0")
        db.execSQL("UPDATE plays SET uid = lower(hex(randomblob(16)))")
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_plays_uid ON plays (uid)")

        db.execSQL("ALTER TABLE playlists ADD COLUMN uid TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE playlists ADD COLUMN description TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE playlists ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE playlists ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE playlists ADD COLUMN dirty INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE playlists ADD COLUMN origin TEXT")
        db.execSQL("UPDATE playlists SET uid = lower(hex(randomblob(16))), updatedAt = createdAt")
        db.execSQL("UPDATE playlists SET origin = 'ytmusic' WHERE ytmId IS NOT NULL")

        db.execSQL("ALTER TABLE saved_albums ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE saved_albums ADD COLUMN dirty INTEGER NOT NULL DEFAULT 1")
        db.execSQL("ALTER TABLE saved_artists ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE saved_artists ADD COLUMN dirty INTEGER NOT NULL DEFAULT 1")
    }
}
