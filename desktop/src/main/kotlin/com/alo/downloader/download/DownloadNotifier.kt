package com.alo.downloader.download

import com.alo.downloader.R
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.data.db.DownloadTaskEntity
import com.alo.downloader.host.windows.KeepAwake
import com.alo.downloader.host.windows.taskbarProgress
import com.alo.downloader.platform.AppStrings
import com.alo.downloader.platform.AppWindow
import com.alo.downloader.ui.common.EngineText
import com.alo.downloader.ui.common.failureReasonText
import java.awt.EventQueue
import javax.inject.Inject
import javax.inject.Singleton

/** Running downloads show on the taskbar button; results as Windows messages while ALO is not in front. */
@Singleton
class DownloadNotifier @Inject constructor(private val strings: AppStrings) {
    /** Running tasks and how many percent each has. */
    private val running = mutableMapOf<String, Int>()
    private var shown: Int? = null

    fun showProgress(task: DownloadTaskEntity) = update { running[task.id] = task.progress.toInt().coerceIn(0, 100) }

    fun showPaused(task: DownloadTaskEntity) = cancel(task.id)

    fun showCompleted(task: DownloadTaskEntity, firstFile: String?, mime: String?, fileCount: Int) {
        cancel(task.id)
        val text = if (task.alreadyDownloaded) strings.get(R.string.status_already_downloaded)
        else strings.plural(R.plurals.notif_files_saved, fileCount, fileCount)
        message(task.id, task.title ?: task.url, text)
    }

    fun showFailed(task: DownloadTaskEntity, reason: FailureReason, message: String) {
        cancel(task.id)
        val text = strings.get(failureReasonText(reason)) + "\n" + EngineText.localize(strings, message)
        message(task.id, strings.get(R.string.notif_failed_title, task.title ?: task.url), text, isError = true)
    }

    fun cancel(taskId: String) = update { running.remove(taskId) }

    fun showAppUpdate(version: String) =
        message(AppWindow.APP_UPDATE, strings.get(R.string.app_update_available, version), strings.get(R.string.app_update_notif_body))

    fun showAppUpdateReady(version: String) =
        message(AppWindow.APP_UPDATE, strings.get(R.string.app_update_ready, version), strings.get(R.string.app_update_ready_notif_body))

    fun showAppUpdateStopped(version: String) =
        message(AppWindow.APP_UPDATE, strings.get(R.string.app_update_stopped, version), strings.get(R.string.app_update_stopped_body))

    private fun message(key: String, title: String, text: String, isError: Boolean = false) {
        if (!AppWindow.inFront) AppWindow.message(key, title, text, isError)
    }

    @Synchronized
    private fun update(change: () -> Unit) {
        change()
        val percent = if (running.isEmpty()) null else running.values.sum() / running.size
        if (percent == shown) return
        if ((percent == null) != (shown == null)) KeepAwake.set(percent != null)
        shown = percent
        EventQueue.invokeLater { AppWindow.window?.let { taskbarProgress(it, percent) } }
    }

    companion object {
        fun formatEta(seconds: Long): String = com.alo.downloader.core.util.formatEta(seconds)
    }
}
