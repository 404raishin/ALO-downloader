package com.alo.downloader.download

import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.router.EngineRouter
import com.alo.downloader.core.model.Platform
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.core.net.toUri
import android.util.Log
import android.provider.DocumentsContract
import android.net.Uri
import java.io.File
import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.alo.downloader.core.engine.CommandLine
import com.alo.downloader.core.link.LinkExtractor
import com.alo.downloader.core.login.SiteAddress
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.DownloadOptionsCodec
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.picker.PickerRules
import com.alo.downloader.core.router.PlatformResolver
import com.alo.downloader.core.router.ProfileLinks
import com.alo.downloader.data.db.DownloadTaskEntity
import com.alo.downloader.data.db.FileDao
import com.alo.downloader.data.db.TaskDao
import com.alo.downloader.data.db.TemplateDao
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.engine.EngineRegistry
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Public entry point for creating and controlling downloads. */
@Singleton
class DownloadManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val taskDao: TaskDao,
    private val fileDao: FileDao,
    private val settingsRepository: SettingsRepository,
    private val executor: DownloadExecutor,
    private val notifier: DownloadNotifier,
    private val storage: OutputStorage,
    private val engines: EngineRegistry,
    private val templateDao: TemplateDao,
) {

    data class Request(
        val url: String,
        val options: DownloadOptions? = null,
        val title: String? = null,
        val thumbnailUrl: String? = null,
        val forcedEngine: EngineType? = null,
        /** Epoch millis; null starts as soon as a slot is free. */
        val scheduledAt: Long? = null,
        val priority: Int = 0,
    )

    /** Extracts every link in [text] and queues it with the default options. */
    suspend fun enqueueText(text: String?): List<String> {
        val links = LinkExtractor.extractAll(text)
        return enqueue(links.map { Request(it) })
    }

    suspend fun enqueue(requests: List<Request>): List<String> {
        if (requests.isEmpty()) return emptyList()
        val settings = settingsRepository.current()
        val defaults = defaultOptions()
        val tasks = requests.map { r ->
            val platform = PlatformResolver.resolve(r.url)
            val options = r.options ?: defaults
            val scheduled = r.scheduledAt?.takeIf { it > System.currentTimeMillis() }
            val (engine, fallback) = PickerRules.engineRouting(options, r.forcedEngine, settings.engineFallback)
            DownloadTaskEntity(
                id = UUID.randomUUID().toString(),
                url = r.url,
                title = r.title,
                thumbnailUrl = r.thumbnailUrl,
                platform = platform.id,
                status = if (scheduled != null) DownloadStatus.SCHEDULED else DownloadStatus.QUEUED,
                forcedEngine = r.forcedEngine?.id,
                plannedEngine = engines.plan(r.url, platform, engine, fallback, settings.engineSwitches.routable).firstOrNull()?.type?.id,
                optionsJson = DownloadOptionsCodec.encode(options),
                scheduledAt = scheduled,
                priority = r.priority,
            )
        }
        taskDao.insertAll(tasks)
        tasks.filter { it.scheduledAt != null }.forEach { scheduleStart(it.id, it.scheduledAt!!) }
        if (tasks.any { it.status == DownloadStatus.QUEUED }) kick()
        return tasks.map { it.id }
    }

    /** Options from the settings, with the active command template applied. */
    suspend fun defaultOptions(): DownloadOptions {
        val options = settingsRepository.current().toDownloadOptions()
        val template = activeTemplate() ?: return options
        return options.copy(
            customArgs = template.args,
            customReplacesDefaults = template.replaceDefaults,
            customArgsEngine = template.engine,
        )
    }

    data class ActiveTemplate(val args: List<String>, val replaceDefaults: Boolean, val engine: EngineType)

    /** The command template selected in settings, if custom commands are switched on. */
    suspend fun activeTemplate(): ActiveTemplate? {
        val settings = settingsRepository.current()
        if (!settings.customCommandEnabled || settings.selectedTemplateId < 0) return null
        val t = templateDao.get(settings.selectedTemplateId) ?: return null
        val args = runCatching { CommandLine.split(t.arguments) }.getOrNull() ?: return null
        return ActiveTemplate(args, t.replaceDefaults, EngineType.fromId(t.engine) ?: EngineType.YT_DLP)
    }

    suspend fun pause(id: String) {
        val task = taskDao.get(id) ?: return
        if (!task.status.canPause) return
        taskDao.setStatus(id, DownloadStatus.PAUSED)
        executor.stop(id)
        taskDao.get(id)?.let(notifier::showPaused)
    }

    suspend fun resume(id: String) {
        val task = taskDao.get(id) ?: return
        if (!task.status.canResume) return
        putBack(listOf(task))
    }

    /**
     * Continues what waited for a login on [platform]: tasks ALO held, and recent ones that failed
     * over the login. Other websites share one platform, so there only links on [sites] count.
     */
    suspend fun resumeAfterLogin(platform: Platform, sites: Set<String> = emptySet()) {
        val since = System.currentTimeMillis() - LOGIN_RETRY_MS
        val tasks = (if (platform in EngineRouter.instagramFamily) EngineRouter.instagramFamily else setOf(platform)).flatMap { taskDao.waitingForLogin(it.id, since) }
        putBack(tasks.filter { t -> platform != Platform.GENERIC || LinkExtractor.hostOf(t.url)?.let(SiteAddress::siteOf) in sites })
    }

    /** Holds the waiting tasks of an account the site stopped, as a failed download does. */
    suspend fun holdAccount(platform: Platform, reason: FailureReason) {
        if (EngineRouter.stopsAccount(platform, reason)) EngineRouter.heldWith(platform, reason).forEach { taskDao.holdQueued(it.id, reason) }
    }

    /** Into the queue, or back to waiting when the start time is still to come. */
    private suspend fun putBack(tasks: List<DownloadTaskEntity>) {
        val now = System.currentTimeMillis()
        val (later, ready) = tasks.partition { (it.scheduledAt ?: 0) > now }
        later.forEach {
            taskDao.reschedule(it.id)
            scheduleStart(it.id, it.scheduledAt!!)
        }
        ready.forEach { taskDao.requeue(it.id) }
        tasks.forEach { notifier.cancel(it.id) }
        if (ready.isNotEmpty()) kick()
    }

    suspend fun retry(id: String) {
        val task = taskDao.get(id) ?: return
        if (!task.status.canRetry && task.status != DownloadStatus.COMPLETED) return
        // "Download again" on a finished task means download it again, even if the archive
        // remembers it: skip the archive check for this task from now on.
        if (task.status == DownloadStatus.COMPLETED) {
            val options = DownloadOptionsCodec.decode(task.optionsJson)
            if (options.useArchive) taskDao.setOptions(id, DownloadOptionsCodec.encode(options.copy(useArchive = false)))
        }
        taskDao.requeue(id)
        notifier.cancel(id)
        kick()
    }

    /** Queues the next part of a profile that was cut at the limit; false when there is none. */
    suspend fun continueProfile(id: String): Boolean {
        val task = taskDao.get(id) ?: return false
        val options = DownloadOptionsCodec.decode(task.optionsJson)
        if (options.profileNext <= 0) return false
        // The button goes with it, so a second tap cannot queue the same part twice.
        taskDao.setOptions(id, DownloadOptionsCodec.encode(options.copy(profileNext = 0)))
        enqueue(
            ProfileLinks.continueUrls(task.url).map { url ->
                Request(
                    url = url,
                    options = options.copy(profileOffset = options.profileNext, profileNext = 0),
                    title = task.title,
                    // The other engine counts the profile's files differently.
                    forcedEngine = EngineType.fromId(task.engine),
                )
            },
        )
        return true
    }

    suspend fun cancel(id: String) {
        val task = taskDao.get(id) ?: return
        if (task.status.isFinished) return
        taskDao.setStatus(id, DownloadStatus.CANCELED)
        executor.stop(id, await = true)
        storage.workDir(id).deleteRecursively()
        WorkManager.getInstance(context).cancelUniqueWork(scheduleName(id))
        notifier.cancel(id)
    }

    /**
     * Removes the task from history; optionally deletes the downloaded files too. Returns how
     * many files could not be deleted.
     */
    suspend fun delete(id: String, deleteFiles: Boolean): Int = withContext(Dispatchers.IO) {
        cancel(id)
        val failed = if (deleteFiles) fileDao.forTask(id).count { !deleteFile(it.uri.toUri()) } else 0
        taskDao.delete(id)
        storage.workDir(id).deleteRecursively()
        notifier.cancel(id)
        failed
    }

    private fun deleteFile(uri: Uri): Boolean = runCatching {
        when {
            // A folder the user chose: document addresses refuse ContentResolver.delete.
            DocumentsContract.isDocumentUri(context, uri) -> DocumentsContract.deleteDocument(context.contentResolver, uri)
            uri.scheme == "file" -> File(uri.path!!).delete()
            else -> context.contentResolver.delete(uri, null, null) > 0
        }
    }.onFailure { Log.w(TAG, "could not delete a file", it) }.getOrDefault(false)

    suspend fun clearFinished() {
        taskDao.clearFinished()
        removeLeftovers()
    }

    /** Partial files of tasks that no longer exist. */
    private suspend fun removeLeftovers() = withContext(Dispatchers.IO) {
        // Folders first: a task added in between must not look like a leftover.
        val dirs = storage.workDirs()
        val known = taskDao.allIds().toSet()
        dirs.filter { it.name !in known }.forEach { it.deleteRecursively() }
    }

    /** Re-queues tasks interrupted by a process death and restarts the queue. */
    suspend fun recoverOnStart() {
        taskDao.resetInterrupted()
        removeLeftovers()
        if (taskDao.pendingCount() > 0) kick()
    }

    /**
     * Makes sure a queue worker is (or will be) running. [later] waits a moment first, for a queue
     * that just stopped because the network is not allowed.
     */
    suspend fun kick(later: Boolean = false) {
        if (executor.offer()) return
        val settings = settingsRepository.current()
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(if (settings.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<DownloadQueueWorker>()
            .setConstraints(constraints)
            .apply {
                if (later) setInitialDelay(LATER_SECONDS, TimeUnit.SECONDS)
                else setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }
            .addTag(QUEUE_WORK)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(QUEUE_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    private fun scheduleStart(id: String, at: Long) {
        val request = OneTimeWorkRequestBuilder<ScheduledStartWorker>()
            .setInitialDelay((at - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(scheduleName(id), ExistingWorkPolicy.REPLACE, request)
    }

    private fun scheduleName(id: String) = "schedule-$id"

    companion object {
        const val QUEUE_WORK = "download-queue"
        private const val LATER_SECONDS = 20L
        private const val LOGIN_RETRY_MS = 24 * 60 * 60 * 1000L
        private const val TAG = "DownloadManager"
    }
}
