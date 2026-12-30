package com.alo.downloader.host.windows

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

    private fun localAppData(): File =
        windows<String?>("AppData folder", null) { Shell32Util.getKnownFolderPath(KnownFolders.FOLDERID_LocalAppData) }
            ?.let(::File)
            ?: System.getenv("LOCALAPPDATA")?.let(::File)
            ?: File(System.getProperty("user.home"), ".local/share")
}
