package com.alo.downloader.engine.ytdlp

/** Result of one yt-dlp run. [out] is only filled when asked for (e.g. --dump-single-json). */
data class YtDlpResponse(val exitCode: Int, val out: String, val err: String, val canceled: Boolean)

/** Called from Python (alo_ytdlp.py); method names and types must match it. */
interface YtDlpCallback {
    /** One line of yt-dlp's output; [stream] is "out" or "err". */
    fun onLine(stream: String, line: String)

    /** From yt-dlp's progress hook; -1 means unknown. Speed is in bytes per second. */
    fun onProgress(percent: Double, etaSeconds: Long, speed: Double)
}
