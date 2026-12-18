package com.alo.downloader.core.engine

import com.alo.downloader.core.model.FailureReason

/** One row of `yt-dlp --list-impersonate-targets`. */
data class ImpersonateTarget(
    /** Lower case browser name: chrome, safari, firefox, edge, tor. */
    val client: String,
    /** Browser version, empty in the rows yt-dlp adds for targets it cannot use. */
    val version: String,
    /** Operating system with its version, e.g. "android-14", or empty. */
    val os: String,
    /** What provides the target, e.g. "curl_cffi". */
    val source: String,
    /** False for the "(unavailable)" rows, shown when the dependency is missing. */
    val available: Boolean,
)

/**
 * Browser impersonation (yt-dlp's `--impersonate`, backed by curl_cffi). Some sites, often
 * behind Cloudflare, only answer clients whose TLS and HTTP fingerprint looks like a real
 * browser. ALO bundles curl_cffi in its arm64 builds; these helpers read what yt-dlp offers
 * and decide when a failed attempt is worth repeating as a browser.
 */
object Impersonation {
    /** The target ALO asks for: any Chrome version yt-dlp's curl_cffi supports. */
    const val TARGET = "chrome"

    /** Progress line announcing the second attempt (shown on the task card, checked by tests). */
    const val RETRY_LINE = "[ALO] The site blocked the download, retrying as a browser"

    private val ANSI = Regex("""\u001B\[[0-9;]*[A-Za-z]""")
    private val COLUMNS = Regex("""\s{2,}""")
    private val SEPARATOR = Regex("""^-{3,}$""")
    private val GENERIC_HINT = Regex("""generic:impersonate""", RegexOption.IGNORE_CASE)

    /** Reads the table printed by `yt-dlp --list-impersonate-targets` (stdout). */
    fun parseTargets(output: String): List<ImpersonateTarget> {
        val lines = output.lineSequence().map { it.replace(ANSI, "").trim() }.toList()
        val start = lines.indexOfFirst { SEPARATOR.matches(it) }
        if (start < 0) return emptyList()
        return lines.drop(start + 1).mapNotNull { line ->
            val cells = line.split(COLUMNS)
            if (cells.size < 3) return@mapNotNull null
            val (client, os, source) = cells
            ImpersonateTarget(
                client = client.substringBefore('-').lowercase(),
                version = client.substringAfter('-', ""),
                os = os.takeIf { it != "-" }?.lowercase().orEmpty(),
                source = source.substringBefore(' ').substringBefore('>').substringBefore('<'),
                available = "(unavailable)" !in source,
            )
        }
    }

    /** True when [targets] can serve [TARGET]. */
    fun canImpersonate(targets: List<ImpersonateTarget>): Boolean =
        targets.any { it.available && it.client == TARGET }

    /** True when [args] already ask yt-dlp to impersonate a browser. */
    fun alreadyImpersonating(args: List<String>): Boolean =
        args.any { it == "--impersonate" || it.startsWith("--impersonate=") || GENERIC_HINT.containsMatchIn(it) }

    /**
     * Extra yt-dlp options for a second attempt that poses as a browser, or null when the
     * failure in [output] is not one impersonation can fix, or [firstArgs] already
     * impersonated. Only failures the classifier calls [FailureReason.SITE_BLOCKED] qualify:
     * yt-dlp saying no impersonate target is available, or a Cloudflare / anti-bot 403.
     * The caller checks that curl_cffi is usable first.
     */
    fun retryArgs(output: String, firstArgs: List<String> = emptyList()): List<String>? {
        if (alreadyImpersonating(firstArgs)) return null
        if (ErrorClassifier.classify(output) != FailureReason.SITE_BLOCKED) return null
        val args = mutableListOf("--impersonate", TARGET)
        // yt-dlp's generic extractor only impersonates for its webpage request when asked to.
        if (GENERIC_HINT.containsMatchIn(output)) args += listOf("--extractor-args", "generic:impersonate")
        return args
    }
}
