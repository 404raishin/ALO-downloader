package com.alo.downloader.telegram

import android.util.Log
import com.alo.downloader.core.engine.DownloadEngine
import com.alo.downloader.core.engine.EngineJob
import com.alo.downloader.core.engine.EngineProgress
import com.alo.downloader.core.engine.EngineResult
import com.alo.downloader.core.engine.ErrorClassifier
import com.alo.downloader.core.engine.OutputScanner
import com.alo.downloader.core.engine.ProgressListener
import com.alo.downloader.core.model.DownloadError
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.picker.MediaListing
import com.alo.downloader.core.picker.MediaListings
import com.alo.downloader.core.picker.PickerRules
import com.alo.downloader.core.telegram.TelegramArchive
import com.alo.downloader.core.telegram.TelegramEmbed
import com.alo.downloader.core.telegram.TelegramEmbedParser
import com.alo.downloader.core.telegram.TelegramLink
import com.alo.downloader.core.telegram.TelegramPreviewFile
import com.alo.downloader.core.telegram.channelFiles
import com.alo.downloader.core.telegram.postFiles
import com.alo.downloader.core.util.FileNames
import com.alo.downloader.core.util.Throttle
import com.alo.downloader.core.util.TransferMeter
import com.alo.downloader.net.withProxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

/**
 * Telegram downloads. Public posts are read from Telegram's web preview without any
 * account; private channels/groups and files the preview does not expose go through
 * TDLib with the user's own login.
 */
