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
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

internal val NO_PARAMS = JsonObject(emptyMap())

/**
 * The connection to a browser's DevTools. Pages are sessions on it ("flat" mode).
 * Listeners run on the connection's own thread, in the order the browser sent the events, and
 * must not wait for anything: they answer with [post] or [ask].
 */
internal class CdpConnection(pipes: BrowserPipes) {
    /** For a thread of its own, because writing waits while the browser is busy. */
    private val outgoing = LinkedBlockingQueue<ByteArray>()
    private val nextId = AtomicInteger()
    private val waiting = ConcurrentHashMap<Int, (JsonObject?) -> Unit>()
    private val listeners = ConcurrentHashMap<String, (String, JsonObject) -> Unit>()
    private val end = CompletableDeferred<Unit>()

    /** Completes when the browser went away or [close] was called. */
    val closed: Job get() = end

    init {
        // Another process that Windows let inherit the pipe would keep it open.
        pipes.process.onExit().thenRun(::finish)
        thread(name = "browser-read", isDaemon = true) {
            try {
                pipes.fromBrowser.use { input ->
                    val message = ByteArrayOutputStream()
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        var start = 0
                        for (i in 0 until count) if (buffer[i] == END) {
                            message.write(buffer, start, i - start)
                            onMessage(message.toString(Charsets.UTF_8))
                            message.reset()
                            start = i + 1
                        }
                        message.write(buffer, start, count - start)
                    }
                }
            } catch (e: IOException) {
                // The process was ended.
            } finally {
                close()
            }
        }
        thread(name = "browser-write", isDaemon = true) {
            try {
                pipes.toBrowser.use { output ->
                    while (true) {
                        val message = outgoing.take()
                        if (message === LAST) break
                        output.write(message)
                        output.flush()
                    }
                }
            } catch (e: IOException) {
                finish()
            }
        }
    }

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

    /** The browser ends by itself then, if it has not been asked to before. */
    fun close() {
        finish()
        outgoing += LAST
    }

    private fun transmit(id: Int, method: String, params: JsonObject, session: String?) {
        val message = buildJsonObject {
            put("id", id)
            put("method", method)
            put("params", params)
            if (session != null) put("sessionId", session)
        }
        outgoing += message.toString().toByteArray() + END
    }

    private fun gone() = BrowserException("the browser went away")

    private fun finish() {
        if (!end.complete(Unit)) return
        waiting.keys.toList().forEach { waiting.remove(it)?.invoke(null) }
        listeners.clear()
    }

    private fun onMessage(text: String) {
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

    companion object {
        const val COMMAND_TIMEOUT_MS = 10_000L
        private const val END: Byte = 0
        private val LAST = ByteArray(0)
    }
}
