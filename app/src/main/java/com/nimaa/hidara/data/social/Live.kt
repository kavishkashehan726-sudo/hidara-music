package com.nimaa.hidara.data.social

import com.nimaa.hidara.data.cloud.CloudApi
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * The one live connection to hidara's hub: presence, listening now and chat arrive here
 * within a second. It's open only while wanted (signed in with a handle, and the app on
 * screen or music playing); it says "ping" every 25 seconds, which the server answers
 * without waking up, and reconnects on its own after a drop, waiting longer each time.
 */
class Live(private val scope: CoroutineScope, http: OkHttpClient) {
    enum class State { Off, Connecting, Online }

    private val client = http.newBuilder()
        .pingInterval(0, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .connectTimeout(20, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private val _state = MutableStateFlow(State.Off)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _events = MutableSharedFlow<JsonObject>(extraBufferCapacity = 256)
    /** Every message from the hub, parsed. "hello" comes first after each connect. */
    val events: SharedFlow<JsonObject> = _events.asSharedFlow()

    @Volatile private var socket: WebSocket? = null
    @Volatile private var token: String? = null
    @Volatile private var lastHeard = 0L
    private var loop: Job? = null
    private var attempt = 0

    /** Keep a connection open for this session token; null closes it. */
    fun want(sessionToken: String?) {
        if (sessionToken == token && (sessionToken == null || loop?.isActive == true)) return
        token = sessionToken
        loop?.cancel()
        socket?.close(1000, "bye")
        socket = null
        if (sessionToken == null) {
            _state.value = State.Off
            return
        }
        loop = scope.launch { run(sessionToken) }
    }

    /** Sends to the hub; false when not connected (the caller keeps it and tries later). */
    fun send(message: JsonObject): Boolean = _state.value == State.Online && socket?.send(message.toString()) == true

    private suspend fun run(sessionToken: String) {
        while (scope.isActive && token == sessionToken) {
            _state.value = State.Connecting
            val opened = kotlinx.coroutines.CompletableDeferred<Boolean>()
            val closed = kotlinx.coroutines.CompletableDeferred<Unit>()
            val request = Request.Builder()
                .url(CloudApi.BASE.replaceFirst("http", "ws") + "/v1/live?platform=android&v=" + CloudApi.CHAT_VERSION)
                .header("Authorization", "Bearer $sessionToken")
                .build()
            val ws = client.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    lastHeard = System.currentTimeMillis()
                    opened.complete(true)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    lastHeard = System.currentTimeMillis()
                    if (text == "pong") return
                    val message = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return
                    if (message["t"]?.toString()?.trim('"') == "hello") {
                        attempt = 0
                        _state.value = State.Online
                    }
                    _events.tryEmit(message)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    opened.complete(false)
                    closed.complete(Unit)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    // 401/403: signed out, suspended or no handle; asking again won't help soon
                    if (response?.code == 401 || response?.code == 403) attempt = 8
                    opened.complete(false)
                    closed.complete(Unit)
                }
            })
            socket = ws
            if (opened.await()) {
                // Keep-alive, and a silent connection (a phone that lost signal) is let go after a minute
                val keepAlive = scope.launch {
                    while (isActive) {
                        delay(PING_MS)
                        if (System.currentTimeMillis() - lastHeard > DEAD_MS) {
                            ws.cancel()
                            break
                        }
                        ws.send("ping")
                    }
                }
                closed.await()
                keepAlive.cancel()
            }
            if (socket === ws) socket = null
            if (token != sessionToken) break
            _state.value = State.Connecting
            attempt++
            delay(backoff(attempt))
        }
    }

    private fun backoff(n: Int): Long = (1_000L shl (n - 1).coerceIn(0, 5)).coerceAtMost(60_000L)

    private companion object {
        const val PING_MS = 25_000L
        const val DEAD_MS = 60_000L
    }
}
