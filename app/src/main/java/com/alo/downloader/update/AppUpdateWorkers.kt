package com.alo.downloader.update

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.alo.downloader.core.update.AppRelease
import com.alo.downloader.data.settings.SettingKeys
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.download.DownloadNotifier
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/** Looks for a new ALO once a day and tells the user about each version once. */
@HiltWorker
class AppUpdateCheckWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val updater: AppUpdater,
    private val settings: SettingsRepository,
    private val notifier: DownloadNotifier,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val found = when (val state = updater.check()) {
            is AppUpdateState.Available -> state.release
            is AppUpdateState.Ready -> state.release
            is AppUpdateState.CheckFailed -> return Result.retry()
            else -> return Result.success()
        }
        if (settings.current().lastAppUpdateNotified != found.version) {
            notifier.showAppUpdate(found.version)
            settings.set(SettingKeys.lastAppUpdateNotified, found.version)
        }
        return Result.success()
    }

    companion object {
        private const val NAME = "app-update-check"

        fun schedule(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<AppUpdateCheckWorker>(1, TimeUnit.DAYS)
                .setInitialDelay(6, TimeUnit.HOURS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}

/** Downloads the version the user asked for, also with ALO closed. */
@HiltWorker
class AppUpdateDownloadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val updater: AppUpdater,
    private val notifier: DownloadNotifier,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val release = release(inputData) ?: return Result.failure()
        foreground(release, 0)
        val problem = updater.download(release) { foreground(release, it) }
        if (problem == AppUpdateProblem.NETWORK && runAttemptCount < MAX_RETRIES) {
            updater.waiting(release)
            return Result.retry()
        }
        if (problem == null) notifier.showAppUpdateReady(release.version) else notifier.showAppUpdateStopped(release.version)
        return if (problem == null) Result.success() else Result.failure()
    }

    private suspend fun foreground(release: AppRelease, percent: Int) {
        // Android 12+ may refuse it when a retry starts in the background; the download still runs.
        runCatching { setForeground(notifier.appUpdateForegroundInfo(release.version, percent)) }
            .onFailure { Log.w("AppUpdateDownload", "foreground not allowed", it) }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo =
        notifier.appUpdateForegroundInfo(release(inputData)?.version.orEmpty(), 0)

    companion object {
        private const val NAME = "app-update-download"

        /** Android also counts a start after the network came back, so this must not be small. */
        private const val MAX_RETRIES = 10

        fun start(context: Context, release: AppRelease, wifiOnly: Boolean) {
            val network = if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED
            val request = OneTimeWorkRequestBuilder<AppUpdateDownloadWorker>()
                .setInputData(
                    workDataOf(
                        "version" to release.version,
                        "fileName" to release.fileName,
                        "url" to release.url,
                        "checksums" to release.checksumsUrl,
                        "size" to (release.size ?: -1L),
                    ),
                )
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(NAME)
        }

        private fun release(data: Data): AppRelease? {
            return AppRelease(
                version = data.getString("version") ?: return null,
                fileName = data.getString("fileName") ?: return null,
                url = data.getString("url") ?: return null,
                checksumsUrl = data.getString("checksums") ?: return null,
                size = data.getLong("size", -1).takeIf { it >= 0 },
            )
        }
    }
}
