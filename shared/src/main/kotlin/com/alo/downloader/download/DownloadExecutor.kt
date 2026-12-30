package com.alo.downloader.download

import com.alo.downloader.core.telegram.TelegramArchive
import androidx.core.net.toUri
import com.alo.downloader.core.instagram.InstagramLinks
import com.alo.downloader.data.cookie.CookieRepository
import com.alo.downloader.core.model.DownloadError
import com.alo.downloader.R
import android.content.Context
import android.net.ConnectivityManager
import android.util.Log
import com.alo.downloader.core.engine.DownloadEngine
import com.alo.downloader.core.engine.EngineJob
import com.alo.downloader.core.engine.EngineProgress
import com.alo.downloader.core.engine.EngineResult
import com.alo.downloader.core.engine.ErrorClassifier
import com.alo.downloader.core.engine.FallbackRunner
import com.alo.downloader.core.engine.ProgressListener
import com.alo.downloader.core.model.ErrorLog
import com.alo.downloader.core.model.DownloadOptionsCodec
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.picker.PageMedia
import com.alo.downloader.core.picker.PickerRules
import com.alo.downloader.core.router.EngineRouter
import com.alo.downloader.core.queue.QueueEntry
import com.alo.downloader.core.queue.QueuePlanner
import com.alo.downloader.data.db.DownloadTaskEntity
import com.alo.downloader.data.db.DownloadedFileEntity
import com.alo.downloader.data.db.FileDao
import com.alo.downloader.data.db.TaskDao
import com.alo.downloader.data.settings.AppSettings
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.engine.EngineRegistry
import com.alo.downloader.engine.instagram.InstagramPace
import com.alo.downloader.update.EngineUpdater
import com.alo.downloader.core.update.SelfUpdatePolicy
import com.alo.downloader.core.engine.EngineStage
import com.alo.downloader.net.ShareLinkResolver
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Runs the unified download queue: picks tasks with [QueuePlanner], runs each through the
 * engines chosen by [EngineRegistry] (falling back to the next engine on failure) and moves
 * the results into public storage.
 */
