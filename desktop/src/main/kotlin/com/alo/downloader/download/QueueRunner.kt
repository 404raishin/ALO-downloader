package com.alo.downloader.download

import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.data.db.TaskDao
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.host.QueueLoop
import com.alo.downloader.host.drainWhileAllowed
import com.alo.downloader.net.NetworkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import javax.inject.Inject
import javax.inject.Singleton

/** Runs [DownloadExecutor]'s queue while ALO is open. */
@Singleton
class QueueRunner @Inject constructor(executor: DownloadExecutor, taskDao: TaskDao, network: NetworkState, settings: SettingsRepository) {
    private val loop = QueueLoop(
        CoroutineScope(SupervisorJob() + Dispatchers.Default),
        drain = { drainWhileAllowed({ network.online && !(network.metered && settings.current().wifiOnly) }) { executor.runQueue() } },
        nextStart = { taskDao.withStatus(listOf(DownloadStatus.SCHEDULED)).mapNotNull { it.scheduledAt }.minOrNull() },
    )

    fun start() = loop.wake()

    // The loop reads the start times from the database.
    fun startAt(id: String, at: Long) = loop.wake()

    fun cancelStartAt(id: String) = Unit

    /** Called at app start: picks up the start times of the last session. */
    fun rearm() = loop.wake()
}
