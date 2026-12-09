package com.nimaa.hidara.data.cloud

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** The person's hidara account, as the account server knows it. */
data class Profile(
    val id: String,
    val email: String,
    val name: String,
    val bio: String,
    val ytmName: String?,
    val avatarVersion: Int,
    /** When the account was made: "member since". 0 when not known yet. */
    val createdAt: Long = 0,
    /** The @handle that turns friends and chat on; null keeps the account private. */
    val handle: String? = null,
    /** Who sees what's playing and the Wrapped: "friends" or "me". */
    val activityVis: String = "friends",
    val wrappedVis: String = "friends",
    val badge: String? = null,
    /** Friends, chat and the community were taken away by hidara. */
    val suspended: Boolean = false,
    val mutedUntil: Long? = null,
) {
    /** Where the picture is, or null when there isn't one. */
    val avatarUrl: String? get() = if (avatarVersion > 0) "${CloudApi.BASE}/v1/avatar/$id?v=$avatarVersion" else null
}

/** An answer the server gave on purpose ("that email and password do not match"), fit to show as it is. */
class CloudException(message: String, val status: Int) : IOException(message)

/** Talking to the account server. Everything here can fail with no network; callers carry on without it. */
class CloudApi(http: OkHttpClient) {
    // A slow connection is normal for this server: long timeouts, and never on the player's own client
    private val client = http.newBuilder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .callTimeout(90, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun signUp(email: String, password: String, name: String, device: String): Granted =
        granted(call("POST", "/v1/signup", null, buildJsonObject {
            put("email", JsonPrimitive(email)); put("password", JsonPrimitive(password))
            put("name", JsonPrimitive(name)); put("device", JsonPrimitive(device))
        }))

    suspend fun signIn(email: String, password: String, device: String): Granted =
        granted(call("POST", "/v1/login", null, buildJsonObject {
            put("email", JsonPrimitive(email)); put("password", JsonPrimitive(password)); put("device", JsonPrimitive(device))
        }))

    suspend fun recover(email: String, code: String, password: String, device: String): Granted =
        granted(call("POST", "/v1/recover", null, buildJsonObject {
            put("email", JsonPrimitive(email)); put("code", JsonPrimitive(code))
            put("password", JsonPrimitive(password)); put("device", JsonPrimitive(device))
        }))

    suspend fun me(token: String): Profile = profile(call("GET", "/v1/me", token, null))

    suspend fun update(
        token: String, name: String? = null, bio: String? = null, ytmName: String? = null, clearYtm: Boolean = false,
        handle: String? = null, activityVis: String? = null, wrappedVis: String? = null,
    ): Profile =
        profile(call("PATCH", "/v1/me", token, buildJsonObject {
            name?.let { put("name", JsonPrimitive(it)) }
            bio?.let { put("bio", JsonPrimitive(it)) }
            if (clearYtm) put("ytmName", JsonPrimitive("")) else ytmName?.let { put("ytmName", JsonPrimitive(it)) }
            handle?.let { put("handle", JsonPrimitive(it)) }
            activityVis?.let { put("activityVis", JsonPrimitive(it)) }
            wrappedVis?.let { put("wrappedVis", JsonPrimitive(it)) }
        }))

    suspend fun changePassword(token: String, current: String, next: String) {
        call("POST", "/v1/me/password", token, buildJsonObject {
            put("current", JsonPrimitive(current)); put("next", JsonPrimitive(next))
        })
    }

    suspend fun putAvatar(token: String, bytes: ByteArray, type: String): Profile =
        profile(call("PUT", "/v1/me/avatar", token, null, raw = bytes.toRequestBody(type.toMediaType())))

    suspend fun removeAvatar(token: String): Profile = profile(call("DELETE", "/v1/me/avatar", token, null))

    suspend fun signOut(token: String) {
        runCatching { call("POST", "/v1/logout", token, null) }
    }

    suspend fun deleteAccount(token: String, password: String) {
        call("DELETE", "/v1/me", token, buildJsonObject { put("password", JsonPrimitive(password)) })
    }

    suspend fun exportAll(token: String): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(BASE + "/v1/export").header("Authorization", "Bearer $token").build()
        client.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) throw failure(response.code, body)
            body
        }
    }

    suspend fun sync(token: String, body: JsonObject): JsonObject = call("POST", "/v1/sync", token, body)

    /** What this device is playing, for another device to carry on from. */
    suspend fun putHandoff(token: String, body: JsonObject) {
        call("PUT", "/v1/handoff", token, body)
    }

    /** What the account's latest device played, or null when nothing in the last 12 hours. */
    suspend fun getHandoff(token: String): JsonObject? = call("GET", "/v1/handoff", token, null)["handoff"] as? JsonObject

    /** Uploads a voice message (its audio and length); answers its key, to send it with. */
    suspend fun putVoice(token: String, bytes: ByteArray, type: String, ms: Long): String = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("$BASE/v1/voice")
            .post(bytes.toRequestBody(type.toMediaType()))
            .header("Authorization", "Bearer $token")
            .header("X-Duration-Ms", ms.toString())
            .build()
        client.newCall(request).execute().use { response ->
            val text = response.body.string()
            if (!response.isSuccessful) throw failure(response.code, text)
            (json.parseToJsonElement(text) as JsonObject)["key"]!!.jsonPrimitive.content
        }
    }

    /** A voice message's audio, from its key. */
    suspend fun voice(token: String, key: String): ByteArray = withContext(Dispatchers.IO) {
        val request = Request.Builder().url("$BASE/v1/$key").header("Authorization", "Bearer $token").build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw failure(response.code, response.body.string())
            response.body.bytes()
        }
    }

    /** Any call to the account server, for the social parts (see data/social). */
    suspend fun request(method: String, path: String, token: String?, body: JsonObject? = null): JsonObject = call(method, path, token, body)

    /** The same client, for the live connection. */
    val http: OkHttpClient get() = client

    private suspend fun call(method: String, path: String, token: String?, body: JsonObject?, raw: okhttp3.RequestBody? = null): JsonObject =
        withContext(Dispatchers.IO) {
            val payload = raw ?: body?.toString()?.toRequestBody(JSON)
            val request = Request.Builder().url(BASE + path)
                .method(method, payload ?: if (method == "GET") null else "".toRequestBody(JSON))
                .apply { token?.let { header("Authorization", "Bearer $it") } }
                .header("X-Hidara-Chat", CHAT_VERSION.toString())
                .build()
            client.newCall(request).execute().use { response ->
                val text = response.body.string()
                if (!response.isSuccessful) throw failure(response.code, text)
                runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
            }
        }

    private fun failure(status: Int, text: String): CloudException {
        val body = runCatching { json.parseToJsonElement(text) as JsonObject }.getOrNull()
        // A rate limit says "rate_limited" in `error` and the plain words in `message`
        val message = body?.get("message")?.jsonPrimitive?.contentOrNull ?: body?.get("error")?.jsonPrimitive?.contentOrNull
        return CloudException(message ?: "The account server answered $status.", status)
    }

    private fun profile(answer: JsonObject): Profile = parseProfile(answer["user"] as JsonObject)

    private fun granted(answer: JsonObject) = Granted(
        token = answer["token"]!!.jsonPrimitive.content,
        profile = profile(answer),
        recoveryCode = answer["recoveryCode"]?.jsonPrimitive?.contentOrNull,
    )

    companion object {
        val BASE: String = com.nimaa.hidara.BuildConfig.CLOUD_BASE

        /** The chat features this app knows (2: voice messages, reactions, mentions; 4: editing sent messages); the server gives older apps what they can show. */
        const val CHAT_VERSION = 4
        private val JSON = "application/json".toMediaType()

        fun parseProfile(user: JsonObject): Profile {
            val social = user["social"] as? JsonObject
            return Profile(
                id = user["id"]!!.jsonPrimitive.content,
                email = user["email"]!!.jsonPrimitive.content,
                name = user["name"]!!.jsonPrimitive.content,
                bio = user["bio"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                ytmName = user["ytmName"]?.jsonPrimitive?.contentOrNull,
                avatarVersion = user["avatarVersion"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: 0,
                createdAt = user["createdAt"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0,
                handle = user["handle"]?.jsonPrimitive?.contentOrNull,
                activityVis = user["activityVis"]?.jsonPrimitive?.contentOrNull ?: "friends",
                wrappedVis = user["wrappedVis"]?.jsonPrimitive?.contentOrNull ?: "friends",
                badge = user["badge"]?.jsonPrimitive?.contentOrNull,
                suspended = social?.get("suspended")?.jsonPrimitive?.contentOrNull == "true",
                mutedUntil = social?.get("mutedUntil")?.jsonPrimitive?.contentOrNull?.toLongOrNull(),
            )
        }
    }
}

class Granted(val token: String, val profile: Profile, val recoveryCode: String?)

internal fun JsonElement?.array(): JsonArray = this as? JsonArray ?: JsonArray(emptyList())
