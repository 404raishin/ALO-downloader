package com.alo.downloader.engine.gallerydl

import com.alo.downloader.core.engine.DownloadEngine
import com.alo.downloader.core.engine.EngineJob
import com.alo.downloader.core.engine.EngineProgress
import com.alo.downloader.core.engine.EngineResult
import com.alo.downloader.core.engine.ErrorClassifier
import com.alo.downloader.core.engine.GalleryDlArgs
import com.alo.downloader.core.engine.GalleryDlGeneric
import com.alo.downloader.core.engine.GalleryDlOutput
import com.alo.downloader.core.engine.OutputScanner
import com.alo.downloader.core.router.ProfileLinks
import com.alo.downloader.core.engine.ProgressListener
import com.alo.downloader.core.model.DownloadError
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.engine.ytdlp.OutputTail
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * gallery-dl running inside Chaquopy. Good at image galleries, carousels, profiles and
 * sites yt-dlp does not cover. Runs are serialised by the Python bridge.
 */
@Singleton
class GalleryDlEngine @Inject constructor(private val runtime: GalleryDlRuntime) : DownloadEngine {
    override val type = EngineType.GALLERY_DL

    /** A download from its start (it may wait for another run first) to its end. */
    private class Call {
        @Volatile var canceled = false
        /** Python thread to interrupt, once gallery-dl runs. */
        @Volatile var thread: Long? = null
    }

    private val calls = ConcurrentHashMap<String, Call>()

    override suspend fun isAvailable(): Boolean = runtime.bridge() != null

    override suspend fun download(job: EngineJob, listener: ProgressListener): EngineResult {
        val call = Call()
        calls[job.taskId] = call
        try {
            return download(job, call, listener)
        } finally {
            calls.remove(job.taskId, call)
        }
    }

    private suspend fun download(job: EngineJob, call: Call, listener: ProgressListener): EngineResult {
        val first = runOnce(job, call, job.url, emptyList(), listener)
        val failure = first as? EngineResult.Failure ?: return first
        if (!GalleryDlGeneric.shouldTry(job.url, job.platform, failure.error.reason)) return first
        // No gallery-dl extractor for this website: read the page with gallery-dl's generic
        // extractor, which takes the pictures and media files the page's HTML references.
        Log.i(TAG, "${job.taskId}: unsupported website, trying gallery-dl's generic extractor")
        listener.onProgress(EngineProgress(line = GENERIC_LINE))
        val generic = runOnce(job, call, GalleryDlGeneric.url(job.url), GalleryDlGeneric.extraArgs(job.options), listener)
        return when (generic) {
            is EngineResult.Success -> generic
            // Keep "unsupported" when the page held nothing either: the next layer (the browser
            // scan) is offered for that. The generic run's output goes into the log.
            is EngineResult.Failure -> if (generic.error.reason == FailureReason.CANCELED) {
                generic
            } else {
                EngineResult.Failure(
                    failure.error.copy(
                        reason = if (generic.error.reason == FailureReason.NO_MEDIA) FailureReason.NO_MEDIA else failure.error.reason,
                        log = (failure.error.log + "\n" + GENERIC_LINE + "\n" + generic.error.log).trim(),
                    ),
                )
            }
        }
    }

    private suspend fun runOnce(
        job: EngineJob,
        call: Call,
        url: String,
        extraArgs: List<String>,
        listener: ProgressListener,
    ): EngineResult = coroutineScope {
        val bridge = runtime.bridge() ?: return@coroutineScope EngineResult.Failure(
            DownloadError(FailureReason.ENGINE_UNAVAILABLE, runtime.initError ?: "gallery-dl is not available", type),
        )
        job.workDir.mkdirs()
        val args = GalleryDlArgs.build(url, job.options, job.workDir, job.cookieFile, job.archiveFile, extraArgs)
        val log = OutputTail()
        val done = AtomicInteger(0)
        val skipped = AtomicInteger(0)
        listener.onProgress(EngineProgress(line = "gallery-dl"))

        val callback = object : GalleryDlCallback {
            override fun onThread(id: Long) {
                call.thread = id
            }

            override fun isCanceled(): Boolean = call.canceled

            override fun onLine(stream: String, line: String) {
                when (val parsed = GalleryDlOutput.parse(stream, line)) {
                    is GalleryDlOutput.Line.Downloaded -> {
                        val n = done.incrementAndGet()
                        listener.onProgress(EngineProgress(filesDone = n, title = parsed.path.substringAfterLast('/').substringBeforeLast('.'), line = line))
                    }
                    is GalleryDlOutput.Line.Skipped -> skipped.incrementAndGet()
                    is GalleryDlOutput.Line.Log -> log.add(parsed.text)
                }
            }
        }

        // Set once Python has returned, so finishing normally does not send a cancel.
        val finished = AtomicBoolean(false)
        // The Python call blocks this thread; a sibling coroutine turns coroutine
        // cancellation into a KeyboardInterrupt inside gallery-dl.
        val watcher = launch(Dispatchers.Default) {
            try {
                awaitCancellation()
            } finally {
                if (!finished.get()) cancel(call)
            }
        }
        val code = try {
            runInterruptible(Dispatchers.IO) {
                bridge.callAttr("run", args.toTypedArray(), callback, runtime.wheelDir.absolutePath).toInt()
            }
        } finally {
            finished.set(true)
            call.thread = null
            watcher.cancel()
        }

        if (call.canceled) {
            return@coroutineScope EngineResult.Failure(DownloadError(FailureReason.CANCELED, "Canceled", type))
        }
        val files = OutputScanner.scan(job.workDir)
        val limit = ProfileLinks.part(url, job.options)?.count()
        val more = limit != null && done.get() + skipped.get() >= limit
        when {
            files.isNotEmpty() -> EngineResult.Success(files, title = titleFor(files.size, files.first().nameWithoutExtension), mayHaveMore = more)
            code == 0 && skipped.get() > 0 -> EngineResult.Success(emptyList(), alreadyDownloaded = true, mayHaveMore = more)
            else -> {
                val text = log.text().ifBlank { "gallery-dl exited with code $code" }
                val error = ErrorClassifier.toError(text, type, job.cookieFile != null)
                EngineResult.Failure(
                    when {
                        error.reason != FailureReason.UNKNOWN -> error
                        (code and 64) != 0 -> error.copy(reason = FailureReason.UNSUPPORTED_URL)
                        (code and 16) != 0 -> error.copy(reason = if (job.cookieFile != null) FailureReason.COOKIE_EXPIRED else FailureReason.LOGIN_REQUIRED)
                        (code and 8) != 0 -> error.copy(reason = FailureReason.NOT_FOUND)
                        else -> error.copy(reason = FailureReason.NO_MEDIA)
                    },
                )
            }
        }
    }

    override fun cancel(taskId: String) {
        calls[taskId]?.let { cancel(it) }
    }

    private fun cancel(call: Call) {
        // Before reading the thread: Python reports its thread first and then asks isCanceled.
        call.canceled = true
        call.thread?.let { runCatching { runtime.bridge()?.callAttr("cancel", it) } }
    }

    private fun titleFor(count: Int, first: String): String = if (count == 1) first else "$first (+${count - 1})"

    companion object {
        private const val TAG = "GalleryDlEngine"

        /** Progress line (and log line) for the generic-extractor attempt. */
        const val GENERIC_LINE = "[ALO] gallery-dl has no extractor for this site, reading the page with its generic extractor"
    }
}
