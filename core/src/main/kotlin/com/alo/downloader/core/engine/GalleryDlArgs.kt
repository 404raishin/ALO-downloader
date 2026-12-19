package com.alo.downloader.core.engine

import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform
import java.io.File

/** Builds gallery-dl command line arguments (URL last) from [DownloadOptions]. */
object GalleryDlArgs {
    fun build(
        url: String,
        options: DownloadOptions,
        workDir: File,
        cookieFile: File? = null,
        archiveFile: File? = null,
        /** Added before the URL, e.g. [GalleryDlGeneric.extraArgs]. */
        extraArgs: List<String> = emptyList(),
    ): List<String> {
        val args = mutableListOf<String>()
        fun opt(name: String, value: String? = null) {
            args += name
            if (value != null) args += value
        }
        // Write straight into the task directory; ALO sorts files into platform folders.
        opt("--directory", workDir.absolutePath)
        // One finished path per stdout line, "# path" for skipped files.
        opt("-o", "output.mode=pipe")
        opt("-o", "output.progress=false")
        opt("-o", "output.shorten=false")
        // gallery-dl sleeps 60 s and retries four times on HTTP 429; fail at once instead so the
        // task reports "rate limited" (and offers a login) rather than sitting still for minutes.
        opt("-o", "sleep-429=0")
        cookieFile?.let { opt("--cookies", it.absolutePath) }
        if (options.useArchive && archiveFile != null) opt("--download-archive", archiveFile.absolutePath)
        options.proxy?.takeIf { it.isNotBlank() }?.let { opt("--proxy", it) }
        options.rateLimit?.takeIf { it.isNotBlank() }?.let { opt("--limit-rate", it) }
        if (options.requestSleepSeconds > 0) opt("--sleep-request", trim(options.requestSleepSeconds))
        if (options.forceIpv4) opt("--force-ipv4")
        if (options.downloadPlaylist) options.playlistItems?.takeIf { it.isNotBlank() }?.let { opt("--range", it) }
        args += options.customArgsFor(EngineType.GALLERY_DL)
        args += extraArgs
        args += url
        return args
    }

    /**
     * Arguments that make gallery-dl list what it would download for [url], one JSON message
     * per line (`-j` with `output.jsonl`), without downloading. Same cookies, network options
     * and custom arguments as [build], so filters in a template give the same numbering; no
     * `--range`, because the listing is what a range is picked from.
     */
    fun listArgs(url: String, options: DownloadOptions, cookieFile: File? = null): List<String> {
        val args = mutableListOf("-j", "-o", "output.jsonl=true", "-o", "sleep-429=0")
        cookieFile?.let { args += listOf("--cookies", it.absolutePath) }
        options.proxy?.takeIf { it.isNotBlank() }?.let { args += listOf("--proxy", it) }
        if (options.requestSleepSeconds > 0) args += listOf("--sleep-request", trim(options.requestSleepSeconds))
        if (options.forceIpv4) args += "--force-ipv4"
        args += options.customArgsFor(EngineType.GALLERY_DL)
        args += url
        return args
    }

    private fun trim(d: Double): String = if (d == d.toLong().toDouble()) d.toLong().toString() else d.toString()
}

/**
 * gallery-dl's own last resort for general websites: its "generic" extractor reads any page and
 * takes the pictures and media files it references. gallery-dl only uses it for URLs that start
 * with `generic:` (the `extractor.generic.enabled` option is read once, when the module is first
 * imported, which does not suit ALO's long-running interpreter). ALO tries it when gallery-dl
 * reports a general website as unsupported, before the background-browser fallback.
 */
object GalleryDlGeneric {
    const val PREFIX = "generic:"

    /** When a whole page is downloaded, files smaller than this are skipped (icons, buttons, spacers). */
    const val MIN_FILE_SIZE = "20k"

    fun url(url: String): String = if (url.startsWith(PREFIX, ignoreCase = true)) url else PREFIX + url

    fun isGeneric(url: String): Boolean = url.startsWith(PREFIX, ignoreCase = true)

    /** Whether to read [url] again with the generic extractor after gallery-dl failed with [reason]. */
    fun shouldTry(url: String, platform: Platform, reason: FailureReason): Boolean =
        platform == Platform.GENERIC && reason == FailureReason.UNSUPPORTED_URL && !isGeneric(url) &&
            (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true))

    /**
     * Extra download arguments for a generic run: without a picked selection the whole page is
     * downloaded, so leave out the small files. With a selection the user chose every file.
     */
    fun extraArgs(options: DownloadOptions): List<String> =
        if (options.playlistItems.isNullOrBlank()) listOf("--filesize-min", MIN_FILE_SIZE) else emptyList()
}

/** Interprets gallery-dl's pipe-mode output lines. */
object GalleryDlOutput {
    sealed interface Line {
        data class Downloaded(val path: String) : Line
        data class Skipped(val path: String) : Line
        data class Log(val text: String) : Line
    }

    fun parse(stream: String, line: String): Line {
        val text = line.trimEnd()
        if (stream == "out") {
            if (text.startsWith("# ")) return Line.Skipped(text.removePrefix("# "))
            if (text.startsWith("/")) return Line.Downloaded(text)
        }
        return Line.Log(text)
    }
}
