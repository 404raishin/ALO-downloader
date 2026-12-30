package com.alo.downloader.engine.ytdlp

import com.alo.downloader.core.engine.ImpersonateTarget
import com.alo.downloader.platform.AppDirs
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

// Placeholder until the Windows version of this class is written.
@Singleton
class YtDlpRuntime @Inject constructor(private val dirs: AppDirs) {
    val isReady: Boolean get() = false
    val initError: String? get() = "yt-dlp is not available"

    val cacheDir: File get() = File(dirs.cache, "yt-dlp")

    /** In-app updates of yt-dlp (official zipapps); the newest one is used, else the bundled copy. */
    val updateDir: File get() = File(dirs.data, "yt-dlp").apply { mkdirs() }

    /** What yt-dlp's `--downloader` gets for aria2c. */
    val aria2c: String get() = "aria2c"

    /** CA bundle for aria2c, or null when it uses the system's certificates. */
    val caCertificate: String? get() = null

    suspend fun ensureReady(): Boolean = false

    suspend fun execute(
        args: List<String>,
        callId: String = UUID.randomUUID().toString(),
        callback: YtDlpCallback? = null,
        collectOut: Boolean = false,
    ): YtDlpResponse = error("yt-dlp is not available")

    fun cancel(callId: String) = Unit

    fun version(): String? = null

    fun curlCffiVersion(): String? = null

    suspend fun impersonateTargets(): List<ImpersonateTarget> = emptyList()

    suspend fun canImpersonate(): Boolean = false

    /** "bundled" or the path of the in-app update yt-dlp is imported from. */
    fun loadedFrom(): String? = null

    /** What YouTube downloads lack, or null when all is there. */
    fun selfCheck(): String? = initError
}
