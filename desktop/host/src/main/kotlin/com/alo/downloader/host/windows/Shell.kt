package com.alo.downloader.host.windows

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.platform.win32.Ole32
import com.sun.jna.platform.win32.Shell32
import com.sun.jna.platform.win32.ShellAPI
import com.sun.jna.platform.win32.WinUser
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.File
import java.net.URI
import java.util.concurrent.TimeUnit

/** Hands files and links to Windows. Paths go in as data, never through a command line. */
object Shell {
    /** Opens [file] with the user's app for it. A program is shown in its folder, not started. */
    fun open(file: File): Boolean {
        if (!file.exists()) return false
        return windows("Open ${file.extension} file", false) {
            if (file.isFile && Shlwapi.INSTANCE.AssocIsDangerous(WString("." + file.extension))) reveal(file)
            else execute(file.absolutePath)
        }
    }

    /** Shows [file] selected in Explorer, in the window that already has the folder open if there is one. */
    fun reveal(file: File): Boolean {
        if (!file.exists()) return false
        return windows("Show in Explorer", false) {
            onComThread("explorer") {
                val item = PointerByReference()
                check("SHParseDisplayName", Explorer.INSTANCE.SHParseDisplayName(WString(file.absolutePath), null, item, 0, null))
                try {
                    check("SHOpenFolderAndSelectItems", Explorer.INSTANCE.SHOpenFolderAndSelectItems(item.value, 0, null, 0))
                } finally {
                    Ole32.INSTANCE.CoTaskMemFree(item.value)
                }
                true
            }.get(WAIT_SECONDS, TimeUnit.SECONDS)
        }
    }

    /** Opens [url] in the default browser; anything but a web address is refused. */
    fun browse(url: String): Boolean {
        val address = webAddress(url) ?: return false
        return windows("Open link", false) { execute(address) }
    }

    internal fun webAddress(url: String): String? {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return null
        val web = uri.scheme?.lowercase() in setOf("http", "https") && !uri.host.isNullOrEmpty()
        return if (web) uri.toASCIIString() else null
    }

    private fun execute(target: String): Boolean = onComThread("open") {
        val info = ShellAPI.SHELLEXECUTEINFO().apply {
            fMask = SEE_MASK_NOASYNC or SEE_MASK_FLAG_NO_UI
            lpFile = target
            nShow = WinUser.SW_SHOWNORMAL
        }
        Shell32.INSTANCE.ShellExecuteEx(info)
    }.get(WAIT_SECONDS, TimeUnit.SECONDS)

    private const val WAIT_SECONDS = 30L
    private const val SEE_MASK_NOASYNC = 0x100
    private const val SEE_MASK_FLAG_NO_UI = 0x400

    @Suppress("FunctionName")
    private interface Explorer : StdCallLibrary {
        fun SHParseDisplayName(name: WString, bind: Pointer?, item: PointerByReference, attributes: Int, found: Pointer?): Int
        fun SHOpenFolderAndSelectItems(folder: Pointer, count: Int, items: Pointer?, flags: Int): Int

        companion object {
            val INSTANCE: Explorer by lazy { Native.load("shell32", Explorer::class.java) }
        }
    }

    @Suppress("FunctionName")
    private interface Shlwapi : StdCallLibrary {
        fun AssocIsDangerous(extension: WString): Boolean

        companion object {
            val INSTANCE: Shlwapi by lazy { Native.load("shlwapi", Shlwapi::class.java) }
        }
    }
}
