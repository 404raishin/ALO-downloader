package com.alo.downloader.engine.gallerydl

import android.util.Log
import com.alo.downloader.engine.python.PythonProcesses
import com.alo.downloader.host.python.GalleryDlPython
import com.alo.downloader.host.python.PythonEvents
import com.alo.downloader.host.python.PythonHost
import com.alo.downloader.platform.AppDirs
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/** gallery-dl in Python processes of its own. */
@Singleton
class GalleryDlRuntime @Inject constructor(private val dirs: AppDirs, private val processes: PythonProcesses) {
    private val lastId = AtomicLong()
    private val running = ConcurrentHashMap<Long, PythonHost.Call>()
    private val python by lazy { GalleryDlPython(processes.host, wheelDir, File(dirs.cache, "gallery-dl")) }

    /** Updated gallery-dl wheels downloaded in-app live here and override the bundled copy. */
    val wheelDir: File get() = File(dirs.data, "gallery-dl").apply { mkdirs() }

    @Volatile var initError: String? = null
        private set

    @Volatile private var ready = false

    /** Starts Python when needed; false says [initError]. */
    fun isAvailable(): Boolean = ready || runCatching { python.version() }.onFailure {
        Log.e(TAG, "gallery-dl init failed", it)
        initError = it.message ?: it.toString()
    }.isSuccess.also { ready = it }

    /** Runs gallery-dl and returns its exit code. Blocks; several runs may go on at once. */
    fun run(args: List<String>, callback: GalleryDlCallback): Int = start(callback) { events, call -> python.run(args, events, call) }

    /** Prints what [args] would download. Never waits for other runs, so never [BUSY]. */
    @Suppress("UNUSED_PARAMETER")
    fun list(args: List<String>, callback: GalleryDlCallback, waitSeconds: Double): Int =
        start(callback) { events, call -> python.list(args, events, call) }

    private fun start(callback: GalleryDlCallback, run: (PythonEvents, PythonHost.Call) -> Int): Int {
        val id = lastId.incrementAndGet()
        val call = PythonHost.Call()
        running[id] = call
        try {
            callback.onThread(id)
            // Asked after onThread: a cancel is seen here or reaches the call.
            if (callback.isCanceled()) return GalleryDlPython.CANCELED
            val events = object : PythonEvents {
                override fun onLine(stream: String, line: String) = callback.onLine(stream, line)
            }
            return run(events, call)
        } finally {
            running.remove(id)
        }
    }

    /** Stops the run that reported [thread]; does nothing when it has ended. */
    fun cancel(thread: Long) {
        running[thread]?.cancel()
    }

    fun version(): String? = runCatching { python.version() }.onFailure { Log.w(TAG, "version failed", it) }.getOrNull()

    companion object {
        private const val TAG = "GalleryDlRuntime"

        /** As in alo_gallerydl.py. */
        const val BUSY = -2
    }
}
