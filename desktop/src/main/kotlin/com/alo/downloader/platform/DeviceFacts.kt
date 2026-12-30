package com.alo.downloader.platform

import com.alo.downloader.BuildConfig
import com.alo.downloader.core.util.FileNames
import javax.inject.Inject

/** The device part of the diagnostics report, one line each. */
class DeviceFacts @Inject constructor(private val dirs: AppDirs) {
    fun lines(): List<String> {
        fun property(name: String) = System.getProperty(name)
        return listOf(
            "ALO ${BuildConfig.VERSION_NAME} for Windows",
            "System: ${property("os.name")} ${property("os.version")} (${property("os.arch")}), Java ${property("java.version")}",
            "Free space: ${FileNames.humanSize(dirs.data.usableSpace)}",
        )
    }
}
