package com.nimaa.hidara.data.social

import android.content.Context
import android.os.Build
import com.nimaa.hidara.BuildConfig
import com.nimaa.hidara.HidaraApp
import com.nimaa.hidara.data.cloud.CloudAccount
import com.nimaa.hidara.data.cloud.CloudApi
import com.nimaa.hidara.data.cloud.CloudException
import com.nimaa.hidara.data.cloud.array
import com.nimaa.hidara.data.cloud.long
import com.nimaa.hidara.data.cloud.songData
import com.nimaa.hidara.data.cloud.songFromSync
import com.nimaa.hidara.data.cloud.text
import com.nimaa.hidara.data.db.SongEntity
import com.nimaa.hidara.data.model.Song
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Someone on hidara, as anyone may see them: never an email. */
data class Person(val id: String, val name: String, val handle: String?, val av: Int, val badge: String?) {
    val avatarUrl: String? get() = if (av > 0) "${CloudApi.BASE}/v1/avatar/$id?v=$av" else null
    val isHidara: Boolean get() = id == SYSTEM_ID

    companion object {
        const val SYSTEM_ID = "hidara"
    }
}

/** Whether a friend is here and what they're playing, live from the hub. */
data class Presence(val uid: String, val online: Boolean, val song: Song?, val playing: Boolean, val platform: String?, val lastActive: Long?)

data class FriendEntry(val person: Person, val since: Long, val lastSong: Song?, val lastActive: Long?)

data class FriendsList(
    val friends: List<FriendEntry> = emptyList(),
    val incoming: List<FriendEntry> = emptyList(),
    val outgoing: List<FriendEntry> = emptyList(),
    val blocked: List<Person> = emptyList(),
)

data class Channel(val id: String, val name: String, val topic: String, val kind: String, val slowS: Int) {
    val readOnly: Boolean get() = kind == "announce"
}

data class CommunityInfo(
    val member: Boolean,
    val banned: Boolean,
    val channels: List<Channel>,
    val members: Int,
    val retentionDays: Int,
)

data class RecentPlay(val song: Song, val at: Long)

data class WrappedShare(
    val period: String,
    val minutes: Long,
    val plays: Int,
    val topSongs: List<Triple<String, String, String?>>,
    val topArtists: List<String>,
    val topHour: Int?,
    val streak: Int,
)

data class PublicProfile(
    val person: Person,
    val bio: String,
    val joined: Long,
    val friends: Int,
    /** "me", "friends", "incoming", "outgoing" or "none". */
    val relation: String,
    val community: Boolean,
    val recent: List<RecentPlay>?,
    val lastActive: Long?,
    val wrapped: WrappedShare?,
)

/** One message of a chat, ready to show. */
/** The message a reply answers, as quoted in it. */
data class Quote(val id: String, val fromId: String, val fromName: String, val body: String) {
    companion object {
        /** A short copy of a message, to reply to it. */
        fun of(m: ChatMessage): Quote {
            val body = m.body.ifEmpty { m.song?.let { "♫ " + it.title } ?: "" }
            return Quote(m.id, m.from.id, m.from.name, if (body.length > 160) body.take(159) + "…" else body)
        }
    }
}

/** A photo on a post from hidara: where it is, and its size when known (0 when not). */
data class Pic(val url: String, val w: Int, val h: Int)

/** A link's preview card on a post from hidara: made by the server when it was posted. */
data class LinkCard(val url: String, val title: String, val desc: String, val site: String, val image: String?)

/** What a post from hidara carries besides its words. */
data class Attach(val images: List<Pic>, val link: LinkCard?)

/** A voice message: its key on the server (or "file:" and a path while it's sending) and its length. */
data class Voice(val key: String, val ms: Long)

data class ChatMessage(
    val id: String,
    val conv: String,
    val from: Person,
    val kind: String,
    val body: String,
    val song: Song?,
    val meta: String?,
    val at: Long,
    val state: Int,
    val error: String?,
    val reply: Quote? = null,
    /** Who reacted with what: user id to emoji. */
    val reactions: Map<String, String> = emptyMap(),
    /** The people a community message mentions, and whether it mentions everyone. */
    val mentionIds: Set<String> = emptySet(),
    val mentionAll: Boolean = false,
    val voice: Voice? = null,
    val attach: Attach? = null,
    /** When its sender last changed the words; null when never. */
    val editedAt: Long? = null,
) {
    val pending: Boolean get() = state == ChatEntity.SENDING
    val failed: Boolean get() = state == ChatEntity.FAILED

    /**
     * Whether [me] may still change the words: their own sent text message, within
     * [Social.EDIT_MS] of sending. The server holds everyone to the same window.
     */
    fun editableBy(me: String?, now: Long = System.currentTimeMillis()): Boolean =
        me != null && from.id == me && !pending && !failed && !id.startsWith(Social.LOCAL) &&
            body.isNotEmpty() && voice == null && kind in setOf("text", "song") && now - at < Social.EDIT_MS
}

