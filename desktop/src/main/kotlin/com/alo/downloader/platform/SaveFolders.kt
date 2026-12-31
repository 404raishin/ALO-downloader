package com.alo.downloader.platform

import com.alo.downloader.host.windows.Folders
import java.io.File
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

/** The folder downloads are saved in: ALO's usual one, or one picked by the user. */
@Singleton
class SaveFolders @Inject constructor() {
    val defaultName: String get() = File(downloads(), "ALO").path

    fun downloads(): File = Folders.downloads()

    /** What to call a picked folder; null when it cannot be read any more. */
    fun name(uri: String): String? = fileAt(uri)?.takeIf { it.isDirectory }?.path

    fun switch(previous: String?, picked: String?) = Unit
}

/** The file behind a `file://` address, or null when it is none. */
fun fileAt(address: String): File? = runCatching { File(URI(address)) }.getOrNull()
