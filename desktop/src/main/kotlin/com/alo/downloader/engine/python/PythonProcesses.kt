package com.alo.downloader.engine.python

import com.alo.downloader.host.python.PythonHost
import com.alo.downloader.host.python.PythonTools
import com.alo.downloader.platform.AppDirs
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** The Python processes yt-dlp and gallery-dl share; the phone has EmbeddedPython instead. */
@Singleton
class PythonProcesses @Inject constructor(private val dirs: AppDirs) {
    val host: PythonHost by lazy {
        PythonHost(PythonTools.find() ?: error("ALO's folder has no Python. Install ALO again."), File(dirs.cache, "python"))
    }
}
