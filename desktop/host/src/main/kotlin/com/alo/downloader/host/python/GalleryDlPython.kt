package com.alo.downloader.host.python

import com.alo.downloader.host.python.PythonWorker.Companion.args
import com.alo.downloader.host.python.PythonWorker.Companion.text
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/** gallery-dl through alo_gallerydl.py, the phone's bridge script; runs may go in parallel here. */
class GalleryDlPython(private val host: PythonHost, private val wheelDir: File, private val cacheDir: File) {
    private val wheels: String get() = wheelDir.apply { mkdirs() }.path

    /** gallery-dl's exit code, or [CANCELED]. */
    suspend fun run(arguments: List<String>, events: PythonEvents? = null, handle: PythonHost.Call = PythonHost.Call()): Int =
        call("gallerydl.run", arguments, events, handle)

    /** Lists what a link holds; [arguments] contain `-j`. */
    suspend fun list(arguments: List<String>, events: PythonEvents? = null, handle: PythonHost.Call = PythonHost.Call()): Int =
        call("gallerydl.list", arguments, events, handle)

    fun version(): String? = host.callBlocking("gallerydl.version", args("wheel_dir" to wheels)).text

    private suspend fun call(op: String, arguments: List<String>, events: PythonEvents?, handle: PythonHost.Call): Int = try {
        val code = host.call(op, args("args" to baseArgs() + arguments, "wheel_dir" to wheels), events, handle).jsonPrimitive.int
        if (handle.canceled) CANCELED else code
    } catch (e: PythonException) {
        if (!handle.canceled) throw e
        CANCELED
    }

    /** Someone who uses gallery-dl themselves has settings and a cache that are not ALO's. */
    private fun baseArgs() = listOf("--config-ignore", "-o", "cache.file=" + File(cacheDir.apply { mkdirs() }, "cache.sqlite3").path)

    companion object { const val CANCELED = 130 }
}
