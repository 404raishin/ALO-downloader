package com.alo.downloader.engine.instagram

import android.util.Log
import com.alo.downloader.core.engine.DownloadEngine
import com.alo.downloader.core.engine.EngineJob
import com.alo.downloader.core.engine.EngineProgress
import com.alo.downloader.core.engine.EngineResult
import com.alo.downloader.core.engine.OutputScanner
import com.alo.downloader.core.engine.ProgressListener
import com.alo.downloader.core.instagram.InstagramFile
import com.alo.downloader.core.instagram.InstagramLinks
import com.alo.downloader.core.instagram.InstagramPageResult
import com.alo.downloader.core.instagram.InstagramPost
import com.alo.downloader.core.model.DownloadError
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.ErrorLog
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.VideoContainer
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.core.picker.PageMediaRef
import com.alo.downloader.core.picker.PickerRules
import com.alo.downloader.core.util.Throttle
import com.alo.downloader.core.util.toFileUri
import com.alo.downloader.engine.browser.BrowserProcess
import com.alo.downloader.engine.page.PageMediaEngine
import com.alo.downloader.engine.ytdlp.YtDlpEngine
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicIntegerArray
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Instagram and Threads posts, read in the browser the user logged in with. The media then comes
 * from the sites' file servers, which get no login at all. Used first for Instagram when a login is
 * saved: yt-dlp and gallery-dl send that login from what looks like a different computer.
 */
