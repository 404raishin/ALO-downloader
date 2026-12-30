package com.alo.downloader.platform

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.system.Os
import android.system.OsConstants
import com.alo.downloader.BuildConfig
import com.alo.downloader.core.util.FileNames
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

/** The device part of the diagnostics report, one line each. */
class DeviceFacts @Inject constructor(@ApplicationContext private val context: Context) {
    fun lines(): List<String> {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        val net = cm?.activeNetworkInfo
        return listOf(
            "ALO ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})",
            "Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            "ABIs: ${Build.SUPPORTED_ABIS.joinToString()}",
            "Page size: ${runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }.getOrDefault(-1)} bytes",
            "Free space: ${FileNames.humanSize(context.filesDir.usableSpace)}",
            "Network: ${net?.typeName ?: "none"}, connected=${net?.isConnected}, metered=${cm?.isActiveNetworkMetered}",
        )
    }
}
