package com.alo.downloader.core.engine

import com.alo.downloader.core.model.DownloadError
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.model.Platform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ErrorClassifierTest {

    @Test
    fun `youtube bot check needs login`() {
        val out = "ERROR: [youtube] abc: Sign in to confirm you're not a bot. Use --cookies-from-browser or --cookies"
        assertEquals(FailureReason.LOGIN_REQUIRED, ErrorClassifier.classify(out))
    }

    @Test
    fun `instagram login redirect needs login`() {
        val out = "[instagram][error] HTTP redirect to login page (https://www.instagram.com/accounts/login/)"
        assertEquals(FailureReason.LOGIN_REQUIRED, ErrorClassifier.classify(out))
        assertEquals(FailureReason.COOKIE_EXPIRED, ErrorClassifier.classify(out, hasCookies = true))
    }

    @Test
    fun `x post shown only to signed-in users needs login, not network or no media`() {
        // What ALO showed for such posts: yt-dlp failed first, then gallery-dl.
        val ytDlp = DownloadError(
            ErrorClassifier.classify("ERROR: [twitter] 1990000000000000000: No video could be found in this tweet"),
            "no video", EngineType.YT_DLP,
        )
        val galleryDl = DownloadError(
            ErrorClassifier.classify("[twitter][error] 'Unavailable'"), "'Unavailable'", EngineType.GALLERY_DL,
        )
        assertEquals(FailureReason.LOGIN_REQUIRED, galleryDl.reason)
        assertEquals(FailureReason.LOGIN_REQUIRED, DownloadError.mostRelevant(listOf(ytDlp, galleryDl))!!.reason)
        // With X cookies already passed, the login has run out.
        assertEquals(FailureReason.COOKIE_EXPIRED, ErrorClassifier.classify("[twitter][error] 'Unavailable'", hasCookies = true))
        assertEquals(FailureReason.LOGIN_REQUIRED, ErrorClassifier.classify("[twitter][error] Tweet unavailable ('NsfwLoggedOut')"))
        assertEquals(FailureReason.LOGIN_REQUIRED, ErrorClassifier.classify("[twitter][error] 'NsfwViewerHasNoStatedAge'"))
        // Other sites' "unavailable" keeps its old meaning.
        assertEquals(FailureReason.NOT_FOUND, ErrorClassifier.classify("ERROR: [youtube] abc: Video unavailable"))
    }

    @Test
    fun `login error with cookies means cookies expired`() {
        val out = "ERROR: [Instagram] xyz: Requested content is not available, rate-limit reached or login required"
        // yt-dlp's catch-all for an empty Instagram page says nothing about the account.
        assertEquals(FailureReason.NOT_FOUND, ErrorClassifier.classify(out, hasCookies = true))
        assertEquals(FailureReason.LOGIN_REQUIRED, ErrorClassifier.classify(out))
        val login = "[instagram][error] AuthorizationError: Login required"
        assertEquals(FailureReason.COOKIE_EXPIRED, ErrorClassifier.classify(login, hasCookies = true))
    }

    @Test
    fun `http 429 is rate limited`() {
        assertEquals(FailureReason.RATE_LIMITED, ErrorClassifier.classify("ERROR: HTTP Error 429: Too Many Requests"))
    }

    @Test
    fun `unsupported url`() {
        assertEquals(FailureReason.UNSUPPORTED_URL, ErrorClassifier.classify("ERROR: Unsupported URL: https://example.com/x"))
        assertEquals(FailureReason.UNSUPPORTED_URL, ErrorClassifier.classify("[error] No suitable extractor found for 'https://a.b'"))
    }

    @Test
    fun `no video in tweet`() {
        assertEquals(FailureReason.NO_MEDIA, ErrorClassifier.classify("ERROR: [twitter] 123: No video could be found in this tweet"))
    }

    @Test
    fun `not found and network`() {
        assertEquals(FailureReason.NOT_FOUND, ErrorClassifier.classify("ERROR: [youtube] id: Video unavailable"))
        assertEquals(FailureReason.NETWORK, ErrorClassifier.classify("ERROR: Unable to download webpage: <urlopen error [Errno 7] Temporary failure in name resolution>"))
    }

    @Test
    fun `unknown output`() {
        assertEquals(FailureReason.UNKNOWN, ErrorClassifier.classify("something odd happened"))
        assertEquals(FailureReason.UNKNOWN, ErrorClassifier.classify(""))
    }

    @Test
    fun `most relevant error prefers login`() {
        val errors = listOf(
            DownloadError(FailureReason.UNSUPPORTED_URL, "a", EngineType.GALLERY_DL),
            DownloadError(FailureReason.LOGIN_REQUIRED, "b", EngineType.YT_DLP),
            DownloadError(FailureReason.NETWORK, "c", EngineType.YT_DLP),
        )
        assertEquals(FailureReason.LOGIN_REQUIRED, DownloadError.mostRelevant(errors)?.reason)
    }

    @Test
    fun `summary keeps error lines`() {
        val out = "[info] foo\n[download] 10%\nERROR: boom\n"
        assertEquals("ERROR: boom", ErrorClassifier.summarize(out))
    }

    @Test
    fun `403 after the impersonation warning is a blocked site, not private content`() {
        val out = """
            WARNING: [PornHub] The extractor is attempting impersonation, but no impersonate target is available. If you encounter errors, then see https://github.com/yt-dlp/yt-dlp#impersonation for information on installing the required dependencies
            ERROR: [PornHub] abc: Unable to download webpage: HTTP Error 403: Forbidden (caused by <HTTPError 403: Forbidden>)
        """.trimIndent()
        assertEquals(FailureReason.SITE_BLOCKED, ErrorClassifier.classify(out))
        assertEquals(false, FailureReason.SITE_BLOCKED.needsLogin)
        // The shown message is the real error, not the warning.
        assertEquals(true, ErrorClassifier.summarize(out).startsWith("ERROR: [PornHub] abc"))
    }

    @Test
    fun `cloudflare challenge is a blocked site`() {
        val out = "ERROR: [generic] Got HTTP Error 403 caused by Cloudflare anti-bot challenge; try again with --impersonate=chrome"
        assertEquals(FailureReason.SITE_BLOCKED, ErrorClassifier.classify(out))
    }

    @Test
    fun `impersonation warning does not hide a real login or not found error`() {
        val warn = "WARNING: [x] The extractor is attempting impersonation, but no impersonate target is available. If you encounter errors, see the docs\n"
        assertEquals(FailureReason.LOGIN_REQUIRED, ErrorClassifier.classify(warn + "ERROR: [x] abc: This video requires login"))
        assertEquals(FailureReason.NOT_FOUND, ErrorClassifier.classify(warn + "ERROR: [x] abc: HTTP Error 404: Not Found"))
    }

    @Test
    fun `plain 403 without the warning stays private`() {
        assertEquals(FailureReason.PRIVATE_CONTENT, ErrorClassifier.classify("ERROR: [x] abc: HTTP Error 403: Forbidden"))
    }

    @Test
    fun `an Instagram login sent to the home page is an expired login, not a network error`() {
        // Python's warning about ssl options is printed before gallery-dl's own error.
        val out = """
            /data/user/0/app/gallery_dl/extractor/common.py:612: DeprecationWarning: ssl.OP_NO_SSL*/ssl.OP_NO_TLS* options are deprecated
              ctx.options |= ssl_options
            [instagram][error] HTTP redirect to home page (https://www.instagram.com/)
        """.trimIndent()
        assertEquals(FailureReason.COOKIE_EXPIRED, ErrorClassifier.classify(out, hasCookies = true))
        assertEquals(FailureReason.LOGIN_REQUIRED, ErrorClassifier.classify(out))
    }

    @Test
    fun `python warnings alone say nothing about the failure`() {
        val out = "/x/common.py:1: DeprecationWarning: ssl.OP_NO_SSL* options are deprecated\n  a |= ssl.OP_NO_SSLv2"
        assertEquals(FailureReason.UNKNOWN, ErrorClassifier.classify(out))
        assertEquals(FailureReason.NETWORK, ErrorClassifier.classify("ERROR: [ssl] SSLError: handshake failure"))
    }

    @Test
    fun `Instagram's own checks are told apart from a missing login`() {
        val page = "[instagram][error] HTTP redirect to challenge page (https://www.instagram.com/challenge/)"
        assertEquals(FailureReason.ACCOUNT_CHECK, ErrorClassifier.classify(page, hasCookies = true))
        assertEquals(FailureReason.ACCOUNT_CHECK, ErrorClassifier.classify("ERROR: checkpoint_required", hasCookies = true))
    }

    private val deadLogins = mapOf(
        Platform.YOUTUBE to "WARNING: [youtube] The provided YouTube account cookies are no longer valid. They have likely been rotated in the browser as a security measure.",
        Platform.INSTAGRAM to "WARNING: [Instagram] The provided Instagram account cookies are no longer valid",
        Platform.X to "ERROR: [twitter] 1: Error(s) while querying API: Could not authenticate you",
        Platform.PIXIV to "[pixiv][error] Invalid 'PHPSESSID' cookie",
    )

    @Test
    fun `a dead login is recognised only from the site's own message`() {
        deadLogins.forEach { (platform, line) -> assertTrue("$platform", ErrorClassifier.saysLoginInvalid(platform, "first line\n$line")) }
        assertTrue(ErrorClassifier.saysLoginInvalid(Platform.X, "[twitter][error] AbortExtraction: 'Could not authenticate you'"))
        assertFalse(ErrorClassifier.saysLoginInvalid(Platform.TIKTOK, deadLogins.values.joinToString("\n")))
    }

    @Test
    fun `errors about one post never mean a dead login`() {
        listOf(
            "ERROR: [youtube] a: Join this channel to get access to members-only content",
            "ERROR: [youtube] a: Sign in to confirm your age. This video may be inappropriate for some users",
            "ERROR: [youtube] a: Sign in to confirm you\u2019re not a bot",
            "[download] Destination: /w/The provided YouTube account cookies are no longer valid.mp4",
        ).forEach { assertFalse(it, ErrorClassifier.saysLoginInvalid(Platform.YOUTUBE, it)) }
        assertFalse(ErrorClassifier.saysLoginInvalid(Platform.X, "[twitter][error] 'NsfwLoggedOut'"))
        assertFalse(ErrorClassifier.saysLoginInvalid(Platform.PIXIV, "[pixiv][warning] 1: 'My pixiv' locked"))
    }

    @Test
    fun `a refused X or Pixiv login asks for a new one`() {
        listOf(Platform.X, Platform.PIXIV).forEach {
            assertEquals(FailureReason.COOKIE_EXPIRED, ErrorClassifier.classify(deadLogins.getValue(it), hasCookies = true))
        }
    }

    @Test
    fun `reads Windows' own errors by their number`() {
        fun reason(line: String) = ErrorClassifier.classify(line)
        assertEquals(FailureReason.STORAGE, reason("ERROR: unable to open for writing: [WinError 32] 另一个程序正在使用此文件"))
        assertEquals(FailureReason.STORAGE, reason("ERROR: [WinError 5] Access is denied: 'C:\\w\\a.mp4'"))
        assertEquals(FailureReason.NETWORK, reason("ERROR: <urlopen error [WinError 10054] 远程主机强迫关闭了一个现有的连接。>"))
        assertEquals(FailureReason.NETWORK, reason("ERROR: <urlopen error [Errno 11001] getaddrinfo failed>"))
    }
}
