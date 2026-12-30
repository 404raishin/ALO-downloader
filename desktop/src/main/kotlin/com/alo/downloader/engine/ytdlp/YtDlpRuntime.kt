package com.alo.downloader.engine.ytdlp

import android.util.Log
import com.alo.downloader.core.engine.ImpersonateTarget
import com.alo.downloader.core.engine.Impersonation
import com.alo.downloader.engine.python.PythonProcesses
import com.alo.downloader.host.python.PythonEvents
import com.alo.downloader.host.python.PythonHost
import com.alo.downloader.host.python.YtDlpPython
import com.alo.downloader.platform.AppDirs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** yt-dlp in Python processes of its own, with the ffmpeg, aria2c and QuickJS from ALO's folder. */
@Singleton
class YtDlpRuntime @Inject constructor(private val dirs: AppDirs, private val processes: PythonProcesses) {
    private val mutex = Mutex()
    private val running = ConcurrentHashMap<String, PythonHost.Call>()
    private val python by lazy { YtDlpPython(processes.host, updateDir, cacheDir) }

    @Volatile var isReady = false
        private set

    @Volatile var initError: String? = null
        private set

    val cacheDir: File get() = File(dirs.cache, "yt-dlp")

    /** In-app updates of yt-dlp (official zipapps); the newest one is used, else the bundled copy. */
    val updateDir: File get() = File(dirs.data, "yt-dlp").apply { mkdirs() }

    /** What yt-dlp's `--downloader` gets for aria2c. */
    val aria2c: String get() = runCatching { processes.host.tools.aria2c?.path }.getOrNull() ?: "aria2c"

    /** CA bundle for aria2c, or null when it uses the system's certificates. */
    val caCertificate: String? get() = null

    suspend fun ensureReady(): Boolean {
        if (isReady) return true
        return mutex.withLock {
            if (isReady) return@withLock true
            withContext(Dispatchers.IO) {
                runCatching { python.version() }.onFailure {
                    Log.e(TAG, "yt-dlp init failed", it)
                    initError = it.message ?: it.toString()
                }.isSuccess
            }.also { isReady = it }
        }
    }

    /** Runs yt-dlp with [args] (the URL included). Cancelling the coroutine stops it and what it started. */
    suspend fun execute(
        args: List<String>,
        callId: String = UUID.randomUUID().toString(),
        callback: YtDlpCallback? = null,
        collectOut: Boolean = false,
    ): YtDlpResponse {
        val call = PythonHost.Call()
        running[callId] = call
        try {
            val response = python.run(args, callback?.let(::Events), collectOut, call)
            return YtDlpResponse(response.exitCode, response.out, response.err, response.canceled)
        } finally {
            running.remove(callId, call)
        }
    }

    private class Events(private val callback: YtDlpCallback) : PythonEvents {
        override fun onLine(stream: String, line: String) = callback.onLine(stream, line)
        override fun onProgress(percent: Double, etaSeconds: Long, speed: Double) = callback.onProgress(percent, etaSeconds, speed)
    }

    /** Stops the run [callId]; does nothing when it is not running. */
    fun cancel(callId: String) {
        running[callId]?.cancel()
    }

    private fun current(): YtDlpPython.Version? =
        runCatching { python.version() }.onFailure { Log.w(TAG, "version failed", it) }.getOrNull()

    /** Version of the yt-dlp in use (an in-app update if one is installed). */
    fun version(): String? = current()?.version

    /** "bundled" or the path of the in-app update yt-dlp is imported from. */
    fun loadedFrom(): String? = current()?.from

    @Volatile private var curlCffi: String? = null

    /** Version of curl_cffi, the library behind yt-dlp's `--impersonate`, or null when it does not load. */
    fun curlCffiVersion(): String? = curlCffi
        ?: runCatching { python.curlCffiVersion() }.onFailure { Log.w(TAG, "curl_cffi check failed", it) }.getOrNull().also { curlCffi = it }

    /** What `yt-dlp --list-impersonate-targets` reports, available or not. */
    suspend fun impersonateTargets(): List<ImpersonateTarget> {
        val response = execute(listOf("--list-impersonate-targets"), collectOut = true)
        if (response.exitCode != 0) Log.w(TAG, "--list-impersonate-targets failed: ${response.err}")
        return Impersonation.parseTargets(response.out)
    }

    /** Last answer of [canImpersonate], with the yt-dlp copy it was asked of. */
    @Volatile private var impersonation: Pair<String?, Boolean>? = null

    /** True when yt-dlp can pose as a browser. Remembered until another yt-dlp copy is loaded. */
    suspend fun canImpersonate(): Boolean {
        if (!ensureReady()) return false
        val copy = withContext(Dispatchers.IO) { if (curlCffiVersion() == null) null else loadedFrom() } ?: return false
        impersonation?.takeIf { it.first == copy }?.let { return it.second }
        val targets = runCatching { impersonateTargets() }.onFailure { if (it is CancellationException) throw it }.getOrDefault(emptyList())
        return Impersonation.canImpersonate(targets).also { impersonation = copy to it }
    }

    /** What YouTube downloads lack, or null when all is there. */
    fun selfCheck(): String? = runCatching { python.selfCheck() }.getOrElse { it.message ?: it.toString() }

    private companion object { const val TAG = "YtDlpRuntime" }
}
