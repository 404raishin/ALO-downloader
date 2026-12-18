package com.alo.downloader.core.engine

import com.alo.downloader.core.media.MediaInfo
import com.alo.downloader.core.model.Platform
import java.net.URI

/**
 * "Play to find qualities": some sites only load their quality list (an HLS `.m3u8` or DASH
 * `.mpd` master manifest) once the video starts playing, so yt-dlp reading the page sees a
 * single low-resolution file. The app plays the page in a hidden browser, records the manifest
 * requests, and downloads a manifest instead of the page when it offers a higher resolution.
 *
 * This object holds the pure decisions; the browser part lives in the app module.
 */
object PlayCapture {
    /** Shown on the task card while the hidden browser plays the page. */
    const val PROGRESS_LINE = "[ALO] Playing the video in a hidden browser to find all qualities"

    /** Shown when the manifest download failed and the page itself is downloaded instead. */
    const val FALLBACK_LINE = "[ALO] Downloading the higher quality failed, downloading the page's own video instead"

    /** A page that already offers this height gains nothing from playing it. */
    const val ENOUGH_HEIGHT = 2160

    /** At most this many captured manifests are probed with yt-dlp. */
    const val MAX_PROBES = 3

    private val MANIFEST_PATH = Regex("""\.(m3u8|mpd)$""", RegexOption.IGNORE_CASE)
    private val MASTER_NAME = Regex("""(master|playlist|manifest|index|main)[^/]*\.(m3u8|mpd)$""", RegexOption.IGNORE_CASE)

    private val DIRECT_MEDIA_PATH = Regex(
        """\.(mp4|m4v|mov|webm|mkv|avi|flv|ts|m3u8|mpd|mp3|m4a|aac|ogg|opus|wav|flac|jpe?g|png|gif|webp)$""",
        RegexOption.IGNORE_CASE,
    )

    /** A link straight to a media file: nothing to play, yt-dlp downloads it as it is. */
    fun isDirectMedia(url: String): Boolean {
        val path = runCatching { URI(url).rawPath }.getOrNull() ?: return false
        return DIRECT_MEDIA_PATH.containsMatchIn(path)
    }

    /** True for an http(s) URL whose path ends in .m3u8 or .mpd (query and fragment ignored). */
    fun isManifestUrl(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return false
        val path = uri.rawPath ?: return false
        return MANIFEST_PATH.containsMatchIn(path)
    }

    /**
     * The manifests worth probing, best guess first: duplicates dropped, names that usually mean a
     * master list (master, playlist, manifest, index) ahead of the rest, otherwise in request order
     * (players fetch the master before the variant they start on).
     */
    fun candidates(urls: List<String>, limit: Int = MAX_PROBES): List<String> {
        val unique = urls.filter(::isManifestUrl).distinct()
        val (masters, others) = unique.partition { url ->
            val path = runCatching { URI(url).rawPath }.getOrNull().orEmpty()
            MASTER_NAME.containsMatchIn(path)
        }
        return (masters + others).take(limit)
    }

    /** Distinct video heights in [info], lowest first. */
    fun heights(info: MediaInfo?): List<Int> =
        info?.formats.orEmpty().filter { !it.isAudioOnly }.mapNotNull { it.height }.filter { it > 0 }.distinct().sorted()

    /** Use the captured manifest only when it beats the best height the page itself offers. */
    fun shouldUse(pageHeights: List<Int>, capturedHeights: List<Int>): Boolean =
        (capturedHeights.maxOrNull() ?: 0) > (pageHeights.maxOrNull() ?: 0)

    /** Worth playing at all: the page has nothing at [ENOUGH_HEIGHT] or above. */
    fun worthPlaying(pageHeights: List<Int>): Boolean = (pageHeights.maxOrNull() ?: 0) < ENOUGH_HEIGHT

    /**
     * Whether a download may be rerouted. Only general websites (the extractors for named sites
     * already know their qualities), only video, and only when the user has not chosen a specific
     * format or a set of items.
     */
    fun eligible(platform: Platform, audioOnly: Boolean, formatId: String?, hasItemSelection: Boolean, url: String = ""): Boolean =
        platform == Platform.GENERIC && !audioOnly && formatId.isNullOrBlank() && !hasItemSelection && !isDirectMedia(url)

    /**
     * The one line the user sees (and can copy) about what was found. No URLs, so it is safe to
     * paste anywhere.
     */
    fun summary(pageHeights: List<Int>, capturedHeights: List<Int>?, used: Boolean): String = buildString {
        append("[ALO] Qualities found. Page: ")
        append(describe(pageHeights))
        append(". After playing in the browser: ")
        append(
            when {
                capturedHeights == null -> "not tried (the page already has 4K)"
                capturedHeights.isEmpty() -> "no quality list found"
                else -> describe(capturedHeights)
            },
        )
        append(". ")
        val best = if (used) capturedHeights?.maxOrNull() else pageHeights.maxOrNull()
        append(
            when {
                used -> "Downloading the best from the browser: ${best}p."
                best != null -> "Downloading the best from the page: ${best}p."
                else -> "Downloading what the page offers."
            },
        )
    }

    private fun describe(heights: List<Int>): String =
        if (heights.isEmpty()) "no resolution listed" else heights.sorted().joinToString(", ") { "${it}p" }

    /** Request headers a manifest usually needs: the page as Referer and its origin. */
    fun headerArgs(pageUrl: String): List<String> {
        val uri = runCatching { URI(pageUrl) }.getOrNull()
        val origin = uri?.let { u -> u.scheme?.let { s -> u.host?.let { h -> "$s://$h" + if (u.port > 0) ":${u.port}" else "" } } }
        return listOf("--referer", pageUrl) + (origin?.let { listOf("--add-headers", "Origin:$it") } ?: emptyList())
    }

    /**
     * yt-dlp arguments that name the download after the page instead of the manifest file
     * ("master.m3u8" would otherwise become the title).
     */
    fun titleArgs(title: String?): List<String> {
        val clean = title?.replace("\\", "/")?.replace(Regex("""\s+"""), " ")?.trim()?.take(200)
        if (clean.isNullOrEmpty()) return emptyList()
        // yt-dlp reads a bare word as a field name, so give it as the default of a missing field.
        val from = if (Regex("""[a-zA-Z_]+""").matches(clean)) {
            "%(alo_page_title|$clean)s"
        } else {
            clean.replace("%", "%%").replace(":", "\\:")
        }
        return listOf("--parse-metadata", "pre_process:$from:%(title)s")
    }
}
