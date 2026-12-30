package com.alo.downloader.host.browser

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.net.Proxy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal val NO_PARAMS = JsonObject(emptyMap())

/**
 * One connection to a browser's DevTools port. Pages are sessions on it ("flat" mode).
 * Listeners run on the connection's own thread, in the order the browser sent the events, and
 * must not wait for anything: they answer with [post] or [ask].
 */
internal class CdpConnection private constructor() : WebSocketListener() {
    private lateinit var socket: WebSocket
    private val opened = CompletableDeferred<Unit>()
    private val nextId = AtomicInteger()
    private val waiting = ConcurrentHashMap<Int, (JsonObject?) -> Unit>()
    private val listeners = ConcurrentHashMap<String, (String, JsonObject) -> Unit>()
    private val end = CompletableDeferred<Unit>()

    /** Completes when the browser went away or [close] was called. */
    val closed: Job get() = end

    /** Runs a command and waits for its result; [session] null means the browser itself. */
    suspend fun send(method: String, params: JsonObject = NO_PARAMS, session: String? = null, timeoutMs: Long = COMMAND_TIMEOUT_MS): JsonObject {
        val answer = CompletableDeferred<JsonObject?>()
        val id = ask(method, params, session) { answer.complete(it) }
        try {
            val message = withTimeoutOrNull(timeoutMs) { answer.await() ?: throw gone() }
                ?: throw BrowserException("$method: no answer from the browser")
            (message["error"] as? JsonObject)?.let { throw BrowserException("$method: ${it.text("message")}") }
            return message["result"] as? JsonObject ?: NO_PARAMS
        } finally {
            waiting.remove(id)
        }
    }

    /** Sends a command without waiting. [onAnswer] gets the whole answer on the connection's thread, null when none can come. */
    fun ask(method: String, params: JsonObject = NO_PARAMS, session: String? = null, onAnswer: (JsonObject?) -> Unit): Int {
        val id = nextId.incrementAndGet()
        waiting[id] = onAnswer
        transmit(id, method, params, session)
        // After the entry above, so that one of the two always sees the other.
        if (end.isCompleted) waiting.remove(id)?.invoke(null)
        return id
    }

    /** Sends a command nobody waits for. */
    fun post(method: String, params: JsonObject = NO_PARAMS, session: String? = null) = transmit(nextId.incrementAndGet(), method, params, session)

    fun listen(session: String?, listener: (method: String, params: JsonObject) -> Unit) {
        listeners[session.orEmpty()] = listener
    }

    fun forget(session: String) {
        listeners.remove(session)
    }

    fun close() {
        socket.cancel()
        finish()
    }

    private fun transmit(id: Int, method: String, params: JsonObject, session: String?) {
        socket.send(
            buildJsonObject {
                put("id", id)
                put("method", method)
                put("params", params)
                if (session != null) put("sessionId", session)
            }.toString(),
        )
    }

    private fun gone() = BrowserException("the browser went away")

    private fun finish() {
        if (!end.complete(Unit)) return
        opened.completeExceptionally(gone())
        waiting.keys.toList().forEach { waiting.remove(it)?.invoke(null) }
        listeners.clear()
    }

    override fun onOpen(webSocket: WebSocket, response: Response) {
        opened.complete(Unit)
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        val message = Json.parseToJsonElement(text) as JsonObject
        val id = message["id"]?.jsonPrimitive?.intOrNull
        if (id != null) {
            waiting.remove(id)?.invoke(message)
            return
        }
        val method = message.text("method") ?: return
        val session = message.text("sessionId").orEmpty()
        listeners[session]?.invoke(method, message["params"] as? JsonObject ?: NO_PARAMS)
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.cancel()
        finish()
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = finish()

    companion object {
        const val COMMAND_TIMEOUT_MS = 10_000L
        private const val OPEN_TIMEOUT_MS = 5_000L

        // Daemon threads, so an open connection never keeps ALO from ending.
        private val client = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .dispatcher(Dispatcher(Executors.newCachedThreadPool { work -> Thread(work, "alo-browser").apply { isDaemon = true } }).apply { maxRequests = 1_000; maxRequestsPerHost = 1_000 })
            .build()

        /** [path] is the secret part of the address the browser wrote into its profile folder. */
        suspend fun open(port: Int, path: String): CdpConnection {
            val connection = CdpConnection()
            connection.socket = client.newWebSocket(Request.Builder().url("ws://127.0.0.1:$port$path").build(), connection)
            try {
                withTimeoutOrNull(OPEN_TIMEOUT_MS) { connection.opened.await() } ?: throw connection.gone()
            } catch (e: Exception) {
                connection.close()
                throw e
            }
            return connection
        }
    }
}
