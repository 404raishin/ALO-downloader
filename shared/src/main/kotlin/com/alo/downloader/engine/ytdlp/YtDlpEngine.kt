package com.alo.downloader.engine.ytdlp

import android.util.Log
import com.alo.downloader.core.engine.DownloadEngine
import com.alo.downloader.core.engine.EngineJob
import com.alo.downloader.core.engine.EngineProgress
import com.alo.downloader.core.engine.EngineResult
import com.alo.downloader.core.engine.EngineStage
import com.alo.downloader.core.engine.ErrorClassifier
import com.alo.downloader.core.engine.GenericArchiveKey
import com.alo.downloader.core.engine.Impersonation
import com.alo.downloader.core.engine.OutputScanner
import com.alo.downloader.core.engine.PlayCapture
import com.alo.downloader.core.engine.ProgressListener
import com.alo.downloader.core.engine.YtDlpArgs
import com.alo.downloader.core.engine.YtDlpOutput
import com.alo.downloader.core.router.ProfileLinks
import com.alo.downloader.core.model.DownloadError
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform
import kotlinx.coroutines.CancellationException
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class YtDlpEngine @Inject constructor(
    private val runtime: YtDlpRuntime,
    /** Finds higher qualities that only load once a general website's player starts; null in tests. */
    private val playCapture: PlayCaptureStep? = null,
) : DownloadEngine {
    override val type = EngineType.YT_DLP

    override suspend fun isAvailable(): Boolean = runtime.ensureReady()

    override suspend fun download(job: EngineJob, listener: ProgressListener): EngineResult {
        if (!runtime.ensureReady()) {
            return EngineResult.Failure(
                DownloadError(FailureReason.ENGINE_UNAVAILABLE, runtime.initError ?: "yt-dlp is not available", type),
            )
        }
        job.workDir.mkdirs()
        val outcome = playCapture?.takeIf { it.applies(job) }?.let { step ->
            listener.onProgress(EngineProgress(line = PlayCapture.PROGRESS_LINE))
            try {
                step.run(job)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "${job.taskId}: play-to-find-qualities failed", e)
                null
            }
        }
        outcome?.let { listener.onProgress(EngineProgress(line = it.summary)) }
        // General websites: one archive key per page, so videos whose URLs or quality lists
        // share a file name are not skipped as already downloaded.
        val keyArgs = if (job.platform == Platform.GENERIC && job.options.useArchive && job.archiveFile != null) {
            GenericArchiveKey.args(job.url)
        } else {
            emptyList()
        }
        val plan = outcome?.plan
        if (plan != null) {
            Log.i(TAG, "${job.taskId}: downloading the quality list the page's player loaded")
            val result = downloadPage(job.copy(url = plan.url), listener, plan.extraArgs + keyArgs)
            if (result is EngineResult.Success || result.reason in FINAL) return result
            Log.i(TAG, "${job.taskId}: the quality list failed, downloading the page itself: $result")
            listener.onProgress(EngineProgress(line = PlayCapture.FALLBACK_LINE))
            job.workDir.listFiles()?.filter { it.name != ".meta" }?.forEach { it.deleteRecursively() }
        }
        return downloadPage(job, listener, keyArgs).withNote(outcome?.summary)
    }

    /** The page download with its fallbacks, then once more as a browser if the site refused us. */
    private suspend fun downloadPage(job: EngineJob, listener: ProgressListener, baseArgs: List<String> = emptyList()): EngineResult {
        val result = downloadWithFallbacks(job, listener, baseArgs)
        // Sites that refuse non-browser clients (Cloudflare and other anti-bot checks): try
        // once more posing as a browser, when this build has curl_cffi (arm64 builds).
        val failure = result as? EngineResult.Failure ?: return result
        val retry = Impersonation.retryArgs(
            failure.error.log.ifBlank { failure.error.message },
            job.options.customArgsFor(EngineType.YT_DLP),
        ) ?: return result
        if (!runtime.canImpersonate()) {
            Log.i(TAG, "${job.taskId}: site blocked the download; no browser impersonation in this build")
            return result
        }
        Log.i(TAG, "${job.taskId}: site blocked the download, retrying with $retry: ${failure.error}")
        listener.onProgress(EngineProgress(line = Impersonation.RETRY_LINE))
        // aria2c would make the media requests without the browser fingerprint.
        return attempt(job.copy(options = job.options.copy(useAria2c = false)), listener, baseArgs + retry)
    }

    /** Puts the quality summary at the top of a failure's log, so copying the error includes it. */
    private fun EngineResult.withNote(note: String?): EngineResult {
        if (note == null || this !is EngineResult.Failure) return this
        return EngineResult.Failure(error.copy(log = (note + "\n" + error.log).trim()))
    }

    private suspend fun downloadWithFallbacks(job: EngineJob, listener: ProgressListener, baseArgs: List<String> = emptyList()): EngineResult {
        val fast = if (job.platform == Platform.YOUTUBE) YtDlpArgs.fastYoutubeArgs(job.options, job.cookieFile != null) else null
        if (fast != null) {
            val result = attempt(job, listener, baseArgs + fast)
            if (result is EngineResult.Success || result.reason in FINAL || result.reason in NOT_CLIENT_SPECIFIC) return result
            Log.i(TAG, "${job.taskId}: JS-free YouTube clients failed, retrying with the defaults: $result")
            listener.onProgress(EngineProgress(line = RETRY_DEFAULT_CLIENTS))
        }
        val result = attempt(job, listener, baseArgs)
        // aria2c can fail where yt-dlp's own downloader works (TLS, server quirks); try once without it.
        if (job.options.useAria2c && result is EngineResult.Failure && result.reason !in FINAL &&
            result.error.message.contains("aria2", ignoreCase = true)
        ) {
            Log.i(TAG, "${job.taskId}: aria2c failed, retrying with yt-dlp's downloader: ${result.error}")
            listener.onProgress(EngineProgress(line = RETRY_WITHOUT_ARIA2C))
            return attempt(job.copy(options = job.options.copy(useAria2c = false)), listener, baseArgs)
        }
        return result
    }

    /** taskId -> id of the yt-dlp run currently working on it, for [cancel]. */
    private val calls = ConcurrentHashMap<String, String>()

    /** One run, repeated without subtitles when only those were refused: yt-dlp fetches them before the video. */
    private suspend fun attempt(job: EngineJob, listener: ProgressListener, extraArgs: List<String> = emptyList()): EngineResult {
        val result = runOnce(job, listener, extraArgs)
        if (result !is EngineResult.Failure || result.reason in FINAL || SUBTITLES_FAILED !in result.error.log) return result
        Log.i(TAG, "${job.taskId}: subtitles failed, retrying without them: ${result.error}")
        listener.onProgress(EngineProgress(line = RETRY_WITHOUT_SUBTITLES))
        return runOnce(job, listener, extraArgs + YtDlpArgs.NO_SUBTITLES)
    }

    private suspend fun runOnce(job: EngineJob, listener: ProgressListener, extraArgs: List<String>): EngineResult {
        val metaFile = File(job.workDir, ".meta/info.tsv").apply { parentFile?.mkdirs(); delete() }
        val args = YtDlpArgs.build(job.options, job.workDir, job.cookieFile, job.archiveFile, aria2cCaCertificate = runtime.caCertificate, url = job.url) +
            extraArgs + listOf("--print-to-file", "video:%(title)s\t%(thumbnail)s", metaFile.absolutePath) + job.url
        val log = OutputTail()
        val callback = ProgressCallback(listener, log, metaFile)
        val callId = job.taskId + "/" + UUID.randomUUID()
        calls[job.taskId] = callId

        val response = try {
            runtime.execute(args, callId, callback)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return EngineResult.Failure(DownloadError(FailureReason.UNKNOWN, e.message ?: e.toString(), type))
        } finally {
            calls.remove(job.taskId, callId)
        }
        if (response.canceled) return EngineResult.Failure(DownloadError(FailureReason.CANCELED, "Canceled", type))

        val title = callback.title ?: readTitle(metaFile)
        if (response.exitCode != 0) {
            val text = (response.err + "\n" + log.text()).trim().ifEmpty { "yt-dlp exited with code ${response.exitCode}" }
            val error = ErrorClassifier.toError(text, type, job.cookieFile != null)
            // A channel without Shorts, for one.
            return EngineResult.Failure(if (NO_TAB in text) error.copy(reason = FailureReason.NO_MEDIA) else error)
        }
        val files = OutputScanner.scan(job.workDir)
        return when {
            files.isNotEmpty() || callback.alreadyDone ->
                EngineResult.Success(
                    files, title,
                    alreadyDownloaded = files.isEmpty(),
                    mayHaveMore = ProfileLinks.part(job.url, job.options)?.let { callback.listTotal >= it.count() } == true,
                )
            else -> EngineResult.Failure(
                ErrorClassifier.toError(log.text() + "\n" + response.err, type, job.cookieFile != null).let {
                    if (it.reason == FailureReason.UNKNOWN) it.copy(reason = FailureReason.NO_MEDIA) else it
                },
            )
        }
    }

    override fun cancel(taskId: String) {
        calls[taskId]?.let(runtime::cancel)
    }

    /** Turns yt-dlp's output lines and progress hook into [EngineProgress] updates. */
    private inner class ProgressCallback(
        private val listener: ProgressListener,
        private val log: OutputTail,
        private val metaFile: File,
    ) : YtDlpCallback {
        @Volatile var title: String? = null
        @Volatile var alreadyDone = false
        @Volatile var listTotal = 0
        private var lastMetaCheck = 0L
        private var stage: EngineStage? = null
        private var percent: Float? = null
        @Volatile private var hookPercent: Float? = null
        @Volatile private var hookEta: Long? = null
        @Volatile private var hookSpeed: Double? = null

        override fun onProgress(percent: Double, etaSeconds: Long, speed: Double) {
            hookPercent = percent.takeIf { it >= 0 }?.toFloat()
            hookEta = etaSeconds.takeIf { it >= 0 }
            hookSpeed = speed.takeIf { it >= 0 }
        }

        @Synchronized
        override fun onLine(stream: String, line: String) {
            if (ALREADY.containsMatchIn(line)) alreadyDone = true
            // Errors and warnings come back with the result; the task card shows progress lines.
            if (stream != "out") return
            log.add(line)
            YtDlpOutput.playlistTotal(line)?.let { listTotal = maxOf(listTotal, it) }
            val now = System.currentTimeMillis()
            if (title == null && now - lastMetaCheck > 1000) {
                lastMetaCheck = now
                title = readTitle(metaFile)
            }
            val lineStage = YtDlpOutput.stage(line)
            lineStage?.let {
                if (it != stage) percent = null
                stage = it
            }
            val downloading = lineStage == EngineStage.DOWNLOADING
            // Keep the last percentage between download lines so the bar does not flicker.
            (YtDlpOutput.percent(line) ?: hookPercent.takeIf { downloading })?.let { percent = it }
            listener.onProgress(
                EngineProgress(
                    percent = percent,
                    etaSeconds = YtDlpOutput.etaSeconds(line) ?: hookEta.takeIf { downloading },
                    speed = SPEED.find(line)?.groupValues?.get(1) ?: hookSpeed.takeIf { downloading }?.let(YtDlpOutput::formatSpeed),
                    title = title,
                    line = line,
                    stage = stage,
                ),
            )
        }
    }

    private fun readTitle(file: File): String? = runCatching {
        file.takeIf { it.exists() }?.readLines()?.firstOrNull()?.substringBefore('\t')?.takeIf { it.isNotBlank() && it != "NA" }
    }.getOrNull()

    private val EngineResult.reason get() = (this as? EngineResult.Failure)?.error?.reason

    companion object {
        private const val TAG = "YtDlpEngine"

        /** Progress lines announcing a second attempt (shown on the task card, checked by tests). */
        const val RETRY_DEFAULT_CLIENTS = "[ALO] Fast YouTube clients failed, retrying with yt-dlp's defaults"
        const val RETRY_WITHOUT_ARIA2C = "[ALO] aria2c failed, retrying with yt-dlp's own downloader"
        const val RETRY_WITHOUT_SUBTITLES = "[ALO] Subtitles could not be downloaded, retrying without them"

        private val NO_TAB = Regex("does not have an? \\w+ tab")
        private const val SUBTITLES_FAILED = "Unable to download video subtitles"

        /** Failures another attempt with different options cannot fix. */
        private val FINAL = setOf(FailureReason.CANCELED, FailureReason.STORAGE)

        /** YouTube answers these the same for every client (bot check, age gate), so retrying is wasted time. */
        private val NOT_CLIENT_SPECIFIC = setOf(FailureReason.LOGIN_REQUIRED, FailureReason.COOKIE_EXPIRED, FailureReason.RATE_LIMITED)
        private val SPEED = Regex("""at\s+~?\s*([\d.]+\s*[KMGT]?i?B/s)""")
        private val ALREADY = Regex("""has already been (recorded in the archive|downloaded)""")
    }
}

/** Keeps the last lines of engine output for error reporting. */
class OutputTail(private val max: Int = 40) {
    private val lines = ArrayDeque<String>()

    @Synchronized fun add(line: String) {
        if (line.isBlank()) return
        lines.addLast(line)
        while (lines.size > max) lines.removeFirst()
    }

    @Synchronized fun text(): String = lines.joinToString("\n")
}
