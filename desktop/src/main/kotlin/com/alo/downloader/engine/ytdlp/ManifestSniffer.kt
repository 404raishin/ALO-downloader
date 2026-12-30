package com.alo.downloader.engine.ytdlp

import android.util.Log
import com.alo.downloader.engine.browser.BackgroundBrowser
import com.alo.downloader.engine.browser.BackgroundBrowserException
import com.alo.downloader.engine.browser.pages
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Plays a page in the hidden browser and returns the quality lists its player asked for (see
 * [PageSniffer]). Throws [BackgroundBrowserException] when the browser stops before it saw any.
 */
@Singleton
class ManifestSniffer @Inject constructor(private val browser: BackgroundBrowser) {
    suspend fun sniff(
        pageUrl: String,
        html: String? = null,
        timeoutMs: Long = 25_000,
        settleMs: Long = 4_000,
    ): SniffResult {
        val partial = Collections.synchronizedList(mutableListOf<String>())
        return try {
            browser.use(cookiePageUrl = pageUrl, timeoutMs = timeoutMs) { use ->
                PageSniffer(use.pages()).sniff(pageUrl, html, timeoutMs, settleMs) { partial += it }
            }
        } catch (e: BackgroundBrowserException) {
            if (partial.isEmpty()) throw e
            Log.w(TAG, "background browser stopped after ${partial.size} manifest(s); using them")
            SniffResult(partial.toList(), pageTitle = null)
        }
    }

    private companion object {
        const val TAG = "ManifestSniffer"
    }
}
