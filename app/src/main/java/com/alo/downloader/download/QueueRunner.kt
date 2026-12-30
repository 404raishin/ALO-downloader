package com.alo.downloader.download

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.alo.downloader.data.settings.SettingsRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Gets [DownloadExecutor]'s queue running through WorkManager, also when the app is closed. */
@Singleton
class QueueRunner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
) {
    /** [later] waits a moment first, for a queue that just stopped because the network is not allowed. */
    suspend fun start(later: Boolean = false) {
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

    /** Starts the queue at [at] (epoch millis), when the task [id] is due. */
    fun startAt(id: String, at: Long) {
        val request = OneTimeWorkRequestBuilder<ScheduledStartWorker>()
            .setInitialDelay((at - System.currentTimeMillis()).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(scheduleName(id), ExistingWorkPolicy.REPLACE, request)
    }

    fun cancelStartAt(id: String) {
        WorkManager.getInstance(context).cancelUniqueWork(scheduleName(id))
    }

    /** Called at app start. WorkManager remembers the start times itself. */
    fun rearm() = Unit

    private fun scheduleName(id: String) = "schedule-$id"

    private companion object {
        const val QUEUE_WORK = "download-queue"
        const val LATER_SECONDS = 20L
    }
}
