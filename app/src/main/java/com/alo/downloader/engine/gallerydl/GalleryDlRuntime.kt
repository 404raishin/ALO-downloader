package com.alo.downloader.engine.gallerydl

import android.content.Context
import android.util.Log
import com.alo.downloader.engine.python.EmbeddedPython
import com.chaquo.python.PyObject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** gallery-dl inside the embedded Python interpreter (Chaquopy, see EmbeddedPython). */
@Singleton
class GalleryDlRuntime @Inject constructor(@ApplicationContext private val context: Context) {

    /** Updated gallery-dl wheels downloaded in-app live here and override the bundled copy. */
    val wheelDir: File get() = File(context.filesDir, "gallery-dl").apply { mkdirs() }

    @Volatile var initError: String? = null
        private set

    private val module: PyObject? by lazy {
        runCatching {
            EmbeddedPython.module(context, "alo_gallerydl")
        }.onFailure {
            Log.e(TAG, "Python start failed", it)
            initError = it.message ?: it.toString()
        }.getOrNull()
    }

    /** Starts Python when needed; false says [initError]. */
    fun isAvailable(): Boolean = module != null

    /** Runs gallery-dl and returns its exit code. Blocks, also while another run goes on. */
    fun run(args: List<String>, callback: GalleryDlCallback): Int =
        bridge().callAttr("run", args.toTypedArray(), callback, wheelDir.absolutePath).toInt()

    /** Prints what [args] would download; [BUSY] when another run takes longer than [waitSeconds]. */
    fun list(args: List<String>, callback: GalleryDlCallback, waitSeconds: Double): Int =
        EmbeddedPython.module(context, "alo_gallerydl_list")
            .callAttr("list_items", args.toTypedArray(), callback, wheelDir.absolutePath, waitSeconds).toInt()

    /** Interrupts the run that reported [thread]; does nothing when it has ended. */
    fun cancel(thread: Long) {
        runCatching { bridge().callAttr("cancel", thread) }
    }

    private fun bridge(): PyObject = module ?: error(initError ?: "gallery-dl is not available")

    fun version(): String? = runCatching { module?.callAttr("version", wheelDir.absolutePath)?.toString() }.getOrNull()

    companion object {
        private const val TAG = "GalleryDlRuntime"

        /** As in alo_gallerydl.py. */
        const val BUSY = -2
    }
}
