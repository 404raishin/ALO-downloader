package com.alo.downloader.engine.instagram

import android.net.Uri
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
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.ErrorLog
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.core.picker.PageMediaRef
import com.alo.downloader.engine.page.PageMediaEngine
import com.alo.downloader.engine.ytdlp.YtDlpEngine
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Instagram posts and reels, read in the browser the user logged in with. The media then comes
 * from Instagram's file servers, which get no login at all. Used first when a login is saved:
 * yt-dlp and gallery-dl send that login from what looks like a different computer.
 */
@Singleton
class InstagramEngine @Inject constructor(
    private val browser: InstagramBrowser,
    private val files: PageMediaEngine,
    private val ytDlp: YtDlpEngine,
) : DownloadEngine {
    override val type = EngineType.INSTAGRAM

    override suspend fun download(job: EngineJob, listener: ProgressListener): EngineResult {
        files.begin(job.taskId)
        val archive = job.archiveFile.takeIf { job.options.useArchive }
        InstagramLinks.shortcode(job.url)?.let { code ->
            if (archive.has(code)) return known(job)
        }
        listener.onProgress(EngineProgress(line = "[ALO] Opening the post in ALO's browser"))
        val post = when (val page = browser.open(job.url)) {
            is InstagramPageResult.Found -> page.post
            is InstagramPageResult.Failed -> {
                Log.w(TAG, "${job.taskId}: ${page.reason} ${page.message}")
                return failure(page.reason, page.message)
            }
        }
        if (files.isCanceled(job.taskId)) return failure(FailureReason.CANCELED, "Canceled")
        // A share link shows its code only now.
        if (archive.has(post.code)) return known(job)
        val result = save(post, job, listener)
        if (result is EngineResult.Success && archive != null && post.code.isNotEmpty()) archive.appendText("${archiveLine(post.code)}\n")
        return result
    }

    /** Downloads the post's files into the task's folder. */
    suspend fun save(post: InstagramPost, job: EngineJob, listener: ProgressListener): EngineResult {
        // What an earlier attempt or another engine left behind would mix with this one's files.
        OutputScanner.scan(job.workDir).forEach { it.delete() }
        clearItems(job.workDir)
        // No cookies: the file servers need none.
        val fileJob = job.copy(
            cookieFile = null,
            options = job.options.copy(filenameTemplate = "%(title).150B.%(ext)s", formatId = null, embedThumbnail = false),
        )
        val fetched = mutableListOf<File>()
        for ((i, file) in post.files.withIndex()) {
            listener.onProgress(
                EngineProgress(
                    percent = i * 100f / post.files.size,
                    filesDone = fetched.size,
                    title = post.title,
                    line = "[ALO] Instagram file ${i + 1} of ${post.files.size}",
                ),
            )
            val dir = File(job.workDir, "$ITEM_PREFIX${i + 1}").apply { mkdirs() }
            val result = fetch(fileJob, file, post.fileTitle(i), dir, listener, fetched.size)
            when (result) {
                is EngineResult.Success -> fetched += result.files
                is EngineResult.Failure -> {
                    // All or nothing: a post with a hole in it would look complete.
                    clearItems(job.workDir)
                    val error = result.error.copy(engine = type, message = "File ${i + 1} of ${post.files.size}: ${result.error.message}")
                    return EngineResult.Failure(error.copy(log = ErrorLog.combine(listOf(error))))
                }
            }
        }
        // Only now: files in the task folder count as a finished post, also after a restart.
        val saved = fetched.map { files.moveOut(it, job.workDir) }
        clearItems(job.workDir)
        return EngineResult.Success(saved, post.title)
    }

    private fun clearItems(workDir: File) {
        workDir.listFiles { f -> f.name.startsWith(ITEM_PREFIX) }?.forEach { it.deleteRecursively() }
    }

    /** In the archive already; files still in the task folder are from an attempt that could not store them. */
    private fun known(job: EngineJob): EngineResult {
        val left = OutputScanner.scan(job.workDir)
        return EngineResult.Success(left, alreadyDownloaded = left.isEmpty())
    }

    private suspend fun fetch(job: EngineJob, file: InstagramFile, title: String, dir: File, listener: ProgressListener, done: Int): EngineResult {
        val manifest = file.dashManifest
        // Only worth a merge when it beats the ready-made file.
        if (file.isVideo && manifest != null && file.dashHeight > file.height) {
            val mpd = File(dir, ".post.mpd").apply { writeText(manifest) }
            val ref = PageMediaRef(Uri.fromFile(mpd).toString(), MediaKind.VIDEO, title)
            val result = ytDlp.download(files.ytDlpJob(job, ref, dir, listOf("--enable-file-urls"))) { p ->
                listener.onProgress(p.copy(filesDone = done, title = title))
            }
            if (result is EngineResult.Success || (result as EngineResult.Failure).error.reason == FailureReason.CANCELED) return result
            Log.i(TAG, "${job.taskId}: best quality failed, taking the ready-made file: ${result.error.message}")
            dir.listFiles()?.forEach { it.deleteRecursively() }
        }
        val kind = if (file.isVideo) MediaKind.VIDEO else MediaKind.IMAGE
        return files.downloadOne(job, PageMediaRef(file.url, kind, title), dir, listener, done)
    }

    override fun cancel(taskId: String) = files.cancel(taskId)

    private fun failure(reason: FailureReason, message: String) = EngineResult.Failure(DownloadError(reason, message, type, message))

    /** The line yt-dlp writes for a reel, so both engines share one archive. */
    private fun archiveLine(code: String) = "instagram $code"

    private fun File?.has(code: String): Boolean =
        this != null && isFile && useLines { lines -> lines.any { it == archiveLine(code) } }

    private companion object {
        const val TAG = "InstagramEngine"
        const val ITEM_PREFIX = ".ig-"
    }
}
