package com.nimaa.hidara

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nimaa.hidara.data.social.ChatEntity
import com.nimaa.hidara.data.social.ChatReadEntity
import com.nimaa.hidara.data.social.SocialDb
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Chats as the phone keeps them: per account, unread counts, and the newest line of each private chat. */
@RunWith(AndroidJUnit4::class)
class ChatStoreTest {
    private lateinit var db: SocialDb
    private val me = "aaaaaaaa-0000-0000-0000-000000000001"
    private val maya = "bbbbbbbb-0000-0000-0000-000000000002"
    private val dm = "dm:$me:$maya"

    @Before
    fun open() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), SocialDb::class.java)
            .allowMainThreadQueries().build()
    }

    @After
    fun close() = db.close()

    private fun msg(id: String, conv: String, from: String, at: Long, body: String = id, owner: String = me, state: Int = ChatEntity.SENT) =
        ChatEntity(owner, id, conv, from, if (from == me) "Me" else "Maya", null, 0, null, "text", body, null, null, at, state)

    @Test
    fun unreadCountsOnlyOthersMessagesAfterTheLastLook() = runTest {
        val chat = db.chat()
        chat.upsert(listOf(msg("1", dm, maya, 100), msg("2", dm, me, 200), msg("3", dm, maya, 300), msg("4", "ch:general", maya, 50)))
        var unread = chat.unread(me).first().associate { it.conv to it.unread }
        assertEquals(2, unread[dm])
        assertEquals(1, unread["ch:general"])
        chat.markRead(ChatReadEntity(me, dm, 250))
        unread = chat.unread(me).first().associate { it.conv to it.unread }
        assertEquals(1, unread[dm])
    }

    @Test
    fun theChatsListShowsTheNewestMessageOfEachPrivateChat() = runTest {
        val chat = db.chat()
        chat.upsert(listOf(msg("1", dm, maya, 100, "first"), msg("2", dm, me, 200, "newest"), msg("3", "ch:general", maya, 900)))
        val list = chat.privateChats(me).first()
        assertEquals(1, list.size)
        assertEquals("newest", list[0].body)
    }

    @Test
    fun anotherAccountOnThePhoneSeesNoneOfIt() = runTest {
        val chat = db.chat()
        chat.upsert(listOf(msg("1", dm, maya, 100)))
        assertEquals(0, chat.observe("someone-else", dm).first().size)
        assertNull(chat.latest("someone-else", dm))
    }

    @Test
    fun catchUpStartsAfterTheNewestSentMessage() = runTest {
        val chat = db.chat()
        chat.upsert(listOf(msg("1", dm, maya, 100), msg("local:x", dm, me, 500, state = ChatEntity.SENDING)))
        // A message still sending doesn't count as seen from the server
        assertEquals(100L, chat.latestPrivate(me))
        assertEquals(2, chat.count(me, dm))
    }
}
