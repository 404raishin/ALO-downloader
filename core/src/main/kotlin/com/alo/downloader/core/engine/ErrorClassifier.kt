package com.alo.downloader.core.engine

import com.alo.downloader.core.model.DownloadError
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.ErrorLog
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform

/**
 * Turns raw engine output (yt-dlp / gallery-dl stderr, HTTP errors) into a [FailureReason]
 * the UI can explain and offer a fix for.
 */
object ErrorClassifier {

    private val rules: List<Pair<FailureReason, List<Regex>>> = listOf(
        FailureReason.CANCELED to listOf(
            rx("""\bcancel(l)?ed\b"""), rx("""KeyboardInterrupt"""), rx("""\binterrupted\b"""),
        ),
        FailureReason.ACCOUNT_CHECK to listOf(
            rx("""checkpoint_required"""), rx("""challenge_required"""), rx("""redirect(ed)? to (the )?challenge"""),
        ),
        FailureReason.RATE_LIMITED to listOf(
            rx("""\b429\b"""), rx("""too many requests"""), rx("""rate[- ]?limit"""),
            rx("""please wait a few minutes"""), rx("""temporarily (blocked|locked)"""),
            rx("""try again later"""), rx("""FLOOD_WAIT"""), rx("""feedback_required"""),
        ),
        FailureReason.LOGIN_REQUIRED to listOf(
            rx("""sign in to confirm"""), rx("""login required"""), rx("""log ?in to"""),
            rx("""requires? (authentication|login|an account|cookies)"""), rx("""use --cookies"""),
            rx("""--cookies-from-browser"""), rx("""\b401\b"""), rx("""unauthori[sz]ed"""),
            rx("""AuthorizationError"""), rx("""AuthRequired"""), rx("""not logged in"""),
            rx("""login_required"""), rx("""age[- ]restricted"""),
            rx("""confirm your age"""), rx("""inappropriate for some users"""),
            rx("""you need to log in"""), rx("""could not authenticate you"""), rx("""invalid 'PHPSESSID' cookie"""), rx("""members[- ]only"""), rx("""join this channel"""),
            rx("""AuthenticationError"""), rx("""sensitive content"""), rx("""NSFW"""),
            // Instagram sends anonymous requests to its login page instead of the post.
            // A login it no longer accepts is sent to the home page instead (seen Dec 21).
            rx("""redirect(ed)? to (the )?(login|home) page"""), rx("""redirect(ed)? to (the )?login"""), rx("""/accounts/login"""),
            // X answers an anonymous request for a post it only shows to signed-in users (for
            // example sensitive media) with an empty result; gallery-dl reports it as
            // "[twitter][error] 'Unavailable'" or "Tweet unavailable ('NsfwLoggedOut')".
            rx("""\[twitter\]\[error\] '(Unavailable|Nsfw\w*|Protected)'"""),
            rx("""tweet unavailable \('(Nsfw\w*|Protected)'\)"""),
        ),
        // Checked before PRIVATE_CONTENT: these sites answer "403 Forbidden" to clients that
        // don't look like a browser, which is not about the content being private.
        FailureReason.SITE_BLOCKED to listOf(
            rx("""anti-bot challenge"""), rx("""cloudflare"""), rx("""--impersonate"""),
            rx("""captcha"""), rx("""just a moment\.\.\."""),
        ),
        FailureReason.PRIVATE_CONTENT to listOf(
            rx("""private (video|account|profile|post|channel|playlist)"""), rx("""this (video|account|post) is private"""),
            rx("""\b403\b"""), rx("""forbidden"""), rx("""CHANNEL_PRIVATE"""), rx("""CHAT_ACCESS_REQUIRED"""),
            rx("""you (do not|don't) have (access|permission)"""),
        ),
        FailureReason.GEO_BLOCKED to listOf(
            rx("""not (made )?available in your (country|region|location)"""), rx("""geo[- ]?restrict"""),
            rx("""blocked in your country"""),
        ),
        FailureReason.NOT_FOUND to listOf(
            rx("""\b404\b"""), rx("""not found"""), rx("""does not exist"""), rx("""video unavailable"""),
            rx("""has been removed"""), rx("""no longer available"""), rx("""content isn't available"""),
            rx("""NotFoundError"""), rx("""MESSAGE_ID_INVALID"""), rx("""USERNAME_NOT_OCCUPIED"""),
            rx("""account (has been )?(terminated|suspended)"""),
        ),
        FailureReason.STORAGE to listOf(
            rx("""no space left"""), rx("""ENOSPC"""), rx("""disk full"""), rx("""read-only file system"""),
            rx("""permission denied"""),
            // Windows: access denied, file in use, disk full. Its words come in the user's language.
            rx("""WinError (5|32|39|112)\b"""),
        ),
        FailureReason.NO_MEDIA to listOf(
            rx("""no video (could be )?found"""), rx("""there'?s no video"""), rx("""no media found"""),
            rx("""NoSuchMedia"""), rx("""no (video|audio) formats? found"""), rx("""requested format is not available"""),
            rx("""does not contain (any )?(video|media)"""), rx("""no downloadable media"""),
        ),
        FailureReason.UNSUPPORTED_URL to listOf(
            rx("""unsupported url"""), rx("""no suitable extractor"""), rx("""NoExtractorError"""),
            rx("""is not a valid url"""), rx("""no extractor found"""),
        ),
        FailureReason.NETWORK to listOf(
            rx("""unable to download (webpage|json|video data)"""), rx("""connection (reset|refused|aborted)"""),
            rx("""timed? ?out"""), rx("""temporary failure in name resolution"""), rx("""network is unreachable"""),
            rx("""failed to resolve"""), rx("""SSLError"""), rx("""\bSSL\b"""), rx("""ConnectionError"""),
            rx("""UnknownHostException"""), rx("""Remote end closed connection"""), rx("""HTTP Error 5\d\d"""),
            rx("""IncompleteRead"""), rx("""getaddrinfo failed"""), rx("""WinError 10(05|06)\d\b"""),
        ),
        FailureReason.ENGINE_UNAVAILABLE to listOf(
            rx("""failed to initiali[sz]e"""), rx("""python (is )?not (started|available)"""),
            rx("""ModuleNotFoundError"""), rx("""engine (is )?not available"""),
        ),
    )

