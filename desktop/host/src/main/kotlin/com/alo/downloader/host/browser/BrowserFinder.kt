package com.alo.downloader.host.browser

import com.sun.jna.Platform
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import java.io.File

/** Finds the installed browser ALO drives: Microsoft Edge, which Windows brings along, else Chrome. */
object BrowserFinder {
    /** Points at another Chromium browser (tests, Linux). */
    const val OVERRIDE = "ALO_BROWSER"

    private val installed = listOf(
        "msedge.exe" to """Microsoft\Edge\Application""",
        "chrome.exe" to """Google\Chrome\Application""",
    )

    fun find(env: (String) -> String? = System::getenv, appPath: (String) -> String? = ::registeredPath): File? {
        env(OVERRIDE)?.takeIf { it.isNotBlank() }?.let { path -> return File(path).takeIf { it.isFile } }
        val roots = listOf("ProgramFiles(x86)", "ProgramFiles", "ProgramW6432", "LocalAppData").mapNotNull { name -> env(name)?.takeIf { it.isNotBlank() } }
        return installed.firstNotNullOfOrNull { (exe, folder) ->
            (listOfNotNull(appPath(exe)?.let(::File)) + roots.map { File(File(it, folder), exe) }).firstOrNull { it.isFile }
        }
    }

    private fun registeredPath(exe: String): String? {
        if (!Platform.isWindows()) return null
        val key = """SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths\$exe"""
        return listOf(WinReg.HKEY_CURRENT_USER, WinReg.HKEY_LOCAL_MACHINE).firstNotNullOfOrNull { root ->
            runCatching { Advapi32Util.registryGetStringValue(root, key, "").trim('"') }.getOrNull()
        }
    }
}
