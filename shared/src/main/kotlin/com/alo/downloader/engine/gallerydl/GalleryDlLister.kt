package com.alo.downloader.engine.gallerydl

import com.alo.downloader.core.engine.GalleryDlArgs
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.picker.MediaListings
import com.chaquo.python.Python
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Asks gallery-dl what it would download for a link (`-j`), without downloading. Runs in the
 * same embedded interpreter as [GalleryDlEngine] (see `alo_gallerydl_list.py`).
 */
@Singleton
class GalleryDlLister @Inject constructor(private val runtime: GalleryDlRuntime) {

    sealed interface Result {
        data class Listed(val listing: MediaListings.GalleryDlListing) : Result
        /** A download is using gallery-dl right now. */
        data object Busy : Result
        data class Failed(val message: String) : Result
    }

    suspend fun list(url: String, options: DownloadOptions, cookieFile: File?): Result = coroutineScope {
        val bridge = runtime.bridge() ?: return@coroutineScope Result.Failed(runtime.initError ?: "gallery-dl is not available")
        val module = runCatching { Python.getInstance().getModule(MODULE) }.getOrElse {
            return@coroutineScope Result.Failed(it.message ?: it.toString())
        }
        val out = Collections.synchronizedList(mutableListOf<String>())
        val err = Collections.synchronizedList(mutableListOf<String>())
        val thread = AtomicLong(0)
        val canceled = AtomicBoolean(false)
        val callback = object : GalleryDlCallback {
            override fun onThread(id: Long) = thread.set(id)
            override fun isCanceled(): Boolean = canceled.get()
            override fun onLine(stream: String, line: String) {
                if (stream == "out") out += line else err += line
            }
        }
        // Turn coroutine cancellation into a KeyboardInterrupt inside gallery-dl.
        val watcher = launch(Dispatchers.Default) {
            try {
                awaitCancellation()
            } finally {
                canceled.set(true)
                thread.get().takeIf { it != 0L }?.let { id -> runCatching { bridge.callAttr("cancel", id) } }
            }
        }
        val args = GalleryDlArgs.listArgs(url, options, cookieFile)
        val code = try {
            runInterruptible(Dispatchers.IO) {
                module.callAttr("list_items", args.toTypedArray(), callback, runtime.wheelDir.absolutePath, WAIT_SECONDS).toInt()
            }
        } finally {
            thread.set(0)
            watcher.cancel()
        }
        when (code) {
            BUSY -> Result.Busy
            else -> {
                val parsed = MediaListings.fromGalleryDl(out.toList())
                if (parsed.listing.items.isEmpty() && !parsed.hasChildLinks) {
                    Result.Failed(err.takeLast(5).joinToString("\n").ifBlank { "gallery-dl exited with code $code" })
                } else {
                    Result.Listed(parsed)
                }
            }
        }
    }

    private companion object {
        const val MODULE = "alo_gallerydl_list"
        const val BUSY = -2
        /** How long a listing waits for a running gallery-dl download before giving up. */
        const val WAIT_SECONDS = 5.0
    }
}
