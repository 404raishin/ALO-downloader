package com.alo.downloader.engine.gallerydl

import com.alo.downloader.platform.AppDirs
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

// Placeholder until the Windows version of this class is written.
@Singleton
class GalleryDlRuntime @Inject constructor(private val dirs: AppDirs) {
    /** Updated gallery-dl wheels downloaded in-app live here and override the bundled copy. */
    val wheelDir: File get() = File(dirs.data, "gallery-dl").apply { mkdirs() }

    val initError: String? get() = "gallery-dl is not available"

    /** Starts Python when needed; false says [initError]. */
    fun isAvailable(): Boolean = false

    /** Runs gallery-dl and returns its exit code. Blocks, also while another run goes on. */
    fun run(args: List<String>, callback: GalleryDlCallback): Int = error("gallery-dl is not available")

    /** Prints what [args] would download; [BUSY] when another run takes longer than [waitSeconds]. */
    fun list(args: List<String>, callback: GalleryDlCallback, waitSeconds: Double): Int = error("gallery-dl is not available")

    /** Interrupts the run that reported [thread]; does nothing when it has ended. */
    fun cancel(thread: Long) = Unit

    fun version(): String? = null

    companion object {
        /** As in alo_gallerydl.py. */
        const val BUSY = -2
    }
}
