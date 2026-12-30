package com.alo.downloader.download

import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.data.db.DownloadTaskEntity
import javax.inject.Inject
import javax.inject.Singleton

// Placeholder until the Windows version of this class is written.
@Singleton
class DownloadNotifier @Inject constructor() {
    fun showProgress(task: DownloadTaskEntity) = Unit

    fun showPaused(task: DownloadTaskEntity) = Unit

    fun showCompleted(task: DownloadTaskEntity, firstFile: String?, mime: String?, fileCount: Int) = Unit

    fun showFailed(task: DownloadTaskEntity, reason: FailureReason, message: String) = Unit

    fun cancel(taskId: String) = Unit

    companion object {
        fun formatEta(seconds: Long): String = com.alo.downloader.core.util.formatEta(seconds)
    }
}