@Singleton
class InstagramEngine @Inject constructor(
    private val browser: InstagramBrowser,
    private val files: PageMediaEngine,
    private val ytDlp: YtDlpEngine,
    private val pace: InstagramPace,
) : DownloadEngine {
    override val type = EngineType.INSTAGRAM

    private class Named(val title: String, val file: InstagramFile)

    override suspend fun download(job: EngineJob, listener: ProgressListener): EngineResult {
        files.begin(job.taskId)
        val archive = job.archiveFile.takeIf { job.options.useArchive }
        val code = InstagramLinks.shortcode(job.url)
        if (code != null && archive.has(code)) return known(job)
        val picked = job.options.pageMedia
        if (picked.isNotEmpty()) {
            // Picked from a list: the addresses are known, so the site itself need not be asked.
            val named = picked.map { Named(it.title ?: "Instagram", InstagramFile(it.url, it.kind == MediaKind.VIDEO, 0, null)) }
            val result = save(named, job.options.pageTitle ?: named.first().title, job, listener)
            if (result is EngineResult.Success) return result.also { archive.remember(code) }
            val error = (result as EngineResult.Failure).error
            if (error.reason == FailureReason.CANCELED || error.reason == FailureReason.STORAGE) return result
            if (code == null) return failure(FailureReason.NOT_FOUND, "The files are no longer there. Open the link again to list them anew. (${error.message})")
            Log.i(TAG, "${job.taskId}: listed address failed, opening the post: ${error.message}")
        }
        if (!InstagramLinks.isPost(job.url)) return failure(FailureReason.NO_MEDIA, "ALO's browser could not list this page")
        if (!BrowserProcess.supported) return failure(FailureReason.ENGINE_UNAVAILABLE, "ALO's browser needs Android 9 or newer")
        listener.onProgress(EngineProgress(line = "[ALO] Opening the post in ALO's browser"))
        // Picked files got here without a turn (see DownloadExecutor).
        val ownTurn = picked.isNotEmpty()
        if (ownTurn) pace.start()
        val opened = try {
            browser.open(job.url)
        } finally {
            if (ownTurn) pace.finished()
        }
        val post = when (val page = opened) {
            is InstagramPageResult.Found -> page.post
            is InstagramPageResult.Failed -> {
                Log.w(TAG, "${job.taskId}: ${page.reason} ${page.message}")
                return failure(page.reason, page.message)
            }
        }
        if (files.isCanceled(job.taskId)) return failure(FailureReason.CANCELED, "Canceled")
        // A share link shows its code only now.
        if (archive.has(post.code)) return known(job)
        val wanted = PickerRules.pickedIndices(job.options, type)
        val result = save(post, job, wanted, listener)
        if (result is EngineResult.Success) archive.remember(post.code)
        return result
    }

    /** Downloads the post's files, or only number [wanted] of them, into the task's folder. */
    suspend fun save(post: InstagramPost, job: EngineJob, wanted: Set<Int>? = null, listener: ProgressListener): EngineResult {
        val named = post.files.mapIndexedNotNull { i, f -> Named(post.fileTitle(i), f).takeIf { wanted == null || i + 1 in wanted } }
        if (named.isEmpty()) return failure(FailureReason.NO_MEDIA, "The picked files are no longer in this post")
        return save(named, post.title, job, listener)
    }

    private suspend fun save(named: List<Named>, title: String, job: EngineJob, listener: ProgressListener): EngineResult {
        // What an earlier attempt or another engine left behind would mix with this one's files.
        OutputScanner.scan(job.workDir).forEach { it.delete() }
        clearItems(job.workDir)
        // No cookies: the file servers need none.
        val fileJob = job.copy(
            cookieFile = null,
            options = job.options.copy(filenameTemplate = "%(title).150B.%(ext)s", formatId = null, embedThumbnail = false),
        )
        val fetched = try {
            fetchAll(fileJob, named, title, listener)
        } catch (e: FileFailed) {
            // All or nothing: a post with a hole in it would look complete.
            clearItems(job.workDir)
            return EngineResult.Failure(e.error.copy(log = ErrorLog.combine(listOf(e.error))))
        }
        // Only now: files in the task folder count as a finished post, also after a restart.
        val saved = fetched.map { files.moveOut(it, job.workDir) }
        clearItems(job.workDir)
        return EngineResult.Success(saved, title)
    }

    private class FileFailed(val error: DownloadError) : Exception(error.message)

    /** A few files at a time, in the post's order. The first failure stops the others. */
    private suspend fun fetchAll(job: EngineJob, named: List<Named>, title: String, listener: ProgressListener): List<File> = coroutineScope {
        // One at a time under a speed limit, which each transfer keeps for itself.
        val slots = Semaphore(if (Throttle.of(job.options.rateLimit) == null) PARALLEL_FILES else 1)
        val ytDlpTurn = Mutex() // yt-dlp runs once per task
        val shares = AtomicIntegerArray(named.size)
        val done = AtomicInteger()
        fun report(p: EngineProgress) = listener.onProgress(
            p.copy(
                percent = (0 until named.size).sumOf { shares[it] } / named.size.toFloat(),
                filesDone = done.get(),
                title = title,
                line = p.line ?: "[ALO] File ${minOf(done.get() + 1, named.size)} of ${named.size}",
            ),
        )
        report(EngineProgress())
        named.mapIndexed { i, item ->
            async {
                slots.withPermit {
                    val dir = File(job.workDir, "$ITEM_PREFIX${i + 1}").apply { mkdirs() }
                    val own = ProgressListener { p ->
                        p.percent?.let { shares.set(i, it.toInt().coerceIn(0, 100)) }
                        report(p)
                    }
                    when (val result = fetch(job, item.file, item.title, dir, own, ytDlpTurn)) {
                        is EngineResult.Success -> {
                            shares.set(i, 100)
                            done.incrementAndGet()
                            report(EngineProgress())
                            result.files
                        }
                        is EngineResult.Failure ->
                            throw FileFailed(result.error.copy(engine = type, message = "File ${i + 1} of ${named.size}: ${result.error.message}"))
                    }
                }
            }
        }.awaitAll().flatten()
    }

    private fun clearItems(workDir: File) {
        workDir.listFiles { f -> f.name.startsWith(ITEM_PREFIX) }?.forEach { it.deleteRecursively() }
    }

    /** In the archive already; files still in the task folder are from an attempt that could not store them. */
    private fun known(job: EngineJob): EngineResult {
        val left = OutputScanner.scan(job.workDir)
        return EngineResult.Success(left, alreadyDownloaded = left.isEmpty())
    }

    private suspend fun fetch(
        job: EngineJob,
        file: InstagramFile,
        title: String,
        dir: File,
        listener: ProgressListener,
        ytDlpTurn: Mutex,
    ): EngineResult {
        val manifest = file.dashManifest
        // Only worth a merge when it beats the ready-made file.
        if (file.isVideo && manifest != null && file.dashHeight > file.height) {
            val mpd = File(dir, ".post.mpd").apply { writeText(manifest) }
            val ref = PageMediaRef(mpd.toFileUri(), MediaKind.VIDEO, title)
            val result = ytDlpTurn.withLock {
                ytDlp.download(files.ytDlpJob(job, ref, dir, listOf("--enable-file-urls")), listener)
            }
            if (result is EngineResult.Success || (result as EngineResult.Failure).error.reason == FailureReason.CANCELED) return result
            Log.i(TAG, "${job.taskId}: best quality failed, taking the ready-made file: ${result.error.message}")
            dir.listFiles()?.forEach { it.deleteRecursively() }
        }
        val ref = PageMediaRef(file.url, if (file.isVideo) MediaKind.VIDEO else MediaKind.IMAGE, title)
        // The ready-made file is an MP4 already; starting yt-dlp for it only costs time.
        if (!file.isVideo || !job.options.needsYtDlp()) {
            val result = files.fetch(job, ref, dir, listener, 0)
            if (!file.isVideo || result is EngineResult.Success || files.isCanceled(job.taskId)) return result
            dir.listFiles()?.forEach { it.deleteRecursively() }
        }
        return ytDlpTurn.withLock { files.downloadOne(job, ref, dir, listener, 0) }
    }

    private fun DownloadOptions.needsYtDlp(): Boolean =
        audioOnly || container == VideoContainer.MKV || container == VideoContainer.WEBM || customArgs.isNotEmpty()

    override fun cancel(taskId: String) = files.cancel(taskId)

    private fun failure(reason: FailureReason, message: String) = EngineResult.Failure(DownloadError(reason, message, type, message))

    /** The line yt-dlp writes for a reel, so both engines share one archive. */
    private fun archiveLine(code: String) = "instagram $code"

    private fun File?.has(code: String): Boolean =
        this != null && isFile && useLines { lines -> lines.any { it == archiveLine(code) } }

    private fun File?.remember(code: String?) {
        if (this != null && !code.isNullOrEmpty() && !has(code)) appendText("${archiveLine(code)}\n")
    }

    private companion object {
        const val TAG = "InstagramEngine"
        const val ITEM_PREFIX = ".ig-"

        /** From the file servers, without the login; a phone app loads a post's pictures the same way. */
        const val PARALLEL_FILES = 4
    }
}
