package com.alo.downloader.host.python

import com.alo.downloader.host.AppLog
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.io.BufferedReader
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What an engine reports while it runs. */
interface PythonEvents {
    fun onLine(stream: String, line: String)

    /** From yt-dlp's progress hook; -1 means unknown. */
    fun onProgress(percent: Double, etaSeconds: Long, speed: Double) = Unit
}

class PythonException(message: String) : IOException(message)

/** One Python process running alo_host.py. It does one thing at a time; [cancel] may come from any thread. */
internal class PythonWorker(tools: PythonTools, environment: Map<String, String?>) {
    private val process: Process
    private val tree: ProcessTree
    private val requests get() = process.outputStream
    private val answers: BufferedReader
    private val log: Thread
    private val lastErrors = ArrayDeque<String>()

    @Volatile var canceled = false
        private set

    val isAlive: Boolean get() = process.isAlive

    /** False while an answer is still to come, also when nobody waits for it any more. */
    @Volatile var isFree = true
        private set

    init {
        // -I and -X utf8: neither the user's own Python settings nor the Windows code page count.
        // -B: ALO's program folder stays as it was installed.
        val command = listOf(tools.python.path, "-I", "-B", "-X", "utf8", tools.scripts.first().resolve(PythonTools.HOST).path) +
            tools.scripts.drop(1).map { it.path }
        process = ProcessBuilder(command).apply {
            environment().keys.removeAll { it.startsWith("PYTHON", ignoreCase = true) }
            environment.forEach { (name, value) -> if (value == null) environment().remove(name) else environment()[name] = value }
            directory(tools.scripts.first())
        }.start()
        tree = ProcessTree.of(process)
        answers = process.inputStream.bufferedReader()
        log = thread(isDaemon = true, name = "python-log-${process.pid()}") {
            runCatching {
                process.errorStream.bufferedReader().forEachLine { line ->
                    // aria2c's progress, once a second.
                    if (line.isBlank() || line.startsWith("[#")) return@forEachLine
                    synchronized(lastErrors) {
                        lastErrors.addLast(line)
                        if (lastErrors.size > 20) lastErrors.removeFirst()
                    }
                    AppLog.write('D', TAG, line)
                }
            }
        }
    }

    /** Blocks until Python has answered. */
    fun call(op: String, args: JsonObject, events: PythonEvents?): JsonElement {
        isFree = false
        try {
            send(JsonObject(mapOf("op" to JsonPrimitive(op), "args" to args)))
            while (true) {
                val message = Json.parseToJsonElement(answers.readLine() ?: break).jsonObject
                message["line"]?.jsonArray?.let { (stream, text) ->
                    events?.onLine(stream.jsonPrimitive.content, text.jsonPrimitive.content)
                }
                message["progress"]?.jsonArray?.let { (percent, eta, speed) ->
                    events?.onProgress(percent.jsonPrimitive.double, eta.jsonPrimitive.long, speed.jsonPrimitive.double)
                }
                isFree = "error" in message || "result" in message
                message["error"]?.let { throw PythonException(it.jsonPrimitive.content) }
                message["result"]?.let { return it }
            }
        } catch (e: PythonException) {
            throw e
        } catch (e: IOException) {
            if (canceled) throw PythonException("Canceled")
            throw PythonException("${e.message}\n${errors()}")
        }
        throw PythonException(if (canceled) "Canceled" else "Python ended with code ${exitCode()}\n${errors()}")
    }

    /** Lets the engine stop by itself (it closes its files), then ends whatever is left. */
    fun cancel() {
        synchronized(this) {
            if (canceled) return
            canceled = true
        }
        runCatching { send(CANCEL) }
        thread(isDaemon = true, name = "python-cancel") {
            Thread.sleep(GRACE_MS)
            close()
        }
    }

    fun close() {
        tree.kill()
        // Its files stay locked until it is gone.
        process.waitFor(2, TimeUnit.SECONDS)
    }

    @Synchronized
    private fun send(message: JsonObject) {
        requests.write((message.toString() + "\n").toByteArray())
        requests.flush()
    }

    private fun exitCode(): Int? = if (process.waitFor(5, TimeUnit.SECONDS)) process.exitValue() else null

    private fun errors(): String {
        // The reason comes last, and by another pipe.
        log.join(1_000)
        return synchronized(lastErrors) { lastErrors.joinToString("\n") }
    }

    companion object {
        private const val TAG = "Python"
        private const val GRACE_MS = 2_000L
        private val CANCEL = JsonObject(mapOf("op" to JsonPrimitive("cancel")))

        fun args(vararg values: Pair<String, Any?>): JsonObject = JsonObject(
            values.associate { (name, value) ->
                name to when (value) {
                    is Boolean -> JsonPrimitive(value)
                    is List<*> -> JsonArray(value.map { JsonPrimitive(it as String) })
                    else -> JsonPrimitive(value as String?)
                }
            },
        )

        val JsonElement?.text: String? get() = (this as? JsonPrimitive)?.contentOrNull
    }
}
