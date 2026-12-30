package com.alo.downloader.update

import com.alo.downloader.core.update.AppRelease
import java.io.File
import javax.inject.Inject

/** Placeholder: updates do nothing yet. */
class UpdateWork @Inject constructor() {
    fun checkApp(enabled: Boolean) = Unit

    fun checkEngines(enabled: Boolean) = Unit

    fun downloadApp(release: AppRelease, wifiOnly: Boolean) = Unit

    fun cancelAppDownload() = Unit

    /** False when nothing on the device can install [file]. */
    fun installApp(file: File): Boolean = false
}
