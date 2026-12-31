package com.alo.downloader.host.python

import com.sun.jna.Platform
import java.io.File

/**
 * Where Python, the bridge scripts and the programs the engines start are. The installed app has
 * them all in its bundle folder (tools/desktop-bundle.py); in development what the bundle lacks
 * comes from PATH.
 */
class PythonTools(
    val python: File,
    /** Folder with alo_host.py and the phone's bridge scripts. */
    val scripts: List<File>,
    val ffmpeg: File?,
    val aria2c: File?,
    val jsRuntime: File?,
) {
    companion object {
        /** Null when there is no Python at all. */
        fun find(bundle: File? = bundleDir(), sources: File? = sourceDir()): PythonTools? {
            fun program(name: String, vararg inBundle: String): File? =
                inBundle.firstNotNullOfOrNull { path -> bundle?.let { File(it, exe(path)) }?.takeIf(File::isFile) } ?: onPath(exe(name))
            val bridge = bundle?.let { File(it, "bridge") }?.takeIf { File(it, HOST).isFile }?.let(::listOf)
                ?: sources?.let { listOf(File(it, "desktop/host/src/main/python"), File(it, "app/src/main/python")) }
                ?: return null
            return PythonTools(
                python = System.getenv("ALO_PYTHON")?.let(::File) ?: program("python3", "python/python") ?: onPath(exe("python")) ?: return null,
                scripts = bridge,
                ffmpeg = program("ffmpeg", "tools/ffmpeg"),
                aria2c = program("aria2c", "tools/aria2c"),
                jsRuntime = program("qjs", "tools/qjs"),
            )
        }

        const val HOST = "alo_host.py"

        private fun bundleDir(): File? =
            (System.getenv("ALO_BUNDLE") ?: System.getProperty("compose.application.resources.dir"))?.let(::File)?.takeIf { it.isDirectory }

        private fun sourceDir(): File? =
            generateSequence(File("").absoluteFile) { it.parentFile }.firstOrNull { File(it, "app/src/main/python/alo_ytdlp.py").isFile }

        private fun exe(name: String) = if (Platform.isWindows()) "$name.exe" else name

        private fun onPath(name: String): File? =
            System.getenv("PATH").orEmpty().split(File.pathSeparator).filter { it.isNotBlank() }.map { File(it, name) }.firstOrNull { it.isFile }
    }
}
