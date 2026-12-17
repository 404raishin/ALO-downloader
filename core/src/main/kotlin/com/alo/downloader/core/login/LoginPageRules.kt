package com.alo.downloader.core.login

import java.net.URLDecoder

/** What went wrong on a login page, so the screen can say it instead of staying blank. */
enum class LoginProblem { RATE_LIMITED, BLOCKED, SERVER_ERROR, HTTP_ERROR, NETWORK, BLANK }

object LoginPageRules {
    /** A page with less visible text than this and no input field counts as blank. */
    const val BLANK_TEXT_LIMIT = 20

    fun problemForStatus(status: Int): LoginProblem? = when {
        status == 429 -> LoginProblem.RATE_LIMITED
        status == 401 || status == 403 -> LoginProblem.BLOCKED
        status >= 500 -> LoginProblem.SERVER_ERROR
        status >= 400 -> LoginProblem.HTTP_ERROR
        else -> null
    }

    fun looksBlank(visibleTextLength: Int, inputCount: Int): Boolean =
        inputCount == 0 && visibleTextLength < BLANK_TEXT_LIMIT

    /**
     * The web page a site wants opened when its `intent://` link can't open an app, as
     * Chrome does it. A WebView can't follow `intent://` itself, so without this the page
     * just stays where it was, often blank.
     */
    fun intentFallbackUrl(uri: String): String? {
        if (!uri.startsWith("intent:", ignoreCase = true)) return null
        val extras = uri.substringAfter("#Intent;", "").substringBefore(";end")
        val raw = extras.split(';').firstOrNull { it.startsWith("S.browser_fallback_url=") }
            ?.substringAfter('=') ?: return null
        val url = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrNull() ?: return null
        return url.takeIf { it.startsWith("https://") || it.startsWith("http://") }
    }
}