    private fun rx(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

    /**
     * @param hasCookies whether cookies were passed to the engine. A login error despite
     *   cookies means they are stale, which gets its own reason so the UI can say so.
     */
    fun classify(rawOutput: String, hasCookies: Boolean = false): FailureReason {
        val output = withoutPythonWarnings(rawOutput)
        // Look at error lines first, they carry the real cause; fall back to everything.
        // Warnings are left out: yt-dlp's warnings often say "if you encounter errors".
        val errorLines = output.lineSequence()
            .filter { !isWarning(it) && (it.contains("error", ignoreCase = true) || it.contains("exception", ignoreCase = true)) }
            .joinToString("\n")
        // yt-dlp says this about any Instagram page without data. With a login it is the post, not the
        // account; ALO must not call the login expired or hold the queue over it.
        if (INSTAGRAM_EMPTY.containsMatchIn(errorLines)) return if (hasCookies) FailureReason.NOT_FOUND else FailureReason.LOGIN_REQUIRED
        var reason = match(errorLines) ?: match(output) ?: FailureReason.UNKNOWN
        // yt-dlp warns when a site wants a browser-like client and none is bundled; the
        // failure that follows (usually HTTP 403) comes from that, not from the content.
        if (reason in blockedLooksLike && needsImpersonation(output)) reason = FailureReason.SITE_BLOCKED
        return if (reason == FailureReason.LOGIN_REQUIRED && hasCookies) FailureReason.COOKIE_EXPIRED else reason
    }

    private val invalidLogin = mapOf(
        Platform.YOUTUBE to rx("""provided YouTube account cookies are no longer valid"""),
        Platform.INSTAGRAM to rx("""provided Instagram account cookies are no longer valid"""),
        Platform.X to rx("""could not authenticate you"""),
        Platform.PIXIV to rx("""invalid 'PHPSESSID' cookie"""),
    )

    /** Other lines hold titles and file names, which can say anything. */
    private val messageLine = rx("""^\s*((WARNING|ERROR):|\[[^\]]+]\[(warning|error)])""")

    /**
     * True when the engine said that the saved login itself is dead. [FailureReason.COOKIE_EXPIRED]
     * alone does not prove that: members-only and age-limited posts give it too.
     */
    fun saysLoginInvalid(platform: Platform, output: String): Boolean {
        val pattern = invalidLogin[platform] ?: return false
        return output.lineSequence().any { messageLine.containsMatchIn(it) && pattern.containsMatchIn(it) }
    }

    private val blockedLooksLike = setOf(
        FailureReason.PRIVATE_CONTENT, FailureReason.NETWORK, FailureReason.NO_MEDIA,
        FailureReason.UNSUPPORTED_URL, FailureReason.UNKNOWN,
    )

    private val impersonationMissing = listOf(
        rx("""no impersonate target is available"""), rx("""impersonate target .* is not available"""),
    )

    /** True when yt-dlp said the site needs impersonation and this build can't do it. */
    fun needsImpersonation(output: String): Boolean = impersonationMissing.any { it.containsMatchIn(output) }

    private val INSTAGRAM_EMPTY = rx("""requested content is not available, rate-limit reached or login required""")

    private val pythonWarning = Regex("""^\S.*:\d+: \w*Warning: """)

    /**
     * Drops Python's own warnings ("file.py:12: DeprecationWarning: ssl.OP_NO_SSL… is deprecated")
     * and the source line printed under each: their wording ("ssl") was read as a network error.
     */
    private fun withoutPythonWarnings(output: String): String {
        var sourceLineNext = false
        return output.lineSequence().filter { line ->
            val warning = pythonWarning.containsMatchIn(line)
            val drop = warning || (sourceLineNext && line.startsWith("  "))
            sourceLineNext = warning
            !drop
        }.joinToString("\n")
    }

    private fun isWarning(line: String) = line.trimStart().startsWith("WARNING", ignoreCase = true)

    private fun match(text: String): FailureReason? {
        if (text.isBlank()) return null
        return rules.firstOrNull { (_, patterns) -> patterns.any { it.containsMatchIn(text) } }?.first
    }

    /** Builds a [DownloadError] with a short, readable message out of a noisy log. */
    fun toError(output: String, engine: EngineType, hasCookies: Boolean = false): DownloadError =
        DownloadError(classify(output, hasCookies), summarize(output), engine, ErrorLog.cap(output))

    fun summarize(output: String, maxLength: Int = 400): String {
        val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val errors = lines.filter { !isWarning(it) && it.contains("error", ignoreCase = true) }
        val picked = (errors.ifEmpty { lines }).takeLast(3).joinToString("\n")
        return if (picked.length > maxLength) picked.take(maxLength) + "…" else picked
    }
}
