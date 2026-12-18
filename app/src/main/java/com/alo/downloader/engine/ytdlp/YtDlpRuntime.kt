package com.alo.downloader.engine.ytdlp

import android.content.Context
import android.util.Log
import com.alo.downloader.engine.python.EmbeddedPython
import com.chaquo.python.PyObject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Result of one yt-dlp run. [out] is only filled when asked for (e.g. --dump-single-json). */
data class YtDlpResponse(val exitCode: Int, val out: String, val err: String, val canceled: Boolean)

/** Called from Python (alo_ytdlp.py); method names and types must match it. */
interface YtDlpCallback {
    /** One line of yt-dlp's output; [stream] is "out" or "err". */
    fun onLine(stream: String, line: String)

    /** From yt-dlp's progress hook; -1 means unknown. Speed is in bytes per second. */
    fun onProgress(percent: Double, etaSeconds: Long, speed: Double)
}

/**
 * yt-dlp running inside the app's Chaquopy Python (app/src/main/python/alo_ytdlp.py), with
 * ffmpeg, aria2c and QuickJS from youtubedl-android ([NativeTools]). Several runs may go
 * at the same time, each on its own thread.
 */
@Singleton
class YtDlpRuntime @Inject constructor(@ApplicationContext private val context: Context) {
    private val mutex = Mutex()
    private val tools = NativeTools(context)
    private val running = ConcurrentHashMap.newKeySet<String>()

    @Volatile var isReady = false
        private set

    @Volatile var initError: String? = null
        private set

    @Volatile private var module: PyObject? = null

    suspend fun ensureReady(): Boolean {
        if (isReady) return true
        return mutex.withLock {
            if (isReady) return@withLock true
            withContext(Dispatchers.IO) {
                runCatching {
                    tools.prepare()
                    val bridge = EmbeddedPython.module(context, "alo_ytdlp")
                    val env = tools.environment()
                    bridge.callAttr("configure", env.keys.toTypedArray(), env.values.toTypedArray())
                    // Imports yt-dlp (the newest in-app update, else the bundled copy).
                    bridge.callAttr("version", updateDir.absolutePath)
                    module = bridge
                }.onFailure {
                    Log.e(TAG, "yt-dlp init failed", it)
                    initError = it.message ?: it.toString()
                }.isSuccess
            }.also { isReady = it }
        }
    }

    /**
     * yt-dlp's cache. Without it yt-dlp parses YouTube's whole player script in QuickJS on
     * every download (minutes on a phone) instead of reusing the preprocessed player.
     */
    val cacheDir: File get() = File(context.cacheDir, "yt-dlp")

    /** In-app updates of yt-dlp (official zipapps); the newest one is used, else the bundled copy. */
    val updateDir: File get() = File(context.filesDir, "yt-dlp").apply { mkdirs() }

    /** CA bundle passed to aria2c, which does not use Android's certificate store. */
    val caCertificate: String?
        get() = if (!isReady) null else tools.caBundle.takeIf { it.exists() }?.absolutePath

    /** Options every run gets, before the caller's (so user options can still override them). */
    fun baseArgs(): List<String> = listOf(
        "--ignore-config",
        "--cache-dir", cacheDir.apply { mkdirs() }.absolutePath,
        "--ffmpeg-location", tools.ffmpeg.absolutePath,
        "--js-runtimes", "quickjs:" + tools.quickJs.absolutePath,
    )

    /**
     * Runs yt-dlp with [args] (the URL included). Blocks a thread from [Dispatchers.IO];
     * cancelling the coroutine stops the run and throws CancellationException.
     */
    suspend fun execute(
        args: List<String>,
        callId: String = UUID.randomUUID().toString(),
        callback: YtDlpCallback? = null,
        collectOut: Boolean = false,
    ): YtDlpResponse {
        val bridge = module ?: error(initError ?: "yt-dlp is not ready")
        val argv = (baseArgs() + args).toTypedArray()
        running += callId
        try {
            return coroutineScope {
                // The Python call blocks; a sibling coroutine turns cancellation into cancel().
                val watcher = launch(Dispatchers.Default) {
                    try {
                        awaitCancellation()
                    } finally {
                        cancel(callId)
                    }
                }
                try {
                    runInterruptible(Dispatchers.IO) {
                        val result = bridge.callAttr("run", callId, argv, callback, collectOut, updateDir.absolutePath).asList()
                        YtDlpResponse(
                            exitCode = result[0].toInt(),
                            out = result[1].toString(),
                            err = result[2].toString(),
                            canceled = result[3].toBoolean(),
                        )
                    }
                } finally {
                    watcher.cancel()
                }
            }
        } finally {
            running -= callId
        }
    }

    /** Stops the run [callId]; does nothing when it is not running. */
    fun cancel(callId: String) {
        if (callId !in running) return
        runCatching { module?.callAttr("cancel", callId) }.onFailure { Log.w(TAG, "cancel failed", it) }
    }

    /** Version of the yt-dlp in use (an in-app update if one is installed). */
    fun version(): String? {
        val bridge = module ?: return null
        return runCatching { bridge.callAttr("version", updateDir.absolutePath).toString() }
            .onFailure { Log.w(TAG, "version failed", it) }
            .getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** "bundled" or the path of the in-app update yt-dlp is imported from. */
    fun loadedFrom(): String? = runCatching { module?.callAttr("loaded_from")?.toString() }.getOrNull()

    /**
     * Checks what YouTube downloads need besides yt-dlp: the challenge solver scripts
     * (yt-dlp-ejs) and a working QuickJS. Null when fine, otherwise the problems.
     */
    fun selfCheck(): String? {
        val bridge = module ?: return initError ?: "yt-dlp is not ready"
        return runCatching {
            bridge.callAttr("self_check", tools.quickJs.absolutePath, updateDir.absolutePath).toString()
        }.getOrElse { it.toString() }.takeIf { it.isNotBlank() }
    }

    private companion object { const val TAG = "YtDlpRuntime" }
}
