package com.alo.downloader.update

import android.content.ActivityNotFoundException
import android.content.Context
import com.alo.downloader.core.update.AppRelease
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject

/** Starts and stops the update work that goes on without a screen, and Android's installer. */
class UpdateWork @Inject constructor(
    @ApplicationContext private val context: Context,
    private val packages: ApkPackages,
) {
    fun checkApp(enabled: Boolean) = AppUpdateCheckWorker.schedule(context, enabled)

    fun checkEngines(enabled: Boolean) = EngineUpdateWorker.schedule(context, enabled)

    fun downloadApp(release: AppRelease, wifiOnly: Boolean) = AppUpdateDownloadWorker.start(context, release, wifiOnly)

    fun cancelAppDownload() = AppUpdateDownloadWorker.cancel(context)

    /** False when nothing on the device can install [file]. */
    fun installApp(file: File): Boolean = try {
        context.startActivity(packages.installIntent(file))
        true
    } catch (e: ActivityNotFoundException) {
        false
    }
}
