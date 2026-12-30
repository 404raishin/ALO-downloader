package com.alo.downloader.engine.browser

import com.alo.downloader.host.browser.BrowserFinder
import java.io.File

object BrowserProcess {
    /** True when there is a browser ALO can drive. */
    val supported: Boolean get() = executable() != null

    /** Why pages cannot be opened when it is not [supported]. */
    const val MISSING = "ALO needs Microsoft Edge or Google Chrome to open this page"

    @Volatile private var found: File? = null

    fun executable(): File? = found?.takeIf { it.isFile } ?: BrowserFinder.find().also { found = it }
}
