package com.alo.downloader.platform

import java.io.File
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

/** The folder downloads are saved in: ALO's usual one, or one picked by the user. */
@Singleton
class SaveFolders @Inject constructor() {
    val defaultName: String = File(System.getProperty("user.home"), "Downloads${File.separator}ALO").path

    /** What to call a picked folder; null when it cannot be read any more. */
    fun name(uri: String): String? = runCatching { File(URI(uri)) }.getOrNull()?.takeIf { it.isDirectory }?.path

    fun switch(previous: String?, picked: String?) = Unit
}