/**
 * hidara social on this phone: friends, profiles, live presence and chat, the community.
 * The account server holds the shared parts; [Live] brings changes as they happen; chats
 * are also kept here, for good, in [SocialDb].
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
class Social(
    private val context: Context,
    private val scope: CoroutineScope,
    private val cloud: CloudAccount,
    private val api: CloudApi,
    private val playing: StateFlow<Song?>,
    private val isPlaying: StateFlow<Boolean>,
    /** This year's Wrapped, worked out on this phone, to share with friends; null when there's nothing yet. */
    private val wrappedNow: suspend () -> JsonObject?,
) {
    private val heard = ArrayDeque<Long>()

    /** A lively chat pouring in: heavy background work (remaking mixes) waits. */
    fun busy(): Boolean = synchronized(heard) {
        val now = System.currentTimeMillis()
        while (heard.isNotEmpty() && now - heard.first() > 60_000) heard.removeFirst()
        heard.size >= 15
    }

    /** The owner's switch, when the live connection brings it (see AppHold) */
    var onHold: ((kotlinx.serialization.json.JsonElement?) -> Unit)? = null

    private val db = SocialDb.open(context)
    private val chat = db.chat()
    private val prefs = context.getSharedPreferences("social", Context.MODE_PRIVATE)

    val live = Live(scope, api.http)

    /** Notifications for private messages and mentions, and their settings. */
    val alerts = SocialAlerts(context)

    private val _presence = MutableStateFlow<Map<String, Presence>>(emptyMap())
    val presence: StateFlow<Map<String, Presence>> = _presence.asStateFlow()

    private val _friends = MutableStateFlow<FriendsList?>(null)
    val friends: StateFlow<FriendsList?> = _friends.asStateFlow()

    private val _community = MutableStateFlow<CommunityInfo?>(null)
    val community: StateFlow<CommunityInfo?> = _community.asStateFlow()

    private val _typing = MutableStateFlow<Map<String, Long>>(emptyMap())
    val typing: StateFlow<Map<String, Long>> = _typing.asStateFlow()

    /** Who's typing in a community channel, and when they last did. */
    data class Typist(val id: String, val name: String, val at: Long)

    private val _channelTyping = MutableStateFlow<Map<String, List<Typist>>>(emptyMap())
    /** Channel id to the people typing in it. Each entry goes stale after a few seconds; readers check [Typist.at]. */
    val channelTyping: StateFlow<Map<String, List<Typist>>> = _channelTyping.asStateFlow()

    private val _online = MutableStateFlow<Set<String>>(emptySet())
    /** Who among the people asked about with [askWhoIsOnline] is online. */
    val online: StateFlow<Set<String>> = _online.asStateFlow()

    /** A message the hub refused (a link, too fast, slow mode): its chat, its words and why, so the composer gets them back. */
    data class Rejected(val conv: String, val body: String, val reason: String)

    private val _rejected = MutableSharedFlow<Rejected>(extraBufferCapacity = 16)
    val rejected: SharedFlow<Rejected> = _rejected.asSharedFlow()

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** Short things to say in a snackbar: a request arrived, a message couldn't be sent. */
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    private val me: String? get() = cloud.profile.value?.id

    private val _canEdit = MutableStateFlow(false)
    /** The server takes edits to sent messages (it says so when the live connection opens). */
    val canEdit: StateFlow<Boolean> = _canEdit.asStateFlow()

    init {
        // Connected while it's useful: signed in with a handle, and hidara on screen or playing
        scope.launch {
            combine(cloud.profile, HidaraApp.visible, isPlaying) { profile, visible, playing ->
                val ready = profile != null && profile.handle != null && !profile.suspended
                if (ready && (visible || playing)) profile!!.id else if (ready) "idle:" + profile!!.id else null
            }.distinctUntilChanged().collectLatest { want ->
                when {
                    want == null -> {
                        live.want(null)
                        _presence.value = emptyMap()
                    }
                    want.startsWith("idle:") -> {
                        // Out of sight and quiet: hang on a minute in case they come straight back
                        delay(60_000)
                        live.want(null)
                    }
                    else -> live.want(cloud.token)
                }
            }
        }
        scope.launch { live.events.collect { runCatching { onEvent(it) } } }
        // Not in unit tests, where WorkManager isn't set up
        runCatching { SocialAlerts.schedule(context) }
        // What's playing goes to friends as it changes
        scope.launch {
            combine(playing, isPlaying, live.state) { song, on, state -> Triple(song, on, state) }
                .distinctUntilChanged()
                .collect { (song, on, state) -> if (state == Live.State.Online) sendNowPlaying(song, on) }
        }
        scope.launch {
            cloud.profile.map { it?.id }.distinctUntilChanged().collect {
                _friends.value = null
                _community.value = null
            }
        }
    }

    // ------------------------------------------------------------ live events

    private suspend fun onEvent(e: JsonObject) {
        when (e.text("t")) {
            "hello" -> {
                _canEdit.value = (e["edit"] as? JsonPrimitive)?.booleanOrNull == true
                _presence.value = e["online"].array().mapNotNull { (it as? JsonObject)?.let(::presenceOf) }.associateBy { it.uid }
                sendNowPlaying(playing.value, isPlaying.value)
                scope.launch { runCatching { refreshFriends() } }
                scope.launch { runCatching { catchUp() } }
                scope.launch { runCatching { catchUpReads() } }
                scope.launch { runCatching { publishWrapped() } }
            }
            "hold" -> onHold?.invoke(e["hold"])
            "presence" -> presenceOf(e)?.let { p -> _presence.value = _presence.value + (p.uid to p) }
            "msg" -> (e["msg"] as? JsonObject)?.also { synchronized(heard) { if (heard.size < 200) heard.addLast(System.currentTimeMillis()) } }?.let { m ->
                store(m)?.let { entity -> me?.let { alerts.consider(listOf(entity), it) } }
                // Whoever just sent stops showing as typing
                val from = (m["from"] as? JsonObject)?.text("id")
                val conv = m.text("conv")
                if (from != null && conv != null) {
                    if (conv.startsWith("ch:")) {
                        val id = conv.removePrefix("ch:")
                        _channelTyping.value[id]?.let { list -> _channelTyping.value = _channelTyping.value + (id to list.filter { it.id != from }) }
                    } else {
                        _typing.value = _typing.value - from
                    }
                }
            }
            "ack" -> {
                val cid = e.text("cid")
                val owner = me ?: return
                if (cid != null) chat.delete(owner, LOCAL + cid)
                (e["msg"] as? JsonObject)?.let { store(it) }
            }
            "error" -> {
                val message = e.text("message") ?: return
                val cid = e.text("cid")
                val owner = me
                if (cid == null || owner == null) {
                    _notices.tryEmit(message)
                    return
                }
                val local = chat.get(owner, LOCAL + cid)
                if (e.text("code") == "server" || local == null) {
                    chat.fail(owner, LOCAL + cid, message)
                } else {
                    // Refused for what it says or when: it goes back into the box, with the reason
                    chat.delete(owner, LOCAL + cid)
                    _rejected.tryEmit(Rejected(local.conv, local.body, message))
                }
            }
            "deleted" -> me?.let { chat.delete(it, e.text("id") ?: return) }
            // Its sender changed the words (within the first few minutes): everyone sees the new ones
            "edited" -> me?.let { owner ->
                chat.edit(
                    owner, e.text("id") ?: return, e.text("body") ?: return,
                    (e["mentions"] as? JsonObject)?.toString(), e.long("editedAt") ?: System.currentTimeMillis(),
                )
            }
            "read" -> readElsewhere(e.text("conv") ?: return, e.long("at") ?: return)
            "react" -> me?.let { owner ->
                val reactions = e["reactions"] as? JsonObject
                chat.setReactions(owner, e.text("id") ?: return, reactions?.takeIf { it.isNotEmpty() }?.toString())
            }
            "typing" -> e.text("from")?.let { _typing.value = _typing.value + (it to System.currentTimeMillis()) }
            "chtyping" -> {
                val channel = e.text("channel") ?: return
                val from = e.text("from") ?: return
                if (from == me) return
                val now = System.currentTimeMillis()
                val list = _channelTyping.value[channel].orEmpty().filter { it.id != from && now - it.at < TYPING_MS }
                _channelTyping.value = _channelTyping.value + (channel to (list + Typist(from, e.text("name") ?: "Someone", now)))
            }
            "who" -> _online.value = e["online"].array().mapNotNull { (it as? JsonPrimitive)?.content }.toSet()
            "friends" -> {
                val event = e["event"] as? JsonObject
                val by = (event?.get("by") as? JsonObject)?.let(::personOf)
                when (event?.text("kind")) {
                    "request" -> by?.let { _notices.tryEmit(context.getString(com.nimaa.hidara.R.string.soc_notice_request, it.name)) }
                    "accepted" -> by?.let { _notices.tryEmit(context.getString(com.nimaa.hidara.R.string.soc_notice_accepted, it.name)) }
                }
                runCatching { refreshFriends() }
            }
            "member", "channels" -> runCatching { refreshCommunity() }
            "me" -> cloud.refresh()
            "kicked" -> {
                cloud.refresh()
                live.want(null)
            }
        }
    }

    private fun sendNowPlaying(song: Song?, on: Boolean) {
        val share = song?.takeIf { !it.isLocalFile }
        live.send(buildJsonObject {
            put("t", "np")
            if (share != null) put("song", songJson(share)) else put("song", kotlinx.serialization.json.JsonNull)
            put("playing", on && share != null)
        })
    }

    /** Asks the hub which of these people are online; the answer lands in [online]. */
    fun askWhoIsOnline(ids: Collection<String>) {
        if (ids.isEmpty()) return
        live.send(buildJsonObject {
            put("t", "who")
            put("ids", buildJsonArray { ids.take(300).forEach { add(JsonPrimitive(it)) } })
        })
    }

    fun typingTo(friend: String) {
        live.send(buildJsonObject { put("t", "typing"); put("to", friend) })
    }

    /** Tells a community channel this person is typing. */
    fun typingIn(channel: String) {
        live.send(buildJsonObject { put("t", "typing"); put("channel", channel) })
    }

    // ------------------------------------------------------------ server calls

    private suspend fun call(method: String, path: String, body: JsonObject? = null): JsonObject {
        val token = cloud.token ?: throw CloudException(context.getString(com.nimaa.hidara.R.string.soc_sign_in_first), 401)
        return api.request(method, path, token, body)
    }

    /** Whether a handle is free: null when it is, else the reason in plain words. */
    suspend fun handleProblem(handle: String): String? {
        val answer = call("GET", "/v1/handle/" + android.net.Uri.encode(handle.trim().removePrefix("@")))
        return if ((answer["available"] as? JsonPrimitive)?.booleanOrNull == true) null else answer.text("problem")
    }

    suspend fun setHandle(handle: String) {
        cloud.update(handle = handle.trim().removePrefix("@").lowercase())
    }

    suspend fun setVisibility(activity: String? = null, wrapped: String? = null) {
        cloud.update(activityVis = activity, wrappedVis = wrapped)
    }

    suspend fun refreshFriends(): FriendsList {
        val r = call("GET", "/v1/friends")
        fun entries(key: String) = r[key].array().mapNotNull { (it as? JsonObject)?.let(::friendOf) }
        val list = FriendsList(
            friends = entries("friends"),
            incoming = entries("incoming"),
            outgoing = entries("outgoing"),
            blocked = r["blocked"].array().mapNotNull { (it as? JsonObject)?.let(::personOf) },
        )
        _friends.value = list
        return list
    }

    suspend fun search(query: String): List<Person> =
        call("GET", "/v1/users?q=" + android.net.Uri.encode(query.trim().removePrefix("@"))).let { r ->
            r["users"].array().mapNotNull { (it as? JsonObject)?.let(::personOf) }
        }

    suspend fun profile(id: String): PublicProfile = profileOf(call("GET", "/v1/users/$id")["profile"] as JsonObject)

    suspend fun addFriend(id: String): String = call("POST", "/v1/friends/$id").text("relation").orEmpty().also { runCatching { refreshFriends() } }

    suspend fun removeFriend(id: String) {
        call("DELETE", "/v1/friends/$id")
        runCatching { refreshFriends() }
    }

    suspend fun block(id: String) {
        call("POST", "/v1/blocks/$id")
        runCatching { refreshFriends() }
    }

    suspend fun unblock(id: String) {
        call("DELETE", "/v1/blocks/$id")
        runCatching { refreshFriends() }
    }

    suspend fun report(target: String, reason: String, note: String, messageId: String? = null) {
        call("POST", "/v1/reports", buildJsonObject {
            put("target", target); put("reason", reason); put("note", note)
            messageId?.takeIf { !it.startsWith(LOCAL) }?.let { put("messageId", it) }
        })
    }

    suspend fun refreshCommunity(): CommunityInfo = communityOf(call("GET", "/v1/community")).also { _community.value = it }

    suspend fun joinCommunity() {
        _community.value = communityOf(call("POST", "/v1/community/join"))
    }

    suspend fun leaveCommunity() {
        _community.value = communityOf(call("POST", "/v1/community/leave"))
    }

    suspend fun members(query: String = "", after: String? = null): Pair<List<Person>, String?> {
        val q = android.net.Uri.encode(query.trim().removePrefix("@"))
        val r = call("GET", "/v1/community/members?q=$q" + (after?.let { "&after=" + android.net.Uri.encode(it) } ?: ""))
        return r["members"].array().mapNotNull { (it as? JsonObject)?.let(::personOf) } to r.text("next")
    }

    /** Shares this year's Wrapped with friends, at most once a day. */
    suspend fun publishWrapped(force: Boolean = false) {
        val last = prefs.getLong("wrappedAt", 0)
        if (!force && System.currentTimeMillis() - last < 20 * 3_600_000L) return
        val body = withContext(Dispatchers.IO) { wrappedNow() } ?: return
        call("PUT", "/v1/me/wrapped", body)
        prefs.edit().putLong("wrappedAt", System.currentTimeMillis()).apply()
    }

    // ------------------------------------------------------------ chat

    fun dmConv(other: String): String {
        val mine = me.orEmpty()
        return if (mine < other) "dm:$mine:$other" else "dm:$other:$mine"
    }

    fun messages(conv: String): Flow<List<ChatMessage>> =
        cloud.profile.map { it?.id }.distinctUntilChanged().flatMapLatest { owner ->
            if (owner == null) flowOf(emptyList()) else chat.observe(owner, conv).map { list -> list.map(::messageOf) }
        }

    /** Unread messages in each chat. */
    val unread: Flow<Map<String, Int>> = cloud.profile.map { it?.id }.distinctUntilChanged().flatMapLatest { owner ->
        if (owner == null) flowOf(emptyMap()) else chat.unread(owner).map { list -> list.associate { it.conv to it.unread } }
    }

    val privateChats: Flow<List<ConvLatest>> = cloud.profile.map { it?.id }.distinctUntilChanged().flatMapLatest { owner ->
        if (owner == null) flowOf(emptyList()) else chat.privateChats(owner)
    }

    suspend fun markRead(conv: String) {
        val owner = me ?: return
        // Past the newest message here, even when this phone's clock runs behind the server's
        val at = maxOf(System.currentTimeMillis(), (chat.latest(owner, conv) ?: 0L) + 1)
        chat.markRead(ChatReadEntity(owner, conv, at))
        // The other devices on this account count it read too (at most every couple of seconds a chat)
        if (at - (readSent[conv] ?: 0L) > 2_000) {
            readSent[conv] = at
            live.send(buildJsonObject { put("t", "read"); put("conv", conv); put("at", at) })
        }
    }

    private val readSent = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** Read on another device: counts here too, and its notification goes. */
    private suspend fun readElsewhere(conv: String, at: Long) {
        val owner = me ?: return
        if (at > (chat.readAt(owner, conv) ?: 0L)) chat.markRead(ChatReadEntity(owner, conv, at))
        if ((chat.latest(owner, conv) ?: 0L) < at) alerts.clear(conv)
    }

    /** How far every chat was read on the other devices, on connecting. */
    private suspend fun catchUpReads() {
        val reads = call("GET", "/v1/chat/reads")["reads"] as? JsonObject ?: return
        for ((conv, value) in reads) (value as? JsonPrimitive)?.longOrNull?.let { readElsewhere(conv, it) }
    }

    /** Sends a message (text, a song, or both) to a friend ("dm:…") or a channel ("ch:…"). */
    suspend fun send(conv: String, body: String, song: Song? = null, replyTo: Quote? = null) {
        val owner = cloud.profile.value ?: return
        val cid = UUID.randomUUID().toString().replace("-", "").take(16)
        val now = System.currentTimeMillis()
        val text = body.trim()
        val meta = if (conv == "ch:bug-reports") buildJsonObject {
            put("app", "hidara Android"); put("version", BuildConfig.VERSION_NAME)
            put("os", "Android ${Build.VERSION.RELEASE}"); put("device", "${Build.MANUFACTURER} ${Build.MODEL}".trim())
        } else null
        chat.upsert(
            listOf(
                ChatEntity(
                    owner = owner.id, id = LOCAL + cid, conv = conv, senderId = owner.id, senderName = owner.name,
                    senderHandle = owner.handle, senderAv = owner.avatarVersion, senderBadge = owner.badge,
                    kind = if (song != null) "song" else "text", body = text, song = song?.let { songJson(it).toString() },
                    meta = meta?.toString(), at = now, state = ChatEntity.SENDING,
                    reply = replyTo?.let { quoteJson(it).toString() },
                ),
            ),
        )
        val message = buildJsonObject {
            if (conv.startsWith("dm:")) {
                put("t", "dm")
                put("to", conv.removePrefix("dm:").split(":").first { it != owner.id })
            } else {
                put("t", "ch")
                put("channel", conv.removePrefix("ch:"))
            }
            if (text.isNotEmpty()) put("body", text)
            song?.let { put("song", songJson(it)) }
            meta?.let { put("meta", it) }
            replyTo?.let { put("replyTo", it.id) }
            put("cid", cid)
        }
        if (!live.send(message)) chat.fail(owner.id, LOCAL + cid, context.getString(com.nimaa.hidara.R.string.soc_not_connected))
    }

    /** Tries a message that failed again. */
    suspend fun retry(message: ChatMessage) {
        val owner = me ?: return
        val voice = message.voice
        if (voice != null) {
            val file = voiceFile(voice) ?: return
            chat.delete(owner, message.id)
            val copy = java.io.File(context.cacheDir, "voice-retry-" + System.nanoTime() + ".m4a")
            file.copyTo(copy, overwrite = true)
            sendVoice(message.conv, copy, voice.ms, message.reply)
            return
        }
        chat.delete(owner, message.id)
        send(message.conv, message.body, message.song, message.reply)
    }

    suspend fun discard(message: ChatMessage) {
        me?.let { chat.delete(it, message.id) }
    }

    /**
     * Changes the words of a message this person sent, for everyone, while it's within
     * [EDIT_MS] of sending. The new words show once the server passes them on (to this
     * phone too), so a refused edit never shows. False when it can't be sent at all.
     */
    fun edit(message: ChatMessage, body: String): Boolean {
        val text = body.trim().take(1000)
        if (!_canEdit.value || !message.editableBy(me) || text.isEmpty() || text == message.body) return false
        return live.send(buildJsonObject { put("t", "edit"); put("id", message.id); put("body", text) })
    }

    /** Takes back a message this person sent, for everyone. */
    fun unsend(message: ChatMessage) {
        live.send(buildJsonObject { put("t", "del"); put("id", message.id) })
    }

    /** Fetches what's new in a chat since this phone last saw it (or the latest page). True when older messages may be on the server. */
    suspend fun loadLatest(conv: String): Boolean {
        val owner = me ?: return false
        val newest = chat.latest(owner, conv)
        // Always the newest page: messages that came in live before the chat was opened
        // must not stand in for the history before them
        val r = call("GET", pathOf(conv))
        val page = r["messages"].array()
        storeAll(page)
        val more = (r["more"] as? JsonPrimitive)?.booleanOrNull == true
        // Away for more than a page: fill the gap between this phone's newest and that page
        val pageOldest = (page.firstOrNull() as? JsonObject)?.get("at")?.let { (it as? JsonPrimitive)?.longOrNull }
        if (newest != null && more && pageOldest != null && pageOldest > newest) {
            var cursor: Long = newest
            repeat(20) {
                val gap = call("GET", pathOf(conv) + "?after=$cursor")["messages"].array()
                storeAll(gap)
                val last = (gap.lastOrNull() as? JsonObject)?.get("at")?.let { (it as? JsonPrimitive)?.longOrNull }
                if (last == null || last >= pageOldest) return more
                cursor = last
            }
        }
        return more
    }

    /** Fetches the page before the oldest message here; false when there's no more on the server. */
    suspend fun loadOlder(conv: String): Boolean {
        val owner = me ?: return false
        val before = chat.oldest(owner, conv) ?: return false
        val r = call("GET", pathOf(conv) + "?before=$before")
        storeAll(r["messages"].array())
        return (r["more"] as? JsonPrimitive)?.booleanOrNull == true
    }

    private fun pathOf(conv: String): String {
        val mine = me.orEmpty()
        return if (conv.startsWith("dm:")) "/v1/chat/dm/" + conv.removePrefix("dm:").split(":").first { it != mine }
        else "/v1/chat/ch/" + conv.removePrefix("ch:")
    }

    /** Private messages that arrived while this phone wasn't connected. */
    suspend fun catchUp() {
        val owner = me ?: return
        val since = chat.latestPrivate(owner) ?: 0
        alerts.consider(storeAll(call("GET", "/v1/chat/inbox?since=$since")["messages"].array()), owner)
    }

    /** With hidara closed (the 15-minute check): private messages and mentions since the last look, as notifications. */
    suspend fun checkForAlerts() {
        val owner = me ?: return
        if (live.state.value == Live.State.Online) return
        if (cloud.profile.value?.handle == null) return
        val since = alerts.checkedSince
        val found = storeAll(call("GET", "/v1/chat/inbox?since=$since")["messages"].array()) +
            storeAll(call("GET", "/v1/chat/mentions?since=$since")["messages"].array())
        alerts.consider(found, owner)
    }

    private suspend fun storeAll(list: JsonArray): List<ChatEntity> {
        val owner = me ?: return emptyList()
        val entities = list.mapNotNull { (it as? JsonObject)?.let { m -> entityOf(owner, m) } }
        if (entities.isNotEmpty()) chat.upsert(entities)
        return entities
    }

    private suspend fun store(m: JsonObject): ChatEntity? {
        val owner = me ?: return null
        return entityOf(owner, m)?.also { chat.upsert(listOf(it)) }
    }

    // ------------------------------------------------------------ reactions and voice

    /** Reacts to a message, or takes the reaction back when it's the one already there. */
    suspend fun react(message: ChatMessage, emoji: String) {
        val owner = me ?: return
        if (message.pending || message.failed || message.id.startsWith(LOCAL)) return
        val next = if (message.reactions[owner] == emoji) "" else emoji
        val reactions = if (next.isEmpty()) message.reactions - owner else message.reactions + (owner to next)
        chat.setReactions(owner, message.id, if (reactions.isEmpty()) null else buildJsonObject { reactions.forEach { (k, v) -> put(k, v) } }.toString())
        live.send(buildJsonObject { put("t", "react"); put("id", message.id); put("emoji", next) })
    }

    /** Sends a recorded voice message (an .m4a file on this phone, up to a minute). */
    suspend fun sendVoice(conv: String, file: java.io.File, ms: Long, replyTo: Quote? = null) {
        val owner = cloud.profile.value ?: return
        val token = cloud.token ?: return
        val cid = UUID.randomUUID().toString().replace("-", "").take(16)
        val local = ChatEntity(
            owner = owner.id, id = LOCAL + cid, conv = conv, senderId = owner.id, senderName = owner.name,
            senderHandle = owner.handle, senderAv = owner.avatarVersion, senderBadge = owner.badge,
            kind = "voice", body = "", song = null, meta = null, at = System.currentTimeMillis(), state = ChatEntity.SENDING,
            reply = replyTo?.let { quoteJson(it).toString() }, voiceKey = "file:" + file.absolutePath, voiceMs = ms,
        )
        chat.upsert(listOf(local))
        val key = try {
            api.putVoice(token, file.readBytes(), "audio/mp4", ms)
        } catch (e: Exception) {
            chat.fail(owner.id, local.id, e.message ?: context.getString(com.nimaa.hidara.R.string.soc_not_connected))
            return
        }
        // The recording is the server's now; keep this phone's copy as the cached one
        runCatching { file.renameTo(voiceCache(key)) }
        val message = buildJsonObject {
            if (conv.startsWith("dm:")) {
                put("t", "dm")
                put("to", conv.removePrefix("dm:").split(":").first { it != owner.id })
            } else {
                put("t", "ch")
                put("channel", conv.removePrefix("ch:"))
            }
            put("voice", buildJsonObject { put("key", key); put("ms", ms) })
            replyTo?.let { put("replyTo", it.id) }
            put("cid", cid)
        }
        chat.upsert(listOf(local.copy(voiceKey = key)))
        if (!live.send(message)) chat.fail(owner.id, local.id, context.getString(com.nimaa.hidara.R.string.soc_not_connected))
    }

    private fun voiceCache(key: String): java.io.File =
        java.io.File(context.cacheDir, "voice").apply { mkdirs() }.resolve(key.replace('/', '_') + ".m4a")

    /** A voice message's audio as a file here, fetched once and kept in the cache. */
    suspend fun voiceFile(voice: Voice): java.io.File? {
        if (voice.key.startsWith("file:")) return java.io.File(voice.key.removePrefix("file:")).takeIf { it.exists() }
        val file = voiceCache(voice.key)
        if (file.exists() && file.length() > 0) return file
        val token = cloud.token ?: return null
        val bytes = runCatching { api.voice(token, voice.key) }.getOrNull() ?: return null
        return withContext(kotlinx.coroutines.Dispatchers.IO) { file.writeBytes(bytes); file }
    }

    /** Whether this account may mention everyone in the community. */
    val canMentionEveryone: Boolean get() = cloud.profile.value?.badge in setOf("maker", "staff", "official")

    /** Every chat on this phone as JSON, to keep somewhere else or bring to a new phone. */
    suspend fun exportJson(): String {
        val owner = me ?: return "{}"
        val all = chat.all(owner)
        return buildJsonObject {
            put("hidara", "chats"); put("version", 1); put("exportedAt", System.currentTimeMillis())
            put("account", owner)
            put("messages", buildJsonArray {
                all.forEach { m ->
                    add(buildJsonObject {
                        put("id", m.id); put("conv", m.conv); put("at", m.at); put("kind", m.kind); put("body", m.body)
                        put("from", buildJsonObject { put("id", m.senderId); put("name", m.senderName); m.senderHandle?.let { put("handle", it) } })
                        m.song?.let { put("song", runCatching { kotlinx.serialization.json.Json.parseToJsonElement(it) }.getOrNull() ?: JsonPrimitive(it)) }
                        m.reply?.let { r -> runCatching { kotlinx.serialization.json.Json.parseToJsonElement(r) }.getOrNull()?.let { put("reply", it) } }
                    })
                }
            })
        }.toString()
    }

    /** Every chat as plain text, to read anywhere. */
    suspend fun exportText(names: Map<String, String>): String {
        val owner = me ?: return ""
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.getDefault())
        return buildString {
            chat.all(owner).groupBy { it.conv }.forEach { (conv, list) ->
                val title = if (conv.startsWith("ch:")) "#" + conv.removePrefix("ch:") else names[conv] ?: "Private chat"
                append("== ").append(title).append(" ==\n")
                list.forEach { m ->
                    append('[').append(fmt.format(java.util.Date(m.at))).append("] ").append(m.senderName).append(": ")
                    if (m.body.isNotEmpty()) append(m.body)
                    m.song?.let { s ->
                        val song = runCatching { songFromSync(kotlinx.serialization.json.Json.parseToJsonElement(s) as JsonObject) }.getOrNull()
                        if (song != null) append(if (m.body.isNotEmpty()) " " else "").append("(song: ").append(song.title).append(" by ").append(song.artistNames.replace(SEP, ", ")).append(')')
                    }
                    append('\n')
                }
                append('\n')
            }
        }
    }

    /** Brings chats back from an export. Returns how many messages were added. */
    suspend fun importJson(text: String): Int {
        val owner = me ?: return 0
        val root = kotlinx.serialization.json.Json.parseToJsonElement(text) as? JsonObject ?: return 0
        if (root.text("hidara") != "chats") throw CloudException(context.getString(com.nimaa.hidara.R.string.soc_import_wrong), 400)
        val entities = root["messages"].array().mapNotNull { el ->
            val m = el as? JsonObject ?: return@mapNotNull null
            val from = m["from"] as? JsonObject ?: return@mapNotNull null
            ChatEntity(
                owner = owner, id = m.text("id") ?: return@mapNotNull null, conv = m.text("conv") ?: return@mapNotNull null,
                senderId = from.text("id").orEmpty(), senderName = from.text("name").orEmpty(), senderHandle = from.text("handle"),
                senderAv = 0, senderBadge = null, kind = m.text("kind") ?: "text", body = m.text("body").orEmpty(),
                song = (m["song"] as? JsonObject)?.toString(), meta = null, at = m.long("at") ?: 0,
                reply = (m["reply"] as? JsonObject)?.toString(),
            )
        }.filter { it.conv.startsWith("ch:") || it.conv.split(":").contains(owner) }
        if (entities.isNotEmpty()) chat.upsert(entities)
        return entities.size
    }

    suspend fun clearChat(conv: String) {
        me?.let { chat.clear(it, conv) }
    }

    /** The 30-day notice is shown once, the first time someone opens a chat. */
    var chatNoticeSeen: Boolean
        get() = prefs.getBoolean("chatNotice", false)
        set(value) = prefs.edit().putBoolean("chatNotice", value).apply()

    // ------------------------------------------------------------ reading the server's answers

    private fun personOf(o: JsonObject): Person? {
        val id = o.text("id") ?: return null
        return Person(id, o.text("name") ?: "Someone", o.text("handle"), (o["av"] as? JsonPrimitive)?.intOrNull ?: 0, o.text("badge"))
    }

    private fun songOf(o: JsonObject?): Song? = o?.let { songFromSync(it)?.toSong() }

    private fun presenceOf(o: JsonObject): Presence? {
        val uid = o.text("uid") ?: return null
        val np = o["np"] as? JsonObject
        return Presence(
            uid = uid,
            online = (o["online"] as? JsonPrimitive)?.booleanOrNull == true,
            song = songOf(np?.get("song") as? JsonObject),
            playing = (np?.get("playing") as? JsonPrimitive)?.booleanOrNull == true,
            platform = o.text("platform"),
            lastActive = o.long("lastActive"),
        )
    }

    private fun friendOf(o: JsonObject): FriendEntry? {
        val person = personOf(o) ?: return null
        val last = (o["recent"].array().firstOrNull() as? JsonObject)?.let { songOf(it["song"] as? JsonObject) }
        return FriendEntry(person, o.long("since") ?: 0, last, o.long("lastActive"))
    }

    private fun communityOf(o: JsonObject) = CommunityInfo(
        member = (o["member"] as? JsonPrimitive)?.booleanOrNull == true,
        banned = (o["banned"] as? JsonPrimitive)?.booleanOrNull == true,
        channels = o["channels"].array().mapNotNull { el ->
            val c = el as? JsonObject ?: return@mapNotNull null
            Channel(c.text("id") ?: return@mapNotNull null, c.text("name").orEmpty(), c.text("topic").orEmpty(), c.text("kind") ?: "text", c.long("slowS")?.toInt() ?: 0)
        },
        members = o.long("members")?.toInt() ?: 0,
        retentionDays = o.long("retentionDays")?.toInt() ?: 30,
    )

    private fun profileOf(o: JsonObject): PublicProfile {
        val wrapped = o["wrapped"] as? JsonObject
        return PublicProfile(
            person = personOf(o)!!,
            bio = o.text("bio").orEmpty(),
            joined = o.long("joined") ?: 0,
            friends = o.long("friends")?.toInt() ?: 0,
            relation = o.text("relation") ?: "none",
            community = (o["community"] as? JsonPrimitive)?.booleanOrNull == true,
            recent = (o["recent"] as? JsonArray)?.mapNotNull { el ->
                val r = el as? JsonObject ?: return@mapNotNull null
                songOf(r["song"] as? JsonObject)?.let { RecentPlay(it, r.long("at") ?: 0) }
            },
            lastActive = o.long("lastActive"),
            wrapped = wrapped?.let { w ->
                WrappedShare(
                    period = w.text("period").orEmpty(),
                    minutes = w.long("minutes") ?: 0,
                    plays = w.long("plays")?.toInt() ?: 0,
                    topSongs = w["topSongs"].array().mapNotNull { (it as? JsonObject)?.let { s -> Triple(s.text("title").orEmpty(), s.text("artist").orEmpty(), s.text("thumb")) } },
                    topArtists = w["topArtists"].array().mapNotNull { (it as? JsonObject)?.text("name") },
                    topHour = w.long("topHour")?.toInt(),
                    streak = w.long("streak")?.toInt() ?: 0,
                )
            },
        )
    }

    private fun entityOf(owner: String, m: JsonObject): ChatEntity? {
        val from = m["from"] as? JsonObject ?: return null
        return ChatEntity(
            owner = owner,
            id = m.text("id") ?: return null,
            conv = m.text("conv") ?: return null,
            senderId = from.text("id").orEmpty(),
            senderName = from.text("name") ?: "Someone",
            senderHandle = from.text("handle"),
            senderAv = (from["av"] as? JsonPrimitive)?.intOrNull ?: 0,
            senderBadge = from.text("badge"),
            kind = m.text("kind") ?: "text",
            body = m.text("body").orEmpty(),
            song = (m["song"] as? JsonObject)?.toString(),
            meta = (m["meta"] as? JsonObject)?.toString(),
            at = m.long("at") ?: System.currentTimeMillis(),
            reply = (m["reply"] as? JsonObject)?.toString(),
            reactions = (m["reactions"] as? JsonObject)?.takeIf { it.isNotEmpty() }?.toString(),
            mentions = (m["mentions"] as? JsonObject)?.toString(),
            voiceKey = (m["voice"] as? JsonObject)?.text("key"),
            voiceMs = (m["voice"] as? JsonObject)?.long("ms") ?: 0,
            attach = (m["attach"] as? JsonObject)?.toString(),
            editedAt = m.long("editedAt"),
        )
    }

    private fun messageOf(e: ChatEntity) = ChatMessage(
        id = e.id,
        conv = e.conv,
        from = Person(e.senderId, e.senderName, e.senderHandle, e.senderAv, e.senderBadge),
        kind = e.kind,
        body = e.body,
        song = e.song?.let { runCatching { songOf(kotlinx.serialization.json.Json.parseToJsonElement(it) as JsonObject) }.getOrNull() },
        meta = e.meta,
        at = e.at,
        state = e.state,
        error = e.error,
        reply = e.reply?.let { quoteOf(it) },
        reactions = e.reactions?.let { r ->
            runCatching { (kotlinx.serialization.json.Json.parseToJsonElement(r) as JsonObject).mapValues { (it.value as JsonPrimitive).content } }.getOrNull()
        }.orEmpty(),
        mentionIds = e.mentions?.let { m ->
            runCatching { ((kotlinx.serialization.json.Json.parseToJsonElement(m) as JsonObject)["ids"] as JsonArray).map { (it as JsonPrimitive).content }.toSet() }.getOrNull()
        }.orEmpty(),
        mentionAll = e.mentions?.contains("\"all\":true") == true,
        voice = e.voiceKey?.let { Voice(it, e.voiceMs) },
        attach = e.attach?.let { attachOf(it) },
        editedAt = e.editedAt,
    )

    private fun attachOf(json: String): Attach? = runCatching {
        val o = kotlinx.serialization.json.Json.parseToJsonElement(json) as JsonObject
        val media = { key: String -> com.nimaa.hidara.data.cloud.CloudApi.BASE + "/v1/" + key }
        val images = (o["images"] as? JsonArray).orEmpty().mapNotNull { x ->
            val p = x as? JsonObject ?: return@mapNotNull null
            Pic(media(p.text("key") ?: return@mapNotNull null), p.long("w")?.toInt() ?: 0, p.long("h")?.toInt() ?: 0)
        }
        val link = (o["link"] as? JsonObject)?.let { l ->
            val url = l.text("url")?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return@let null
            LinkCard(url, l.text("title").orEmpty(), l.text("desc").orEmpty(), l.text("site").orEmpty(), (l["image"] as? JsonObject)?.text("key")?.let(media))
        }
        if (images.isEmpty() && link == null) null else Attach(images, link)
    }.getOrNull()

    private fun quoteJson(q: Quote): JsonObject = buildJsonObject {
        put("id", q.id)
        put("from", buildJsonObject { put("id", q.fromId); put("name", q.fromName) })
        put("body", q.body)
    }

    private fun quoteOf(json: String): Quote? = runCatching {
        val o = kotlinx.serialization.json.Json.parseToJsonElement(json) as JsonObject
        val from = o["from"] as? JsonObject
        Quote(o.text("id") ?: return null, from?.text("id").orEmpty(), from?.text("name") ?: "Someone", o.text("body").orEmpty())
    }.getOrNull()

    companion object {
        const val LOCAL = "local:"
        /** How long after sending a message can still be edited: three minutes. */
        const val EDIT_MS = 3 * 60_000L
        /** How long "typing…" shows after the last sign of it. */
        const val TYPING_MS = 6_000L
        private const val SEP = "\u001F"

        fun songJson(song: Song): JsonObject = buildJsonObject {
            put("id", song.id)
            put("data", songData(SongEntity.of(song)))
        }
    }
}
