package com.alo.downloader.core.engine

/** What yt-dlp is doing, read from its output lines. */
enum class EngineStage {
    /** Fetching the page, API responses or the player. */
    EXTRACTING,

    /** Running YouTube's JS challenges through the bundled JS runtime; slow on phones. */
    SOLVING_CHALLENGES,
    DOWNLOADING,
    MERGING,
    POST_PROCESSING,
}

/** Reads progress and the current stage from yt-dlp's `--newline` output. */
object YtDlpOutput {
    private val PERCENT = Regex("""^\[download]\s+(\d+(?:\.\d+)?)%""")
    private val ITEM = Regex("""^\[download] Downloading item \d+ of (\d+)""")
    private val TAG = Regex("""^\[([A-Za-z0-9_:+-]+)]""")
    private val ETA = Regex("""\bETA\s+(?:(\d+):)?(\d+):(\d{2})\b""")
    private val SPEED_UNITS = listOf("B", "KiB", "MiB", "GiB", "TiB")
    private val POST_PROCESSORS = setOf(
        "ExtractAudio", "EmbedThumbnail", "EmbedSubtitle", "Metadata", "ThumbnailsConvertor",
        "SubtitlesConvertor", "VideoConvertor", "VideoRemuxer", "FixupM3u8", "FixupM4a",
        "FixupStretched", "FixupTimestamp", "FixupDuration", "FixupDuplicateMoov", "SponsorBlock",
        "ModifyChapters", "SplitChapters", "MoveFiles", "Exec",
    )

    /** Download percentage of a `[download]` line, also when its ETA is `Unknown`. */
    fun percent(line: String): Float? =
        PERCENT.find(line.trim())?.groupValues?.get(1)?.toFloatOrNull()?.coerceIn(0f, 100f)

    /** How many items yt-dlp will take, from "[download] Downloading item 3 of 50". */
    fun playlistTotal(line: String): Int? = ITEM.find(line.trim())?.groupValues?.get(1)?.toIntOrNull()

    /** Seconds left from a `[download] … ETA mm:ss` or `ETA h:mm:ss` line; null for `ETA Unknown`. */
    fun etaSeconds(line: String): Long? {
        if (!line.trimStart().startsWith("[download]")) return null
        val m = ETA.find(line) ?: return null
        val (h, min, s) = m.destructured
        return (h.toLongOrNull() ?: 0) * 3600 + min.toLong() * 60 + s.toLong()
    }

    /** Bytes per second as yt-dlp prints it, e.g. "1.50MiB/s". */
    fun formatSpeed(bytesPerSecond: Double): String {
        var value = bytesPerSecond.coerceAtLeast(0.0)
        var unit = 0
        while (value >= 1024 && unit < SPEED_UNITS.lastIndex) {
            value /= 1024
            unit++
        }
        return String.format(java.util.Locale.ROOT, "%.2f%s/s", value, SPEED_UNITS[unit])
    }

    fun stage(line: String): EngineStage? {
        val text = line.trim()
        if ("Solving JS challenges" in text) return EngineStage.SOLVING_CHALLENGES
        val tag = TAG.find(text)?.groupValues?.get(1) ?: return null
        return when {
            tag == "download" -> EngineStage.DOWNLOADING
            tag == "Merger" -> EngineStage.MERGING
            tag in POST_PROCESSORS -> EngineStage.POST_PROCESSING
            tag == "info" || tag == "debug" -> null
            else -> EngineStage.EXTRACTING
        }
    }
}
