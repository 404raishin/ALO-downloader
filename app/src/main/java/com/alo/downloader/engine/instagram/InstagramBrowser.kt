package com.alo.downloader.engine.instagram

import android.os.Bundle
import android.util.Log
import com.alo.downloader.core.instagram.InstagramLinks
import com.alo.downloader.core.instagram.InstagramPage
import com.alo.downloader.core.instagram.InstagramPageRaw
import com.alo.downloader.core.instagram.InstagramPageResult
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.engine.browser.BackgroundBrowserClient
import com.alo.downloader.engine.browser.BackgroundBrowserException
import javax.inject.Inject
import javax.inject.Singleton
import com.alo.downloader.engine.browser.BackgroundBrowserProtocol as P

/** Reads a post through [InstagramPageWork] in the background browser's process (Android 9+). */
@Singleton
class InstagramBrowser @Inject constructor(private val browser: BackgroundBrowserClient) {
    /** [html] is shown as the page instead of loading [url] (tests). */
    suspend fun open(url: String, html: String? = null, timeoutMs: Long = TIMEOUT_MS): InstagramPageResult {
        val args = Bundle().apply {
            putString(P.KEY_PAGE_URL, url)
            putString(P.KEY_HTML, html)
            putLong(P.KEY_TIMEOUT_MS, timeoutMs)
        }
        val out = try {
            // Only the saved login: the app's own browser may still hold an older or another account.
            browser.call(P.OP_INSTAGRAM, args, cookiePageUrl = null, timeoutMs = timeoutMs)
        } catch (e: BackgroundBrowserException) {
            Log.w(TAG, "background browser stopped: ${e.message}")
            return InstagramPageResult.Failed(FailureReason.ENGINE_UNAVAILABLE, "ALO's browser stopped: ${e.message}")
        }
        val finalUrl = out.getString(P.KEY_PAGE_URL)
        val result = InstagramPage.read(
            InstagramPageRaw(
                hadLogin = out.getBoolean(P.KEY_HAD_LOGIN, true),
                script = out.getString(P.KEY_SCRIPT_JSON),
                pageStatus = out.getInt(P.KEY_HTTP_STATUS),
                sessionAlive = out.getBoolean(P.KEY_SESSION_ALIVE),
                finalUrl = finalUrl,
            ),
        )
        if (result is InstagramPageResult.Failed && result.reason == FailureReason.NO_MEDIA && InstagramLinks.page(finalUrl.orEmpty()) != null) {
            return InstagramPageResult.Failed(FailureReason.NO_MEDIA, "This link leads to a profile. Paste its address to pick from it: ${finalUrl?.substringBefore('?')}")
        }
        return result
    }

    /** Opens a profile, story or highlight to read in parts; the caller closes it. */
    fun feed(url: String, html: String? = null) = InstagramFeed(browser, url, html)

    private companion object {
        const val TAG = "InstagramBrowser"
        const val TIMEOUT_MS = 30_000L
    }
}