@Singleton
class DownloadExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val taskDao: TaskDao,
    private val fileDao: FileDao,
    private val settingsRepository: SettingsRepository,
    private val storage: OutputStorage,
    private val notifier: DownloadNotifier,
    private val engines: EngineRegistry,
    private val credentials: TaskCredentials,
    private val liveStatus: LiveStatus,
    private val updater: EngineUpdater,
    private val cookies: CookieRepository,
    private val instagramPace: InstagramPace,
    private val shareLinks: ShareLinkResolver,
) {

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val activeEngines = ConcurrentHashMap<String, DownloadEngine>()
    private val state = Mutex()
    private var running = false
    private var pendingWake = false

    /** Called by [DownloadManager]; returns false when no queue loop is running. */
    suspend fun offer(): Boolean = state.withLock {
        if (running) {
            pendingWake = true
            wake.trySend(Unit)
        }
        running
    }

    /**
     * Stops the attempt for [taskId]; its status must already be updated by the caller.
     * With [await] it waits (bounded) until the engine has really let go of its files.
     */
    suspend fun stop(taskId: String, await: Boolean = false) {
        activeEngines[taskId]?.cancel(taskId)
        val job = jobs[taskId] ?: return
        job.cancel()
        if (await) withTimeoutOrNull(STOP_TIMEOUT_MS) { job.join() }
    }

    /**
     * Runs until the queue is drained; true when it stopped with tasks still waiting for a
     * network. Returns immediately if another loop is active.
     */
    suspend fun runQueue(onActiveCountChanged: suspend (Int) -> Unit = {}): Boolean {
        val acquired = state.withLock { if (running) false else { running = true; pendingWake = false; true } }
        if (!acquired) return false
        var leftWaiting = false
        try {
            coroutineScope {
                var lastCount = -1
                while (isActive) {
                    state.withLock { pendingWake = false }
                    val settings = settingsRepository.current()
                    val tasks = taskDao.withStatus(
                        listOf(DownloadStatus.QUEUED, DownloadStatus.SCHEDULED, DownloadStatus.PREPARING, DownloadStatus.RUNNING),
                    )
                    // A task that was paused or has just ended still holds its place until it has let go.
                    val ending = jobs.keys.filter { id -> tasks.none { it.id == id } }.mapNotNull { taskDao.get(it) }
                    val entries = (tasks + ending).map { it.toQueueEntry() }
                    val plan = QueuePlanner.plan(entries, settings.maxConcurrent, System.currentTimeMillis(), networkAllowed(settings))
                    plan.dueScheduled.forEach { taskDao.startDue(it) }
                    for (id in plan.toStart) {
                        // Register before starting so a task that ends instantly cannot leave a stale entry.
                        val job = launch(start = CoroutineStart.LAZY) { runTask(id) }
                        jobs[id] = job
                        job.invokeOnCompletion {
                            jobs.remove(id, job)
                            wake.trySend(Unit)
                        }
                        job.start()
                    }
                    if (jobs.size != lastCount) {
                        lastCount = jobs.size
                        onActiveCountChanged(jobs.size)
                    }
                    val hasWaiting = entries.any { it.status == DownloadStatus.QUEUED } || plan.dueScheduled.isNotEmpty()
                    if (jobs.isEmpty() && (!hasWaiting || !networkAllowed(settings))) {
                        val exit = state.withLock {
                            if (pendingWake) false else { running = false; true }
                        }
                        if (exit) {
                            leftWaiting = hasWaiting
                            break
                        }
                        continue
                    }
                    withTimeoutOrNull(POLL_MS) { wake.receive() }
                }
            }
        } finally {
            withContext(NonCancellable) { state.withLock { running = false } }
        }
        return leftWaiting
    }

    private fun DownloadTaskEntity.toQueueEntry(): QueueEntry {
        val effective = when {
            jobs.containsKey(id) -> DownloadStatus.RUNNING
            status.isActive -> DownloadStatus.QUEUED // left over from a killed process
            else -> status
        }
        return QueueEntry(
            id = id,
            status = effective,
            createdAt = createdAt,
            priority = priority,
            scheduledAt = scheduledAt,
            exclusiveGroup = when {
                Platform.fromId(platform) in EngineRouter.instagramFamily -> Platform.INSTAGRAM.id // one at a time, see InstagramPace
                else -> plannedEngine?.takeIf { it == EngineType.GALLERY_DL.id }
            },
        )
    }

    private fun networkAllowed(settings: AppSettings): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        @Suppress("DEPRECATION")
        val connected = cm.activeNetworkInfo?.isConnected ?: false
        if (!connected) return false
        return !settings.wifiOnly || !cm.isActiveNetworkMetered
    }

    private suspend fun runTask(id: String) = coroutineScope {
        val task = taskDao.get(id) ?: return@coroutineScope
        // Paused, held or canceled since the queue was read.
        if (task.status != DownloadStatus.QUEUED && !task.status.isActive) return@coroutineScope
        val settings = settingsRepository.current()
        val platform = Platform.fromId(task.platform)
        val options = DownloadOptionsCodec.decode(task.optionsJson)
        val workDir = storage.workDir(id).apply { mkdirs() }
        // Items picked in the media picker only make sense to the engine that listed them.
        val (forced, fallback) = PickerRules.engineRouting(options, EngineType.fromId(task.forcedEngine), settings.engineFallback)
        val switches = settings.engineSwitches
        // ALO's browser follows share links itself; the other engines need the post's address.
        val url = if (platform == Platform.FACEBOOK || (platform == Platform.INSTAGRAM && !cookies.isLoggedIn(platform))) {
            shareLinks.resolve(task.url, options.proxy)
        } else {
            task.url
        }
        val plan = engines.plan(url, platform, forced, fallback, switches.routable)
        if (plan.isEmpty()) {
            // Every download method this link could use is switched off: say so instead of
            // failing with a vague "no engine".
            val wanted = EngineRouter.route(url, platform, forced, EngineType.entries.toSet(), fallback)
            val message = if (switches.allOff) context.getString(R.string.methods_all_off) else {
                context.getString(R.string.methods_needed_off, switches.turnedOff(wanted).joinToString(", ") { it.displayName })
            }
            Log.w(TAG, "$id: $message")
            val failed = task.copy(
                status = DownloadStatus.FAILED,
                errorReason = FailureReason.METHODS_OFF,
                errorMessage = message,
                errorLog = null,
                attempts = null,
                finishedAt = System.currentTimeMillis(),
            )
            taskDao.update(failed)
            notifier.showFailed(failed, FailureReason.METHODS_OFF, message)
            return@coroutineScope
        }

        var current = task.copy(
            status = DownloadStatus.PREPARING,
            startedAt = System.currentTimeMillis(),
            errorReason = null,
            errorMessage = null,
            errorLog = null,
            progress = -1f,
        )
        taskDao.update(current)
        notifier.showProgress(current)

        val progress = MutableStateFlow<EngineProgress?>(null)
        val reporter = launch {
            var last: EngineProgress? = null
            while (isActive) {
                delay(PROGRESS_MS)
                val p = progress.value ?: continue
                if (p == last) continue
                last = p
                liveStatus.set(id, LiveStatus.Entry(p.stage, p.line?.trim()?.takeIf { it.isNotEmpty() }))
                taskDao.setProgress(id, p.percent ?: -1f, p.speed, p.etaSeconds, p.filesDone, p.title)
                taskDao.get(id)?.takeIf { it.status.isActive }?.let(notifier::showProgress)
            }
        }
        val listener = ProgressListener { progress.value = it }
        var auth: TaskCredentials.Prepared? = null
        var askedInstagram = false
        var hasTurn = false

        try {
            auth = credentials.prepare(platform, File(workDir, ".meta"))
            val cookieFile = auth.cookieFile
            val tried = mutableSetOf<EngineType>()
            // Files with a known address come from the file servers; the site is not asked.
            if (platform in EngineRouter.instagramFamily && options.pageMedia.isEmpty()) {
                instagramPace.start { progress.value = EngineProgress(line = context.getString(R.string.instagram_pause_line)) }
                hasTurn = true
                askedInstagram = true
            }
            suspend fun attempt() = FallbackRunner.run(
                engines = plan,
                jobFor = { engine ->
                    EngineJob(
                        taskId = id,
                        url = url,
                        platform = platform,
                        workDir = workDir,
                        options = options,
                        cookieFile = cookieFile,
                        archiveFile = storage.archiveFile(archiveName(engine.type)),
                    )
                },
                listener = listener,
                onAttempt = { engine ->
                    tried += engine.type
                    activeEngines[id] = engine
                    current = current.copy(status = DownloadStatus.RUNNING, engine = engine.type.id)
                    taskDao.update(current)
                },
                mayFallback = { EngineRouter.shouldFallback(platform, it) },
            )
            var outcome = attempt()
            val first = outcome.result
            if (first is EngineResult.Failure && settings.autoUpdateEngines && taskDao.get(id)?.status?.isActive == true &&
                !EngineRouter.stopsAccount(platform, first.error.reason) &&
                SelfUpdatePolicy.shouldUpdate(first.error, tried, settingsRepository.current().lastEngineSelfUpdate, System.currentTimeMillis())
            ) {
                // A failure the published engine releases may already fix: update once, retry once.
                Log.i(TAG, "$id failed with ${first.error.reason}; updating the engines and retrying")
                progress.value = EngineProgress(stage = EngineStage.EXTRACTING, line = context.getString(R.string.updating_engines_line))
                if (updater.updateForRetry() && taskDao.get(id)?.status?.isActive == true) {
                    val retry = attempt()
                    outcome = retry.copy(attempts = outcome.attempts + context.getString(R.string.attempt_engines_updated) + retry.attempts)
                }
            }
            reporter.cancel()
            val result = outcome.result.let {
                // "Continue" past the end of a profile that held exactly one more round number of files.
                if (it is EngineResult.Failure && it.error.reason == FailureReason.NO_MEDIA && options.profileOffset > 0) {
                    EngineResult.Success(emptyList(), alreadyDownloaded = true)
                } else {
                    it
                }
            }
            if (result is EngineResult.Success) {
                // A post known by its link was not even opened.
                if (result.alreadyDownloaded && outcome.successfulEngine?.type == EngineType.INSTAGRAM &&
                    InstagramLinks.shortcode(url) != null
                ) {
                    askedInstagram = false
                }
                finishSuccess(current, result, platform, settings, workDir, outcome.attempts)
                return@coroutineScope
            }
            val latest = taskDao.get(id)
            if (latest == null || !latest.status.isActive) return@coroutineScope // paused / canceled by the user
            val error = (result as EngineResult.Failure).error.withLoginNote(platform, cookieFile != null)
            Log.w(TAG, "$id failed: ${outcome.attempts} $error")
            val failed = latest.copy(
                status = DownloadStatus.FAILED,
                errorReason = error.reason,
                errorMessage = error.message,
                errorLog = error.log.ifBlank { null },
                attempts = outcome.attempts.joinToString(" → "),
                finishedAt = System.currentTimeMillis(),
            )
            if (EngineRouter.stopsAccount(platform, error.reason)) {
                val held = EngineRouter.heldWith(platform, error.reason).sumOf { taskDao.holdQueued(it.id, error.reason) }
                Log.w(TAG, "${platform.id} stopped with ${error.reason}; $held waiting task(s) held")
            }
            // Outside Instagram COOKIE_EXPIRED may be about one post (members only, age limit).
            if (cookieFile != null && (EngineRouter.stopsAccount(platform, error.reason) && error.reason == FailureReason.COOKIE_EXPIRED ||
                    ErrorClassifier.saysLoginInvalid(platform, error.log))
            ) {
                cookies.markExpired(platform, sentAt = current.startedAt ?: 0)
            }
            taskDao.update(failed)
            notifier.showFailed(failed, error.reason, error.message)
        } catch (e: CancellationException) {
            plan.forEach { it.cancel(id) }
            withContext(NonCancellable) {
                // A system stop (constraints lost, process shutdown) puts the task back in line;
                // a user pause/cancel already changed the status.
                val latest = taskDao.get(id)
                if (latest != null && latest.status.isActive) taskDao.setStatus(id, DownloadStatus.QUEUED)
            }
            throw e
        } catch (e: Exception) {
            // Anything else would end the queue loop and every other download with it.
            Log.e(TAG, "$id failed unexpectedly", e)
            val latest = taskDao.get(id)
            if (latest != null && latest.status.isActive) {
                val failed = latest.copy(
                    status = DownloadStatus.FAILED,
                    errorReason = FailureReason.UNKNOWN,
                    errorMessage = e.message ?: e.toString(),
                    errorLog = ErrorLog.cap(Log.getStackTraceString(e)),
                    finishedAt = System.currentTimeMillis(),
                )
                taskDao.update(failed)
                notifier.showFailed(failed, FailureReason.UNKNOWN, failed.errorMessage.orEmpty())
            }
        } finally {
            if (hasTurn) instagramPace.finished(askedInstagram)
            reporter.cancel()
            liveStatus.clear(id)
            activeEngines.remove(id)
            auth?.cleanup()
        }
    }

    /** Says in the copied report whether a login went along; without it reports were guesswork. */
    private fun DownloadError.withLoginNote(platform: Platform, sent: Boolean): DownloadError =
        if (!platform.supportsWebLogin) this
        else copy(log = "[ALO] Saved ${platform.displayName} login sent: ${if (sent) "yes" else "no"}\n${log.ifBlank { message }}")

    /** Saving is not interrupted: a pause half way would lose files the archive calls done. */
    private suspend fun finishSuccess(
        task: DownloadTaskEntity,
        result: EngineResult.Success,
        platform: Platform,
        settings: AppSettings,
        workDir: File,
        attempts: List<String>,
    ) = withContext(NonCancellable) {
        val stored = mutableListOf<StoredFile>()
        // "Download again": entries of copies deleted since would open nothing.
        if (result.files.isNotEmpty()) fileDao.forTask(task.id).filterNot { storage.exists(it.uri.toUri()) }.forEach { fileDao.delete(it.id) }
        try {
            // Items picked into their own folder (<domain>/<title date> or the user's name) need no
            // "Other" folder around them. Page-scan batches are already in theirs; engine downloads
            // are moved into it here. Without a folder they are saved as before.
            val options = DownloadOptionsCodec.decode(task.optionsJson)
            val isBrowser = task.engine == EngineType.BROWSER.id
            val pickedFolder = if (isBrowser) null else PageMedia.cleanFolder(options.pageFolder)
            val files = if (pickedFolder != null) moveInto(result.files, workDir, pickedFolder) else result.files
            val ownFolder = (isBrowser && options.pageFolder != "") || pickedFolder != null
            val perPlatform = settings.perPlatformFolders && !ownFolder
            storage.publish(files, platform, perPlatform, settings.customTreeUri, workDir) {
                stored += it
                record(task.id, it, platform)
            }
        } catch (e: Exception) {
            Log.e(TAG, "publish failed", e)
            val failed = task.copy(
                status = DownloadStatus.FAILED,
                errorReason = FailureReason.STORAGE,
                errorMessage = e.message ?: e.toString(),
                errorLog = ErrorLog.cap(Log.getStackTraceString(e)),
                finishedAt = System.currentTimeMillis(),
            )
            taskDao.update(failed)
            notifier.showFailed(failed, FailureReason.STORAGE, failed.errorMessage.orEmpty())
            return@withContext
        }
        // Deleted while it was being saved: the files stay, there is no entry to finish.
        val latest = taskDao.get(task.id) ?: return@withContext
        val done = latest.copy(
            status = DownloadStatus.COMPLETED,
            engine = task.engine,
            progress = 100f,
            speed = null,
            etaSeconds = null,
            filesDone = stored.size,
            optionsJson = withNextPart(latest, result),
            title = result.title ?: latest.title ?: stored.firstOrNull()?.displayName?.substringBeforeLast('.'),
            alreadyDownloaded = result.alreadyDownloaded,
            attempts = attempts.joinToString(" → "),
            finishedAt = System.currentTimeMillis(),
        )
        taskDao.update(done)
        if (result.archiveKeys.isNotEmpty()) {
            val archive = TelegramArchive(storage.archiveFile(archiveName(EngineType.TELEGRAM)))
            runCatching { result.archiveKeys.forEach(archive::add) }.onFailure { Log.w(TAG, "could not write the archive", it) }
        }
        workDir.deleteRecursively()
        notifier.showCompleted(done, stored.firstOrNull()?.uri, stored.firstOrNull()?.mimeType, stored.size)
    }

    /** Remembers where a cut profile goes on, for the card's "Continue" button. */
    private fun withNextPart(task: DownloadTaskEntity, result: EngineResult.Success): String {
        val options = DownloadOptionsCodec.decode(task.optionsJson)
        val next = if (result.mayHaveMore) options.profileOffset + options.profileLimit else 0
        return if (next == options.profileNext) task.optionsJson else DownloadOptionsCodec.encode(options.copy(profileNext = next))
    }

    private suspend fun record(taskId: String, file: StoredFile, platform: Platform) {
        if (taskDao.get(taskId) == null) return
        fileDao.insertAll(
            listOf(
                DownloadedFileEntity(
                    taskId = taskId,
                    uri = file.uri.toString(),
                    displayName = file.displayName,
                    mimeType = file.mimeType,
                    sizeBytes = file.sizeBytes,
                    platform = platform.id,
                    location = file.location,
                ),
            ),
        )
    }

    /**
     * Moves [files] (inside [workDir]) straight into [folder] below it. The chosen folder already
     * names the page, so the engine's own sub folders (yt-dlp's playlist folder) are dropped.
     */
    private fun moveInto(files: List<File>, workDir: File, folder: String): List<File> {
        val dir = File(workDir, folder).apply { mkdirs() }
        return files.map { file ->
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
            target
        }
    }

    private fun archiveName(type: EngineType) = when (type) {
        EngineType.GALLERY_DL -> "gallery-dl.sqlite3"
        // Picked page files never use an archive (the user chose them); kept for completeness.
        EngineType.BROWSER -> "browser.txt"
        // Reels ALO got through yt-dlp earlier count as downloaded here too.
        EngineType.INSTAGRAM -> "${EngineType.YT_DLP.id}.txt"
        else -> "${type.id}.txt"
    }

    private companion object {
        const val TAG = "DownloadExecutor"
        const val POLL_MS = 5_000L
        const val PROGRESS_MS = 700L
        const val STOP_TIMEOUT_MS = 10_000L
    }
}
