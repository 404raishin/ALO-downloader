package com.alo.downloader.host.python

import com.alo.downloader.core.engine.YtDlpArgs
import com.alo.downloader.core.model.DownloadOptions
import kotlinx.coroutines.runBlocking
import java.io.File

/** An ALO that only downloads, to be killed by EnginesTest: folder, link. */
object DownloadMain {
    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        val folder = File(args[0], "killed")
        val tools = PythonTools.find()!!
        val ytDlp = YtDlpPython(PythonHost(tools, File(folder, "cache")), File(folder, "updates"), File(folder, "yt-dlp"))
        val options = DownloadOptions(useAria2c = true, embedThumbnail = false, embedMetadata = false)
        println(ytDlp.run(YtDlpArgs.build(options, File(folder, "work"), aria2cBinary = tools.aria2c!!.path) + args[1]))
    }
}