@Singleton
class TelegramEngine @Inject constructor(
    private val http: OkHttpClient,
    private val repository: TelegramRepository,
) : DownloadEngine {
    override val type = EngineType.TELEGRAM

    override suspend fun download(job: EngineJob, listener: ProgressListener): EngineResult = withContext(Dispatchers.IO) {
        val link = TelegramLink.parse(job.url)
            ?: return@withContext failure(FailureReason.UNSUPPORTED_URL, "Not a Telegram post link")
        try {
            when (link) {
                is TelegramLink.PublicPost -> downloadPublic(link, job, listener)
                is TelegramLink.PrivatePost -> downloadWithTdlib(job, listener)
                    ?: failure(FailureReason.LOGIN_REQUIRED, "Log in to Telegram in ALO to download from private chats")
                is TelegramLink.Channel -> downloadChannel(link, job, listener)
                is TelegramLink.Invite -> downloadInvite(job, listener)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: TelegramException) {
            EngineResult.Failure(ErrorClassifier.toError("${e.code} ${e.message}", type).let {
                if (e.code == 401) it.copy(reason = FailureReason.LOGIN_REQUIRED) else it
            })
        } catch (e: Exception) {
            EngineResult.Failure(ErrorClassifier.toError(e.message ?: e.toString(), type))
        }
    }

    private suspend fun downloadPublic(link: TelegramLink.PublicPost, job: EngineJob, listener: ProgressListener): EngineResult {
        val client = http.withProxy(job.options.proxy)
        val embed = runCatching { fetchEmbed(client, link) }.getOrNull()
        if (embed != null && embed.mediaUrls.isNotEmpty()) {
            if (embed.needsApp) {
                tdlibMessages(job.url)?.let { (session, messages) ->
                    return downloadMessages(session, messages, job, listener, title = titleOf(embed, link))
                }
                Log.i(TAG, "${job.taskId}: $PARTIAL_LINE")
            }
            val items = picked(embed.postFiles(link), job.options)
            if (items.isEmpty()) return failure(FailureReason.NO_MEDIA, "None of the picked items are in this post any more")
            // On every update, because each one replaces the line shown on the task card.
            val noted = if (embed.needsApp) ProgressListener { listener.onProgress(it.copy(line = PARTIAL_LINE)) } else listener
            return fetchAll(client, items, job, noted, titleOf(embed, link))
        }
        // The preview hides documents and large videos; TDLib can still get them.
        downloadWithTdlib(job, listener)?.let { return it }
        return if (embed?.needsApp == true || embed == null) {
            failure(FailureReason.LOGIN_REQUIRED, "This media is only available through a Telegram account. Log in to Telegram in ALO.")
        } else {
            failure(FailureReason.NO_MEDIA, "No photo or video in this post")
        }
    }

    /**
     * Recent posts of a channel: through TDLib when logged in (any size, documents too),
     * otherwise from the public web preview (photos and small videos of the last ~20 posts).
     */
    private suspend fun downloadChannel(link: TelegramLink.Channel, job: EngineJob, listener: ProgressListener): EngineResult {
        val limit = job.options.maxItems.takeIf { it > 0 } ?: DEFAULT_CHANNEL_ITEMS
        repository.readySession()?.let { session ->
            val messages = session.recentMediaMessages(session.chatIdForUsername(link.username), limit)
            return downloadMessages(session, messages, job, listener, title = "${link.username} (${messages.size})")
        }
        val client = http.withProxy(job.options.proxy)
        val request = Request.Builder().url(TelegramEmbedParser.channelPreviewUrl(link.username)).header("User-Agent", USER_AGENT).build()
        val embed = client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            TelegramEmbedParser.parse(response.body?.string().orEmpty())
        }
        val recent = embed.channelFiles(link.username, limit)
        if (recent.isEmpty()) {
            return failure(FailureReason.LOGIN_REQUIRED, "The public preview of this channel shows no media. Log in to Telegram in ALO.")
        }
        val items = picked(recent, job.options)
        if (items.isEmpty()) return failure(FailureReason.NO_MEDIA, "None of the picked items are in this channel's preview any more")
        return fetchAll(client, items, job, listener, embed.channelTitle ?: link.username)
    }

    /** Invite links only work for chats the account already belongs to; ALO never joins chats. */
    private suspend fun downloadInvite(job: EngineJob, listener: ProgressListener): EngineResult {
        val session = repository.readySession()
            ?: return failure(FailureReason.LOGIN_REQUIRED, "Log in to Telegram in ALO to use invite links")
        val chatId = session.chatIdForInvite(job.url)
            ?: return failure(FailureReason.PRIVATE_CONTENT, "Join this chat in Telegram first; ALO does not join chats for you")
        val limit = job.options.maxItems.takeIf { it > 0 } ?: DEFAULT_CHANNEL_ITEMS
        return downloadMessages(session, session.recentMediaMessages(chatId, limit), job, listener, title = null)
    }

    /**
     * All files of a public post whose web preview leaves some out, or null when the preview
     * has to do: not logged in, or this account cannot read the post.
     */
    private suspend fun tdlibMessages(url: String): Pair<TdlibSession, List<dev.g000sha256.tdl.dto.Message>>? {
        val session = repository.readySession() ?: return null
        val messages = try {
            session.messagesForLink(url)
        } catch (e: TelegramException) {
            Log.w(TAG, "Telegram account cannot read the post, using its web preview", e)
            return null
        }
        return if (messages.any { session.mediaOf(it).isNotEmpty() }) session to messages else null
    }

    /** Returns null when no logged-in TDLib session is available. */
    private suspend fun downloadWithTdlib(job: EngineJob, listener: ProgressListener): EngineResult? {
        val session = repository.readySession() ?: return null
        return downloadMessages(session, session.messagesForLink(job.url), job, listener, title = null)
    }

    private suspend fun downloadMessages(
        session: TdlibSession,
        messages: List<dev.g000sha256.tdl.dto.Message>,
        job: EngineJob,
        listener: ProgressListener,
        title: String?,
    ): EngineResult {
        val all = picked(messages.flatMap { session.mediaOf(it) }, job.options)
        if (all.isEmpty()) return failure(FailureReason.NO_MEDIA, "No downloadable media in this message")
        val archive = archiveOf(job)
        val media = missing(all, archive, job.options) { it.archiveKey }
        val progress = AlbumProgress(media.size, listener)
        // A few files at once: one TDLib download rarely fills the connection, and albums
        // and channel batches are often many small files.
        val slots = Semaphore(PARALLEL_FILES)
        val files = coroutineScope {
            media.mapIndexed { i, m ->
                async {
                    slots.withPermit {
                        val cached = try {
                            session.download(m.fileId) { done, total -> progress.update(i, done, total) }
                        } catch (e: CancellationException) {
                            withContext(NonCancellable) { session.cancelDownload(m.fileId) }
                            throw e
                        }
                        progress.finish(i)
                        keepCopy(session, m.fileId, cached, FileNames.sanitize(m.fileName), job.workDir)
                            .also { archive?.record(m.archiveKey, it) }
                    }
                }
            }.awaitAll()
        }
        return finished(files, skipped = media.size < all.size, job, title ?: all.first().fileName.substringBeforeLast('.'))
    }

    private fun archiveOf(job: EngineJob): TelegramArchive? =
        job.archiveFile?.takeIf { job.options.useArchive }?.let(::TelegramArchive)

    /** The [items] still to fetch. What the user picked by hand is always fetched. */
    private fun <T> missing(items: List<T>, archive: TelegramArchive?, options: DownloadOptions, key: (T) -> String?): List<T> =
        if (archive == null || PickerRules.pickedIndices(options, type) != null) items
        else items.filterNot { item -> key(item)?.let { it in archive } == true }

    /** Not a file whose name [OutputScanner] passes over: [finished] could not find it again after a failed save. */
    private fun TelegramArchive.record(key: String?, file: File) {
        if (key != null && file.length() > 0 && !OutputScanner.isPartial(file)) add(key)
    }

    /**
     * The result of a run. Files of skipped items may still lie in the task folder, when an
     * earlier attempt was paused or could not save them; they belong to it too.
     */
    private fun finished(fetched: List<File>, skipped: Boolean, job: EngineJob, title: String?): EngineResult {
        val left = if (skipped) OutputScanner.scan(job.workDir, includeSidecars = true) else emptyList()
        val files = (fetched + left).distinct()
        return EngineResult.Success(files, title, alreadyDownloaded = files.isEmpty())
    }

    /**
     * Moves the finished file out of TDLib's cache into the task folder (copying when the two
     * folders are on different storage), then drops TDLib's copy so it is not kept twice.
     */
    private suspend fun keepCopy(session: TdlibSession, fileId: Int, cached: File, name: String, dir: File): File {
        val existing = File(dir, name)
        // Same file already copied before a pause: keep it instead of duplicating.
        if (existing.exists() && existing.length() == cached.length()) return existing
        val target = synchronized(this) { uniqueFile(dir, name).also { it.createNewFile() } }
        if (!cached.renameTo(target)) cached.copyTo(target, overwrite = true)
        runCatching { session.forgetCached(fileId) }
        return target
    }

    /** Progress of several files downloading at once, as one percent, speed and time left. */
    private class AlbumProgress(private val count: Int, private val listener: ProgressListener) {
        private val done = LongArray(count)
        private val total = LongArray(count)
        private val finished = BooleanArray(count)
        private val meter = TransferMeter()

        @Synchronized
        fun update(index: Int, doneBytes: Long, totalBytes: Long) {
            done[index] = doneBytes
            if (totalBytes > 0) total[index] = totalBytes
            report()
        }

        @Synchronized
        fun finish(index: Int) {
            finished[index] = true
            if (total[index] > 0) done[index] = total[index]
            report()
        }

        private fun report() {
            val fraction = (0 until count).sumOf { i ->
                when {
                    finished[i] -> 1.0
                    total[i] > 0 -> done[i].toDouble() / total[i]
                    else -> 0.0
                }
            }
            val allTotals = total.all { it > 0 }
            val reading = meter.update(done.sum(), if (allTotals) total.sum() else -1)
            listener.onProgress(
                EngineProgress(
                    percent = (fraction * 100 / count).toFloat(),
                    speed = reading.speed,
                    etaSeconds = reading.etaSeconds,
                    filesDone = finished.count { it },
                ),
            )
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        var file = File(dir, name)
        var n = 2
        while (file.exists()) file = File(dir, "${name.substringBeforeLast('.')} ($n).${name.substringAfterLast('.', "bin")}").also { n++ }
        return file
    }

    private suspend fun fetchAll(
        client: OkHttpClient,
        all: List<TelegramPreviewFile>,
        job: EngineJob,
        listener: ProgressListener,
        title: String?,
    ): EngineResult {
        val archive = archiveOf(job)
        val items = missing(all, archive, job.options) { it.archiveKey }
        val throttle = Throttle.of(job.options.rateLimit)
        val meter = TransferMeter()
        var finishedBytes = 0L
        val files = items.mapIndexed { i, item ->
            val url = item.url
            val ext = URI(url).path.orEmpty().substringAfterLast('.', "").takeIf { it.length in 2..4 }
                ?: if (url.contains("video") || url.contains(".mp4")) "mp4" else "jpg"
            fetchFile(client, url, File(job.workDir, "${item.name}.$ext"), throttle) { done, total ->
                val p = if (total > 0) done.toFloat() / total else 0f
                val reading = meter.update(finishedBytes + done, if (items.size == 1) total else -1)
                listener.onProgress(
                    EngineProgress(
                        percent = (i + p) * 100f / items.size,
                        speed = reading.speed,
                        etaSeconds = reading.etaSeconds,
                        filesDone = i,
                    ),
                )
            }.also {
                finishedBytes += it.length()
                archive?.record(item.archiveKey, it)
            }
        }
        return finished(files, skipped = items.size < all.size, job, title)
    }

    private fun fetchEmbed(client: OkHttpClient, link: TelegramLink.PublicPost): TelegramEmbed {
        val request = Request.Builder().url(TelegramEmbedParser.embedUrl(link)).header("User-Agent", USER_AGENT).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            return TelegramEmbedParser.parse(response.body?.string().orEmpty())
        }
    }

    /**
     * Downloads [url] to [target]. Big files come in [PARALLEL_PARTS] HTTP ranges at once,
     * because Telegram's file servers send each connection slower than a phone can take.
     * Partial files survive a pause, and a resumed task carries on from them.
     */
    private suspend fun fetchFile(client: OkHttpClient, url: String, target: File, throttle: Throttle?, onBytes: (Long, Long) -> Unit): File {
        if (target.exists() && target.length() > 0) return target
        target.parentFile?.mkdirs()
        if (!File(target.path + ".part").exists()) {
            val size = runCatching { rangeSize(client, url) }.getOrNull()
            if (size != null && size >= PARALLEL_MIN_BYTES) {
                try {
                    return fetchInParts(client, url, target, size, throttle, onBytes)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    // The server would not serve ranges after all: start over on one connection.
                    partFiles(target).forEach { it.delete() }
                }
            }
        }
        return fetchWhole(client, url, target, throttle, onBytes)
    }

    /** Size of [url] when its server answers range requests, else null. */
    private fun rangeSize(client: OkHttpClient, url: String): Long? {
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT).header("Range", "bytes=0-0").build()
        client.newCall(request).execute().use { response ->
            if (response.code != 206) return null
            return response.header("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull()
        }
    }

    private fun partFiles(target: File) = (0 until PARALLEL_PARTS).map { File("${target.path}.part$it") }

    private suspend fun fetchInParts(client: OkHttpClient, url: String, target: File, size: Long, throttle: Throttle?, onBytes: (Long, Long) -> Unit): File {
        val parts = partFiles(target)
        val chunk = (size + PARALLEL_PARTS - 1) / PARALLEL_PARTS
        val ranges = parts.indices.map { i -> i * chunk to minOf(size, (i + 1) * chunk) - 1 }
        val done = AtomicLong(parts.sumOf { it.length() })
        coroutineScope {
            parts.mapIndexed { i, part ->
                async(Dispatchers.IO) {
                    val (start, end) = ranges[i]
                    val expected = end - start + 1
                    if (part.length() > expected) part.delete()
                    if (part.length() == expected) return@async
                    val request = Request.Builder().url(url).header("User-Agent", USER_AGENT)
                        .header("Range", "bytes=${start + part.length()}-$end").build()
                    client.newCall(request).execute().use { response ->
                        if (response.code != 206) throw IOException("HTTP ${response.code} for a range")
                        val body = response.body ?: throw IOException("Empty response")
                        body.byteStream().use { input ->
                            java.io.FileOutputStream(part, true).use { output ->
                                val buffer = ByteArray(throttle?.blockSize(BUFFER_BYTES) ?: BUFFER_BYTES)
                                while (true) {
                                    coroutineContext.ensureActive()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    output.write(buffer, 0, n)
                                    onBytes(done.addAndGet(n.toLong()), size)
                                    throttle?.let { delay(it.take(n)) }
                                }
                            }
                        }
                    }
                    if (part.length() != expected) throw IOException("Range ended early")
                }
            }.awaitAll()
        }
        val joined = File(target.path + ".joining")
        java.io.FileOutputStream(joined).channel.use { out ->
            parts.forEach { part -> java.io.FileInputStream(part).channel.use { it.transferTo(0, it.size(), out) } }
        }
        if (joined.length() != size || !joined.renameTo(target)) {
            joined.delete()
            throw IOException("Cannot write ${target.name}")
        }
        parts.forEach { it.delete() }
        return target
    }

    /** One connection, resuming a `.part` file left by a paused task (HTTP Range). */
    private suspend fun fetchWhole(client: OkHttpClient, url: String, target: File, throttle: Throttle?, onBytes: (Long, Long) -> Unit): File {
        val partial = File(target.path + ".part")
        val offset = partial.length()
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT)
            .apply { if (offset > 0) header("Range", "bytes=$offset-") }
            .build()
        client.newCall(request).execute().use { response ->
            if (response.code == 416 && offset > 0) {
                // The part file already holds everything.
                if (!partial.renameTo(target)) throw IOException("Cannot write ${target.name}")
                return target
            }
            if (!response.isSuccessful) throw IOException("HTTP ${response.code} for media")
            val body = response.body ?: throw IOException("Empty response")
            val resumed = response.code == 206 && offset > 0
            val start = if (resumed) offset else 0L
            val total = body.contentLength().let { if (it > 0) it + start else -1L }
            body.byteStream().use { input ->
                java.io.FileOutputStream(partial, resumed).use { output ->
                    val buffer = ByteArray(throttle?.blockSize(BUFFER_BYTES) ?: BUFFER_BYTES)
                    var read = start
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        read += n
                        onBytes(read, total)
                        throttle?.let { delay(it.take(n)) }
                    }
                }
            }
            if (!partial.renameTo(target)) throw IOException("Cannot write ${target.name}")
            return target
        }
    }

    private fun titleOf(embed: TelegramEmbed, link: TelegramLink.PublicPost): String =
        embed.text?.lineSequence()?.firstOrNull()?.take(80) ?: "${embed.channelTitle ?: link.username} #${link.messageId}"

    private fun failure(reason: FailureReason, message: String) = EngineResult.Failure(DownloadError(reason, message, type))

    override fun cancel(taskId: String) = Unit // cancellation follows the coroutine

    /** Keeps only the items picked in the media picker (1-based), or all of them. */
    private fun <T> picked(items: List<T>, options: DownloadOptions): List<T> {
        val keep = PickerRules.pickedIndices(options, type) ?: return items
        return items.filterIndexed { i, _ -> (i + 1) in keep }
    }

    /**
     * Lists the media a download of [url] would fetch, in the same order and from the same
     * source (web preview or TDLib) the download uses, so picked numbers line up. Null when
     * the link holds nothing ALO can list.
     */
    suspend fun list(url: String, options: DownloadOptions): MediaListing? = withContext(Dispatchers.IO) {
        val link = TelegramLink.parse(url) ?: return@withContext null
        val client = http.withProxy(options.proxy)
        when (link) {
            is TelegramLink.PublicPost -> {
                val embed = runCatching { fetchEmbed(client, link) }.getOrNull()
                if (embed != null && embed.mediaUrls.isNotEmpty()) {
                    val full = if (embed.needsApp) tdlibMessages(url) else null
                    full?.let { (session, messages) -> listing(session, messages) }
                        ?: MediaListings.fromTelegramPreview(embed.files, titleOf(embed, link))
                } else {
                    listWithTdlib { it.messagesForLink(url) }
                }
            }
            is TelegramLink.PrivatePost -> listWithTdlib { it.messagesForLink(url) }
            is TelegramLink.Channel -> {
                val limit = options.maxItems.takeIf { it > 0 } ?: DEFAULT_CHANNEL_ITEMS
                if (repository.readySession() != null) {
                    listWithTdlib { it.recentMediaMessages(it.chatIdForUsername(link.username), limit) }
                } else {
                    val request = Request.Builder().url(TelegramEmbedParser.channelPreviewUrl(link.username)).header("User-Agent", USER_AGENT).build()
                    val embed = client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) return@withContext null
                        TelegramEmbedParser.parse(response.body?.string().orEmpty())
                    }
                    MediaListings.fromTelegramPreview(embed.files.takeLast(limit), embed.channelTitle ?: link.username)
                }
            }
            is TelegramLink.Invite -> {
                val limit = options.maxItems.takeIf { it > 0 } ?: DEFAULT_CHANNEL_ITEMS
                listWithTdlib { s -> s.chatIdForInvite(url)?.let { s.recentMediaMessages(it, limit) }.orEmpty() }
            }
        }
    }

    private suspend fun listWithTdlib(messages: suspend (TdlibSession) -> List<dev.g000sha256.tdl.dto.Message>): MediaListing? {
        val session = repository.readySession() ?: return null
        return listing(session, messages(session))
    }

    private fun listing(session: TdlibSession, messages: List<dev.g000sha256.tdl.dto.Message>): MediaListing? {
        val media = messages.flatMap { session.mediaOf(it) }
        if (media.isEmpty()) return null
        return MediaListings.fromTelegramFiles(media.map { MediaListings.NamedFile(it.fileName, it.size) }, null)
    }

    private companion object {
        const val TAG = "TelegramEngine"

        /** Progress line of a download that can only get part of a post. */
        const val PARTIAL_LINE = "[ALO] Some files of this post need a Telegram login, downloading the others"
        const val DEFAULT_CHANNEL_ITEMS = 30
        const val PARALLEL_FILES = 3
        const val PARALLEL_PARTS = 4
        const val PARALLEL_MIN_BYTES = 4L * 1024 * 1024
        const val BUFFER_BYTES = 64 * 1024
        const val USER_AGENT = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    }
}
