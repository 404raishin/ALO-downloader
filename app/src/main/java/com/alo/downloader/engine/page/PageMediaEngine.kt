package com.alo.downloader.engine.page

import android.content.Context
import android.util.Log
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.WebSettings
import com.alo.downloader.core.engine.DownloadEngine
import com.alo.downloader.core.engine.EngineJob
import com.alo.downloader.core.engine.EngineProgress
import com.alo.downloader.core.engine.EngineResult
import com.alo.downloader.core.engine.ErrorClassifier
import com.alo.downloader.core.engine.PlayCapture
import com.alo.downloader.core.engine.ProgressListener
import com.alo.downloader.core.model.DownloadError
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.ErrorLog
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.picker.MediaKind
import com.alo.downloader.core.picker.PageMedia
import com.alo.downloader.core.picker.PageMediaRef
import com.alo.downloader.core.util.FileNames
import com.alo.downloader.engine.ytdlp.YtDlpEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Downloads the files the user picked from a page scan ([EngineType.BROWSER]). Videos and audio
 * (including HLS/DASH lists) go through yt-dlp, which handles streams, merging and resuming;
 * pictures are fetched directly. Every request carries the page as Referer, the browser's user
 * agent and the ALO browser's cookies for that address, as the page itself would.
 */
@Singleton
class PageMediaEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val ytDlp: YtDlpEngine,
    private val http: OkHttpClient,
) : DownloadEngine {
    override val type = EngineType.BROWSER

    private val canceled = ConcurrentHashMap.newKeySet<String>()
    private val calls = ConcurrentHashMap<String, Call>()

    override suspend fun download(job: EngineJob, listener: ProgressListener): EngineResult {
        val refs = job.options.pageMedia
        if (refs.isEmpty()) {
            return EngineResult.Failure(DownloadError(FailureReason.NO_MEDIA, "Nothing was picked from the page", type))
        }
        begin(job.taskId)
        job.workDir.mkdirs()
        // A batch from a page goes into its own folder (the one chosen in the picker, or
        // <domain>/<title date>), which the save step keeps below the download folder (see
        // OutputStorage.publish). With page-scan folders off, the files stay at the top.
        val folder = PageMedia.folderFor(job.url, job.options.pageTitle, job.options.pageFolder, System.currentTimeMillis())
        val batchDir = folder?.let { File(job.workDir, it) } ?: job.workDir
        val files = mutableListOf<File>()
        val errors = mutableListOf<DownloadError>()
        for ((i, ref) in refs.withIndex()) {
            if (job.taskId in canceled) return canceledResult()
            val name = ref.title ?: PageMedia.fileName(ref.url) ?: "file-${i + 1}"
            listener.onProgress(
                EngineProgress(
                    percent = i * 100f / refs.size,
                    filesDone = files.size,
                    title = name,
                    line = "[ALO] Page file ${i + 1} of ${refs.size}: $name",
                ),
            )
            // Each file gets its own hidden folder, so one item's leftovers never count as another's.
            val itemDir = File(job.workDir, ".page-${i + 1}").apply { deleteRecursively(); mkdirs() }
            val result = try {
                downloadOne(job, ref, itemDir, listener, files.size)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "${job.taskId}: item ${i + 1} failed", e)
                EngineResult.Failure(DownloadError(FailureReason.UNKNOWN, e.message ?: e.toString(), type))
            }
            when (result) {
                is EngineResult.Success -> result.files.forEach { files += moveOut(it, batchDir) }
                is EngineResult.Failure -> {
                    if (result.error.reason == FailureReason.CANCELED || job.taskId in canceled) return canceledResult()
                    Log.w(TAG, "${job.taskId}: item ${i + 1} of ${refs.size} failed: ${result.error.reason}")
                    errors += result.error
                }
            }
            itemDir.deleteRecursively()
        }
        if (files.isEmpty()) {
            val error = DownloadError.mostRelevant(errors) ?: DownloadError(FailureReason.NO_MEDIA, "Nothing could be downloaded", type)
            return EngineResult.Failure(error.copy(engine = type, log = ErrorLog.combine(errors)))
        }
        if (errors.isNotEmpty()) Log.w(TAG, "${job.taskId}: ${errors.size} of ${refs.size} picked file(s) failed")
        val first = files.first().nameWithoutExtension
        return EngineResult.Success(files, title = if (files.size == 1) first else "$first (+${files.size - 1})")
    }

    /** Forgets an earlier cancel of this task; call before the first [downloadOne]. */
    fun begin(taskId: String) {
        canceled.remove(taskId)
    }

    fun isCanceled(taskId: String): Boolean = taskId in canceled

    /** Downloads one file into [dir]; also used by the Instagram engine. */
    suspend fun downloadOne(job: EngineJob, ref: PageMediaRef, dir: File, listener: ProgressListener, done: Int): EngineResult {
        val streamable = ref.kind == MediaKind.VIDEO || ref.kind == MediaKind.AUDIO
        if (!streamable) return fetch(job, ref, dir, listener, done)
        val viaYtDlp = ytDlp.download(ytDlpJob(job, ref, dir)) { p -> listener.onProgress(p.copy(filesDone = done)) }
        val failure = viaYtDlp as? EngineResult.Failure ?: return viaYtDlp
        // A plain video file yt-dlp could not take: fetch it as it is.
        if (failure.error.reason == FailureReason.CANCELED || PlayCapture.isManifestUrl(ref.url)) return viaYtDlp
        dir.listFiles()?.forEach { it.deleteRecursively() }
        return when (val direct = fetch(job, ref, dir, listener, done)) {
            is EngineResult.Success -> direct
            is EngineResult.Failure -> EngineResult.Failure(
                failure.error.copy(log = (failure.error.log + "\n" + direct.error.message).trim()),
            )
        }
    }

    /** yt-dlp on the media address itself, with the page's headers and the browser's cookies. */
    fun ytDlpJob(job: EngineJob, ref: PageMediaRef, dir: File, extraArgs: List<String> = emptyList()): EngineJob {
        val o = job.options
        val own = (o.customArgsEngine ?: EngineType.YT_DLP) == EngineType.YT_DLP
        val extra = PlayCapture.headerArgs(job.url) +
            (cookieHeader(ref.url)?.let { listOf("--add-headers", "Cookie:$it") } ?: emptyList()) +
            // yt-dlp names a file after its address, unless the item has a name of its own.
            (if (PlayCapture.isManifestUrl(ref.url) || ref.title != PageMedia.fileName(ref.url)) PlayCapture.titleArgs(ref.title) else emptyList()) +
            extraArgs
        return job.copy(
            url = ref.url,
            workDir = dir,
            archiveFile = null,
            options = o.copy(
                pageMedia = emptyList(),
                // Keeps "play to find qualities" and archive keys out: this is one picked file.
                itemsEngine = EngineType.BROWSER,
                playlistItems = null,
                downloadPlaylist = false,
                useArchive = false,
                customArgs = (if (own) o.customArgs else emptyList()) + extra,
                customArgsEngine = EngineType.YT_DLP,
                customReplacesDefaults = own && o.customReplacesDefaults,
            ),
        )
    }

    /** Fetches [ref] as a plain file. */
    private suspend fun fetch(job: EngineJob, ref: PageMediaRef, dir: File, listener: ProgressListener, done: Int): EngineResult {
        val builder = Request.Builder()
            .url(ref.url)
            .header("User-Agent", userAgent())
            .header("Referer", job.url)
            .header("Accept", "image/avif,image/webp,image/*,video/*,*/*;q=0.8")
        cookieHeader(ref.url)?.let { builder.header("Cookie", it) }
        val call = client(job.options.proxy).newCall(builder.build())
        calls[job.taskId] = call
        return try {
            runInterruptible(Dispatchers.IO) {
                call.execute().use { response ->
                    if (!response.isSuccessful) {
                        val text = "HTTP Error ${response.code}: ${response.message} (${hostOf(ref.url)})"
                        return@runInterruptible EngineResult.Failure(
                            DownloadError(ErrorClassifier.classify(text).takeIf { it != FailureReason.UNKNOWN } ?: FailureReason.NETWORK, text, type, text),
                        )
                    }
                    val body = response.body ?: return@runInterruptible EngineResult.Failure(
                        DownloadError(FailureReason.NO_MEDIA, "The server sent no file", type),
                    )
                    val mime = body.contentType()?.let { "${it.type}/${it.subtype}" }?.lowercase()
                    if (mime != null && (mime.startsWith("text/") || mime.contains("html"))) {
                        val text = "The address gave a web page ($mime), not a picture or video"
                        return@runInterruptible EngineResult.Failure(DownloadError(FailureReason.NO_MEDIA, text, type, text))
                    }
                    val file = File(dir, fileName(ref, mime))
                    val total = body.contentLength()
                    var written = 0L
                    var lastReport = 0L
                    body.byteStream().use { input ->
                        file.outputStream().use { out ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val n = input.read(buffer)
                                if (n < 0) break
                                out.write(buffer, 0, n)
                                written += n
                                val now = System.currentTimeMillis()
                                if (total > 0 && now - lastReport > 500) {
                                    lastReport = now
                                    listener.onProgress(EngineProgress(percent = written * 100f / total, filesDone = done, title = file.nameWithoutExtension))
                                }
                            }
                        }
                    }
                    if (written == 0L) {
                        file.delete()
                        EngineResult.Failure(DownloadError(FailureReason.NO_MEDIA, "The file was empty", type))
                    } else {
                        EngineResult.Success(listOf(file), file.nameWithoutExtension)
                    }
                }
            }
        } catch (e: CancellationException) {
            call.cancel()
            throw e
        } catch (e: IOException) {
            if (job.taskId in canceled) return canceledResult()
            val text = e.message ?: e.toString()
            EngineResult.Failure(DownloadError(FailureReason.NETWORK, text, type, text))
        } finally {
            calls.remove(job.taskId, call)
        }
    }

    override fun cancel(taskId: String) {
        canceled += taskId
        calls[taskId]?.cancel()
        ytDlp.cancel(taskId)
    }

    private fun canceledResult() = EngineResult.Failure(DownloadError(FailureReason.CANCELED, "Canceled", type))

    /** Moves a finished file out of its item folder into the task folder, under a free name. */
    fun moveOut(file: File, dir: File): File {
        dir.mkdirs()
        var target = File(dir, file.name)
        var n = 2
        while (target.exists()) {
            target = File(dir, "${file.nameWithoutExtension}-$n" + file.extension.takeIf { it.isNotEmpty() }?.let { ".$it" }.orEmpty())
            n++
        }
        if (!file.renameTo(target)) {
            file.copyTo(target)
            file.delete()
        }
        return target
    }

    private fun fileName(ref: PageMediaRef, mime: String?): String {
        val base = FileNames.sanitize(ref.title ?: PageMedia.fileName(ref.url) ?: "page-file", 150)
        val ext = FileNames.extension(base)
        val fromMime = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        val known = MediaKind.fromExtension(ext)
        return when {
            known != null && known != MediaKind.OTHER -> base
            fromMime != null -> "$base.$fromMime"
            else -> base
        }
    }

    private fun cookieHeader(url: String): String? =
        runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()?.takeIf { it.isNotBlank() }

    /** The ALO browser's user agent, without the "wv" marker (as `LoginWebView.configure` does). */
    private fun userAgent(): String = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull()
        ?.replace("; wv", "")?.replace(Regex("""Version/\d+\.\d+ """), "")
        ?: "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"

    private fun client(proxy: String?): OkHttpClient {
        val uri = proxy?.takeIf { it.isNotBlank() }?.let { runCatching { URI(it.trim()) }.getOrNull() } ?: return http
        val host = uri.host ?: return http
        val type = if (uri.scheme?.lowercase()?.startsWith("socks") == true) Proxy.Type.SOCKS else Proxy.Type.HTTP
        val port = if (uri.port > 0) uri.port else if (type == Proxy.Type.SOCKS) 1080 else 8080
        return http.newBuilder().proxy(Proxy(type, InetSocketAddress.createUnresolved(host, port))).build()
    }

    private fun hostOf(url: String): String = runCatching { URI(url).host }.getOrNull().orEmpty()

    private companion object {
        const val TAG = "PageMediaEngine"
    }
}
