package com.alo.downloader.host.windows

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.KnownFolders
import com.sun.jna.platform.win32.Shell32Util
import java.io.File

object Folders {
    /** The user may have moved it to another drive or into OneDrive. */
    fun downloads(): File =
        windows<String?>("Downloads folder", null) { Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_Downloads) }
            ?.let(::File) ?: File(System.getProperty("user.home"), "Downloads")

    /** Settings, logins and library. Not the install folder: that is replaced by an update. */
    fun appData(): File = File(localAppData(), "ALO")

    /**
     * Another name for the same existing [folder], for SQLite and TDLib: Java hands them characters
     * beyond U+FFFF (emoji, rare names like 𠮷) in a form that they cannot open.
     */
    fun forNativeCode(folder: File): File {
        if (folder.path.none(Char::isSurrogate)) return folder
        return windows("Short path", folder) {
            val name = CharArray(MAX_PATH)
            val length = Kernel32.INSTANCE.GetShortPathName(folder.path, name, name.size)
            if (length in 1 until name.size) File(String(name, 0, length)) else folder
        }
    }

    private fun localAppData(): File =
        windows<String?>("AppData folder", null) { Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_LocalAppData) }
            ?.let(::File)
            ?: System.getenv("LOCALAPPDATA")?.let(::File)
            ?: File(System.getProperty("user.home"), ".local/share")

    private const val MAX_PATH = 1024
}
