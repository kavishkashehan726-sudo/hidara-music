package com.nimaa.hidara.data.social

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * A chat message as this phone keeps it. The server keeps messages 30 days; this copy stays
 * until the person clears it, so their history outlives the server's. [owner] is the account
 * it belongs to, so two accounts on one phone never see each other's chats.
 *
 * [state]: [SENT], [SENDING] (waiting for the hub's answer) or [FAILED] (with [error]).
 */
@Entity(tableName = "chat", primaryKeys = ["owner", "id"], indices = [Index("owner", "conv", "at")])
data class ChatEntity(
    val owner: String,
    val id: String,
    val conv: String,
    val senderId: String,
    val senderName: String,
    val senderHandle: String?,
    val senderAv: Int,
    val senderBadge: String?,
    val kind: String,
    val body: String,
    /** The shared song, as the account sends it ({id, data}), or null. */
    val song: String?,
    /** A bug report's app version and device, as JSON, or null. */
    val meta: String?,
    val at: Long,
    val state: Int = SENT,
    val error: String? = null,
    /** The message this one answers, as a short quote ({id, from: {id, name}, kind, body}), or null. */
    val reply: String? = null,
    /** Reactions, as JSON ({user id: emoji}), or null when there are none. */
    val reactions: String? = null,
    /** Who a community message mentions, as JSON ({ids, all}), or null. */
    val mentions: String? = null,
    /** A voice message's key on the server (or "file:" and a path on this phone while it's sending). */
    val voiceKey: String? = null,
    @androidx.room.ColumnInfo(defaultValue = "0") val voiceMs: Long = 0,
    /** Photos and a link card on a post from hidara, as JSON ({images, link}), or null. */
    val attach: String? = null,
    /** When its sender last changed the words, or null when they never did. */
    val editedAt: Long? = null,
) {
    companion object {
        const val SENT = 0
        const val SENDING = 1
        const val FAILED = 2
    }
}

/** When each chat was last looked at, for the unread counts. */
@Entity(tableName = "chat_read", primaryKeys = ["owner", "conv"])
data class ChatReadEntity(val owner: String, val conv: String, val readAt: Long)

data class ConvUnread(val conv: String, val unread: Int)

/** The newest message of each private chat, for the chats list. */
data class ConvLatest(
    val conv: String,
    val senderId: String,
    val senderName: String,
    val kind: String,
    val body: String,
    val at: Long,
)

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat WHERE owner = :owner AND conv = :conv ORDER BY at ASC, id ASC")
    fun observe(owner: String, conv: String): Flow<List<ChatEntity>>

    @Upsert
    suspend fun upsert(messages: List<ChatEntity>)

    @Query("DELETE FROM chat WHERE owner = :owner AND id = :id")
    suspend fun delete(owner: String, id: String)

    @Query("SELECT COUNT(*) FROM chat WHERE owner = :owner AND conv = :conv")
    suspend fun count(owner: String, conv: String): Int

    @Query("SELECT * FROM chat WHERE owner = :owner AND id = :id")
    suspend fun get(owner: String, id: String): ChatEntity?

    @Query("SELECT MAX(at) FROM chat WHERE owner = :owner AND conv = :conv AND state = 0")
    suspend fun latest(owner: String, conv: String): Long?

    @Query("SELECT MIN(at) FROM chat WHERE owner = :owner AND conv = :conv AND state = 0")
    suspend fun oldest(owner: String, conv: String): Long?

    @Query("SELECT MAX(at) FROM chat WHERE owner = :owner AND conv LIKE 'dm:%' AND state = 0")
    suspend fun latestPrivate(owner: String): Long?

    @Query(
        """SELECT c.conv AS conv, COUNT(*) AS unread FROM chat c LEFT JOIN chat_read r ON r.owner = c.owner AND r.conv = c.conv
           WHERE c.owner = :owner AND c.senderId != :owner AND c.at > COALESCE(r.readAt, 0) GROUP BY c.conv""",
    )
    fun unread(owner: String): Flow<List<ConvUnread>>

    @Query(
        """SELECT c.conv AS conv, c.senderId AS senderId, c.senderName AS senderName, c.kind AS kind, c.body AS body, c.at AS at
           FROM chat c WHERE c.owner = :owner AND c.conv LIKE 'dm:%'
           AND c.id = (SELECT x.id FROM chat x WHERE x.owner = c.owner AND x.conv = c.conv ORDER BY x.at DESC, x.id DESC LIMIT 1) ORDER BY c.at DESC""",
    )
    fun privateChats(owner: String): Flow<List<ConvLatest>>

    @Upsert
    suspend fun markRead(read: ChatReadEntity)

    @Query("SELECT readAt FROM chat_read WHERE owner = :owner AND conv = :conv")
    suspend fun readAt(owner: String, conv: String): Long?

    @Query("SELECT * FROM chat WHERE owner = :owner AND state = 0 ORDER BY conv, at")
    suspend fun all(owner: String): List<ChatEntity>

    @Query("SELECT * FROM chat WHERE owner = :owner AND conv = :conv AND state = 0 ORDER BY at")
    suspend fun conversation(owner: String, conv: String): List<ChatEntity>

    @Query("UPDATE chat SET state = 2, error = :error WHERE owner = :owner AND id = :id")
    suspend fun fail(owner: String, id: String, error: String)

    @Query("DELETE FROM chat WHERE owner = :owner AND conv = :conv")
    suspend fun clear(owner: String, conv: String)

    @Query("UPDATE chat SET reactions = :reactions WHERE owner = :owner AND id = :id")
    suspend fun setReactions(owner: String, id: String, reactions: String?)

    /** New words for a message its sender changed (and who they mention now). */
    @Query("UPDATE chat SET body = :body, mentions = :mentions, editedAt = :editedAt WHERE owner = :owner AND id = :id")
    suspend fun edit(owner: String, id: String, body: String, mentions: String?, editedAt: Long)
}

@Database(entities = [ChatEntity::class, ChatReadEntity::class], version = 5, exportSchema = true)
abstract class SocialDb : RoomDatabase() {
    abstract fun chat(): ChatDao

    companion object {
        /** 2: replies quote the message they answer. */
        private val QUOTES = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat ADD COLUMN reply TEXT")
            }
        }

        /** 3: reactions, mentions and voice messages. */
        private val VOICES = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat ADD COLUMN reactions TEXT")
                db.execSQL("ALTER TABLE chat ADD COLUMN mentions TEXT")
                db.execSQL("ALTER TABLE chat ADD COLUMN voiceKey TEXT")
                db.execSQL("ALTER TABLE chat ADD COLUMN voiceMs INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** 4: photos and link cards on posts from hidara. */
        private val ATTACH = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat ADD COLUMN attach TEXT")
            }
        }

        /** 5: messages changed by their sender after sending. */
        private val EDITS = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE chat ADD COLUMN editedAt INTEGER")
            }
        }

        fun open(context: Context): SocialDb =
            Room.databaseBuilder(context, SocialDb::class.java, "social.db").addMigrations(QUOTES, VOICES, ATTACH, EDITS).build()
    }
}
