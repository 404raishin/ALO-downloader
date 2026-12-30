package com.alo.downloader.core.engine

import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.router.PlatformResolver
import com.alo.downloader.core.router.ProfileLinks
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
        if (options.useArchive && archiveFile != null && !templateOnly(options)) opt("--download-archive", archiveFile.absolutePath)
        options.proxy?.takeIf { it.isNotBlank() }?.let { opt("--proxy", it) }
        if (!templateOnly(options)) YtDlpArgs.rateLimit(options.rateLimit)?.let { opt("--limit-rate", it) }
        args += pacing(url, options)
        if (options.forceIpv4) opt("--force-ipv4")
        val picked = options.playlistItems?.takeIf { options.downloadPlaylist && it.isNotBlank() }
        (picked ?: ProfileLinks.part(url, options)?.let { "${it.first}-${it.last}" })?.let { opt("--range", it) }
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
        args += pacing(url, options)
        if (options.forceIpv4) args += "--force-ipv4"
        args += options.customArgsFor(EngineType.GALLERY_DL)
        args += url
        return args
    }

    /** A gallery-dl template that replaces ALO's options: the optional ones stay out. */
    private fun templateOnly(options: DownloadOptions): Boolean =
        options.customReplacesDefaults && options.customArgsFor(EngineType.GALLERY_DL).isNotEmpty()

    /** gallery-dl's own pause between Instagram requests is 6 to 12 s, random. */
    private const val INSTAGRAM_MIN_SLEEP = 12.0

    /**
     * The request delay from Settings. For Instagram a shorter one is ignored: passing it replaced
     * gallery-dl's own 6-12 s with a steady 1 s, which looks like a bot.
     */
    private fun pacing(url: String, options: DownloadOptions): List<String> {
        val seconds = options.requestSleepSeconds
        if (PlatformResolver.resolve(url) == Platform.INSTAGRAM) {
            // gallery-dl's Chrome headers say "Windows"; its default user agent on Android says Linux.
            val browser = listOf("-o", "extractor.instagram.browser=chrome:windows")
            return if (seconds > INSTAGRAM_MIN_SLEEP) browser + listOf("--sleep-request", trim(seconds)) else browser
        }
        return if (seconds > 0 && !templateOnly(options)) listOf("--sleep-request", trim(seconds)) else emptyList()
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
    private val ABSOLUTE_PATH = Regex("""^(/|\\\\|[A-Za-z]:[\\/])""")

    sealed interface Line {
        data class Downloaded(val path: String) : Line
        data class Skipped(val path: String) : Line
        data class Log(val text: String) : Line
    }

    fun parse(stream: String, line: String): Line {
        val text = line.trimEnd()
        if (stream == "out") {
            if (text.startsWith("# ")) return Line.Skipped(text.removePrefix("# "))
            if (ABSOLUTE_PATH.containsMatchIn(text)) return Line.Downloaded(text)
        }
        return Line.Log(text)
    }
}
