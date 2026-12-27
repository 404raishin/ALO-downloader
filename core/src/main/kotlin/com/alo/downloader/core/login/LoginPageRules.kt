package com.alo.downloader.core.login

import java.net.URI
import java.net.URLDecoder

/** What went wrong on a login page, so the screen can say it instead of staying blank. */
enum class LoginProblem { RATE_LIMITED, BLOCKED, SERVER_ERROR, HTTP_ERROR, NETWORK, BLANK, GOOGLE_SIGN_IN }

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

    /**
     * True when a login page for another site (X, TikTok, Pinterest...) sends the built-in
     * browser to Google's sign-in. Google refuses sign-in inside an app's built-in browser
     * (it answers "disallowed_useragent" or shows nothing), so "Sign in with Google" on such
     * a site can never finish here. YouTube's own login is Google's page and is left alone.
     */
    fun isGoogleSignInFromOtherSite(url: String, platformDomains: List<String>): Boolean {
        if (platformDomains.any { it == "youtube.com" || it == "google.com" }) return false
        val host = runCatching { URI(url).host }.getOrNull()?.lowercase() ?: return false
        return host == "accounts.google.com" || host.endsWith(".accounts.google.com")
    }

    private val SIGN_IN_STEP = Regex("""/(challenge|checkpoint|two_factor|two_step|auth_platform|accounts/login)""")

    /** A page that belongs to signing in: a cookie already there does not mean it is done. */
    fun stillSigningIn(url: String?): Boolean = url != null && SIGN_IN_STEP.containsMatchIn(url.substringBefore('?'))
}
