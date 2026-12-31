package com.alo.downloader.engine.instagram

import android.util.Log
import com.alo.downloader.core.instagram.InstagramPageResult
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.engine.browser.BackgroundBrowser
import com.alo.downloader.engine.browser.BackgroundBrowserException
import javax.inject.Inject
import javax.inject.Singleton

/** Reads a post through [InstagramPageWork] in the hidden browser. */
@Singleton
class InstagramBrowser @Inject constructor(private val browser: BackgroundBrowser) {
    /** [html] is shown as the page instead of loading [url] (tests). */
    suspend fun open(url: String, html: String? = null, timeoutMs: Long = TIMEOUT_MS): InstagramPageResult = try {
        // Only the saved login: the login window may still hold an older or another account.
        browser.use(cookiePageUrl = null, timeoutMs = timeoutMs) { use ->
            InstagramPageWork.result(InstagramPageWork { SocialPage(use, it) }.run(url, html, timeoutMs))
        }
    } catch (e: BackgroundBrowserException) {
        Log.w(TAG, "background browser stopped: ${e.message}")
        InstagramPageResult.Failed(FailureReason.ENGINE_UNAVAILABLE, "ALO's browser stopped: ${e.message}")
    }

    /** Opens a profile, story or highlight to read in parts; the caller closes it. */
    fun feed(url: String, html: String? = null) = InstagramFeed(browser, url, html)

    private companion object {
        const val TAG = "InstagramBrowser"
        const val TIMEOUT_MS = 30_000L
    }
}
