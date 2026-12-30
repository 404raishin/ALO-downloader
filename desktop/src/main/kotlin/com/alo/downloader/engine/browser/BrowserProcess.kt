package com.alo.downloader.engine.browser

import com.alo.downloader.host.browser.BrowserFinder
import com.alo.downloader.host.browser.BrowserInstance
import com.alo.downloader.platform.AppDirs
import java.io.File

object BrowserProcess {
    @Volatile private var found: File? = null

    /** True when there is a browser ALO can drive. */
    val supported: Boolean get() = executable() != null

    fun executable(): File? = found?.takeIf { it.isFile } ?: BrowserFinder.find().also { found = it }

    fun hiddenProfile(dirs: AppDirs) = File(dirs.data, "browser/hidden")

    fun loginProfile(dirs: AppDirs) = File(dirs.data, "browser/login")

    /** Closes the browsers a crashed ALO left behind. Not while another ALO runs: they would be that one's. */
    suspend fun closeLeftOvers(dirs: AppDirs) {
        BrowserInstance.closeStale(hiddenProfile(dirs))
        BrowserInstance.closeStale(loginProfile(dirs))
    }
}
