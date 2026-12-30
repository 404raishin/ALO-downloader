package com.alo.downloader.host.python

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.util.Timer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.timer

/**
 * Python processes for the engines, one per run that is going on. A finished one is kept for a
 * while with its modules loaded, because starting Python and importing yt-dlp takes seconds.
 */
class PythonHost(val tools: PythonTools, cacheDir: File) : AutoCloseable {
    private class Idle(val worker: PythonWorker, val since: Long)

    private val idle = ArrayDeque<Idle>()
    private val running: MutableSet<PythonWorker> = ConcurrentHashMap.newKeySet()
    private var closed = false

    /** Emptied at every start: a cancelled run leaves its files, cookies among them. */
    private val temp = File(cacheDir, "tmp").apply {
        deleteRecursively()
        mkdirs()
    }
    private val reaper: Timer = timer("python-idle", daemon = true, period = IDLE_MS / 4, initialDelay = IDLE_MS) { closeIdle(IDLE_MS) }

    private val environment: Map<String, String?> = buildMap {
        for (name in listOf("TMPDIR", "TEMP", "TMP")) put(name, temp.path)
        // gallery-dl looks for ffmpeg on PATH.
        val folders = listOfNotNull(tools.ffmpeg?.parentFile, tools.aria2c?.parentFile).distinct()
        put("PATH", (folders.map { it.path } + System.getenv("PATH").orEmpty()).joinToString(File.pathSeparator))
        // The user's own yt-dlp plug-ins were not written for ALO.
        put("YTDLP_NO_PLUGINS", "1")
    }

    /** A handle to stop one call from outside, before or while it runs. */
    class Call {
        @Volatile var canceled = false
            private set
        private var worker: PythonWorker? = null

        @Synchronized
        fun cancel() {
            canceled = true
            worker?.cancel()
        }

        @Synchronized
        internal fun runsIn(target: PythonWorker?) {
            worker = target
            if (canceled) target?.cancel()
        }
    }

    /** Runs [op] of alo_host.py. Cancelling the coroutine stops it, with every program it started. */
    suspend fun call(op: String, args: JsonObject, events: PythonEvents? = null, handle: Call = Call()): JsonElement = coroutineScope {
        val answer = async(Dispatchers.IO) { callBlocking(op, args, events, handle) }
        try {
            answer.await()
        } catch (e: CancellationException) {
            handle.cancel()
            throw e
        }
    }

    fun callBlocking(op: String, args: JsonObject, events: PythonEvents? = null, handle: Call = Call()): JsonElement {
        if (handle.canceled) throw PythonException("Canceled")
        val worker = take()
        handle.runsIn(worker)
        try {
            return worker.call(op, args, events)
        } finally {
            handle.runsIn(null)
            release(worker)
        }
    }

    private fun take(): PythonWorker = synchronized(idle) {
        check(!closed) { "ALO is closing" }
        while (idle.isNotEmpty()) {
            val worker = idle.removeLast().worker
            if (worker.isAlive) return@synchronized worker.also { running += it }
            worker.close()
        }
        null
    } ?: PythonWorker(tools, environment).also { running += it }

    private fun release(worker: PythonWorker) {
        running -= worker
        // After a cancel something it started may still be there.
        val keep = !worker.canceled && worker.isFree && worker.isAlive && synchronized(idle) {
            if (!closed) idle.addLast(Idle(worker, System.nanoTime()))
            !closed
        }
        if (!keep) worker.close()
    }

    private fun closeIdle(olderThanMs: Long) {
        val old = synchronized(idle) {
            idle.filter { TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - it.since) >= olderThanMs }.also { idle.removeAll(it) }
        }
        old.forEach { it.worker.close() }
    }

    /** Ends idle processes, so files they opened or imported can be replaced. */
    fun closeIdle() = closeIdle(0)

    override fun close() {
        reaper.cancel()
        synchronized(idle) { closed = true }
        closeIdle()
        running.forEach { it.close() }
        temp.deleteRecursively()
    }

    private companion object { const val IDLE_MS = 5 * 60_000L }
}
