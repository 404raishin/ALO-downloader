package com.alo.downloader.host.windows

import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileSystemException
import java.nio.file.NoSuchFileException
import java.util.concurrent.TimeUnit

/** Tries again for a few seconds: a virus scanner or OneDrive may hold a file that is new or in use. */
internal fun <T> whileBusy(patienceMs: Long = 5_000, work: () -> T): T {
    val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(patienceMs)
    while (true) {
        try {
            return work()
        } catch (e: FileSystemException) {
            if (e is NoSuchFileException || e is FileAlreadyExistsException || System.nanoTime() > end) throw e
            Thread.sleep(100)
        }
    }
}
