package com.alo.downloader.host

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/** ALO's log: the console, and [file] once [open] was called, so a problem can be looked up later. */
object AppLog {
    private const val MAX_BYTES = 2L * 1024 * 1024
    private val time = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS")

    @Volatile var file: File? = null
        private set

    @Synchronized
    fun open(target: File) {
        target.parentFile?.mkdirs()
        file = target
    }

    @Synchronized
    fun write(level: Char, tag: String, message: String, error: Throwable? = null) {
        val line = "${LocalDateTime.now().format(time)} $level $tag: $message" + error?.let { "\n" + it.stackTraceToString() }.orEmpty()
        println(line)
        val target = file ?: return
        runCatching {
            if (target.length() > MAX_BYTES) {
                val old = File(target.parentFile, target.name + ".old")
                old.delete()
                target.renameTo(old)
            }
            target.appendText(line + "\n")
        }
    }
}
