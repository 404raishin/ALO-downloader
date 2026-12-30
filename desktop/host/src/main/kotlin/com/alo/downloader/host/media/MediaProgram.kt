package com.alo.downloader.host.media

import com.alo.downloader.host.AppLog
import com.alo.downloader.host.python.ProcessTree
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** One running ffmpeg or ffprobe. A file it cannot read ends this process and not ALO. */
internal class MediaProgram(command: List<String>) : AutoCloseable {
    private val process = ProcessBuilder(command).start()
    @Volatile private var closed = false
    private val tree = ProcessTree.of(process)

    val output: InputStream get() = process.inputStream
    val isAlive: Boolean get() = process.isAlive

    init {
        process.outputStream.close()
        thread(isDaemon = true, name = "media-log-${process.pid()}") {
            runCatching {
                process.errorStream.bufferedReader().useLines { lines ->
                    // A damaged video can give an error for every frame.
                    lines.forEachIndexed { i, line -> if (i < 20 && !closed) AppLog.write('D', "Media", line) }
                }
            }
        }
    }

    /** Returns once the process is gone, because until then Windows does not let anyone delete its file. */
    override fun close() {
        closed = true
        tree.kill()
        process.waitFor(2, TimeUnit.SECONDS)
    }

    companion object {
        /** All that [command] writes to its output within [seconds]. */
        fun read(command: List<String>, seconds: Long): ByteArray = MediaProgram(command).use { program ->
            val limit = thread(isDaemon = true, name = "media-limit") {
                runCatching { Thread.sleep(seconds * 1000) }.onSuccess { program.close() }
            }
            try {
                runCatching { program.output.readAllBytes() }.getOrDefault(ByteArray(0))
            } finally {
                limit.interrupt()
            }
        }

        /** Without "file:", ffmpeg takes what stands before a colon in the name for a protocol. */
        fun input(file: File): List<String> = listOf("-i", "file:" + file.absolutePath)
    }
}
