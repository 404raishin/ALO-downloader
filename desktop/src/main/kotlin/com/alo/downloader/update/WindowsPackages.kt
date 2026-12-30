package com.alo.downloader.update

import com.alo.downloader.BuildConfig
import com.alo.downloader.core.update.AppRelease
import com.alo.downloader.core.update.AppReleases
import com.alo.downloader.core.update.Versions
import java.io.File

/** ALO's updates for Windows: the installer, or the zip for a copy that was not installed. */
class WindowsPackages(
    override val folder: File,
    override val feedUrl: String = BuildConfig.UPDATE_FEED,
    private val installed: String = BuildConfig.VERSION_NAME,
    val isPortable: Boolean = File(program?.parentFile, "portable.txt").exists(),
) : AppPackages {
    override fun newest(releases: String): AppRelease? = AppReleases.newestWindows(releases, installed, isPortable)

    override fun release(file: File): AppRelease? {
        val ending = if (isPortable) "-x64-portable\\.zip" else "-x64\\.msi"
        val version = Regex("ALO-windows-v(.+)$ending").matchEntire(file.name)?.groupValues?.get(1) ?: return null
        return if (Versions.isNewer(version, installed)) AppRelease(version, file.name, "", "", file.length(), "windows-v$version") else null
    }

    override fun refusal(file: File): AppUpdateProblem? {
        val expected = if (isPortable) ZIP else MSI
        val head = file.inputStream().use { it.readNBytes(expected.size) }
        return if (head.contentEquals(expected)) null else AppUpdateProblem.DAMAGED
    }

    companion object {
        /** ALO.exe; null when ALO runs from the source code. */
        val program: File? get() = System.getProperty("jpackage.app-path")?.let(::File)

        private val MSI = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte())
        private val ZIP = byteArrayOf(0x50, 0x4B, 0x03, 0x04)
    }
}
