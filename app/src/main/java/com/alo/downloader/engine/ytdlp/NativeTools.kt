package com.alo.downloader.engine.ytdlp

import android.content.Context
import android.system.Os
import android.util.Log
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import java.io.File
import java.util.zip.ZipFile

/**
 * The native programs yt-dlp starts: ffmpeg, aria2c and QuickJS (for YouTube's JS
 * challenges). They come from youtubedl-android, which ships them as `lib*.so` executables
 * in the APK's native library directory plus zips of the shared libraries they load.
 *
 * yt-dlp itself runs in the app's Chaquopy Python; youtubedl-android's own Python is not
 * started. Its zip is only opened to take the shared libraries ffmpeg and aria2c need
 * (OpenSSL, libc++, zlib, ...) and the CA bundle, without unpacking the whole interpreter.
 */
class NativeTools(private val context: Context) {
    private val binDir = File(context.applicationInfo.nativeLibraryDir)
    private val packages = File(context.noBackupFilesDir, "youtubedl-android/packages")

    val ffmpeg: File get() = File(binDir, "libffmpeg.so")
    val quickJs: File get() = File(binDir, "libqjs.so")

    /** Shared libraries taken from youtubedl-android's Python zip. */
    val sharedLibs: File get() = File(context.noBackupFilesDir, "alo-native/libs")

    /** CA bundle for aria2c and ffmpeg (they do not use Android's certificate store). */
    val caBundle: File get() = File(sharedLibs, CA_BUNDLE)

    /** Search path for the shared libraries of ffmpeg and aria2c. */
    val libraryPath: String
        get() = listOf(sharedLibs, File(packages, "ffmpeg/usr/lib"), File(packages, "aria2c/usr/lib"))
            .joinToString(":") { it.absolutePath }

    /** Environment for the child processes; PATH gains [binDir] so `--downloader libaria2c.so` resolves. */
    fun environment(): Map<String, String> = mapOf(
        "LD_LIBRARY_PATH" to libraryPath,
        "SSL_CERT_FILE" to caBundle.absolutePath,
        "PATH" to binDir.absolutePath,
        "TMPDIR" to context.cacheDir.absolutePath,
    )

    /** Unpacks what is missing. Slow the first time after install or update. */
    fun prepare() = synchronized(LOCK) {
        FFmpeg.getInstance().init(context)
        Aria2c.getInstance().init(context)
        extractSharedLibs()
        removeLegacyFiles()
    }

    private fun extractSharedLibs() {
        val source = File(binDir, PYTHON_ZIP)
        val dir = sharedLibs
        val stamp = File(dir, STAMP)
        val version = "${source.length()}:${source.lastModified()}"
        if (stamp.exists() && stamp.readText() == version && caBundle.exists()) return

        val tmp = File(dir.parentFile, dir.name + ".tmp").apply { deleteRecursively(); mkdirs() }
        ZipFile(source).use { zip ->
            for (entry in zip.entries()) {
                if (entry.isDirectory) continue
                val target = when {
                    entry.name == "usr/etc/tls/cert.pem" -> CA_BUNDLE
                    isSharedLib(entry.name) -> entry.name.removePrefix("usr/lib/")
                    else -> continue
                }
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                val file = File(tmp, target)
                val link = symlinkTarget(bytes)
                if (link != null) Os.symlink(link, file.absolutePath) else file.writeBytes(bytes)
            }
        }
        File(tmp, STAMP).writeText(version)
        dir.deleteRecursively()
        if (!tmp.renameTo(dir)) error("Cannot move ${tmp.name} to ${dir.name}")
        Log.i(TAG, "Extracted shared libraries to $dir")
    }

    /**
     * Files left by the youtubedl-android setup this replaced: its unpacked Python (~45 MB)
     * and its copy of yt-dlp. Nothing reads them any more.
     */
    private fun removeLegacyFiles() {
        listOf(File(packages, "python"), File(context.noBackupFilesDir, "youtubedl-android/yt-dlp"))
            .filter { it.exists() }
            .forEach { if (it.deleteRecursively()) Log.i(TAG, "Removed unused $it") }
    }

    companion object {
        private const val TAG = "NativeTools"
        private const val PYTHON_ZIP = "libpython.zip.so"
        private const val CA_BUNDLE = "cert.pem"
        private const val STAMP = ".source"

        /** Several runtimes (the app's and tests') may prepare the same directories. */
        private val LOCK = Any()

        /** Shared libraries directly in the zip's `usr/lib` directory, except the Python interpreter library itself. */
        fun isSharedLib(name: String): Boolean {
            if (!name.startsWith("usr/lib/")) return false
            val file = name.removePrefix("usr/lib/")
            return '/' !in file && ".so" in file && !file.startsWith("libpython")
        }

        /**
         * The zip stores symlinks (libz.so.1 -> libz.so.1.3.1) as entries whose content is the
         * link target. A real library starts with the ELF magic and is far longer.
         */
        fun symlinkTarget(bytes: ByteArray): String? {
            if (bytes.size >= 256 || bytes.isEmpty()) return null
            if (bytes.size >= 4 && bytes[0] == 0x7f.toByte() && bytes[1] == 'E'.code.toByte()) return null
            val text = String(bytes, Charsets.UTF_8)
            return text.takeIf { t -> t.all { it.isLetterOrDigit() || it in "._+-" } }
        }
    }
}
