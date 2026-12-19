package com.alo.downloader.engine.ytdlp

import android.content.Context
import android.os.Bundle
import android.util.Log
import com.alo.downloader.engine.browser.BackgroundBrowserClient
import com.alo.downloader.engine.browser.BackgroundBrowserException
import com.alo.downloader.engine.browser.BackgroundBrowserProtocol
import com.alo.downloader.engine.browser.BrowserProcess
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** What the hidden browser saw while the page played. */
data class SniffResult(
    /** HLS/DASH manifest URLs the page requested, in request order. */
    val manifests: List<String>,
    /** The page's document title, if it had one. */
    val pageTitle: String?,
)

/**
 * Plays a page in the hidden background browser and returns the quality lists its player asked
 * for (see [PageSniffer]).
 *
 * On Android 9 and newer the browser runs in its own process, so if it (or Google Play services,
 * whose font service WebView uses) crashes, only that process ends: [sniff] throws
 * [com.alo.downloader.engine.browser.BackgroundBrowserException] and the download goes on
 * without the browser. Before each run the user's saved logins are copied into that process.
 * On older Android versions it runs inside the app as before.
 */
@Singleton
class ManifestSniffer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val browser: BackgroundBrowserClient,
) {
    /**
     * Plays [pageUrl] and returns the manifests requested within [timeoutMs]. Stops early once a
     * manifest has been seen and [settleMs] more have passed. When [html] is given it is shown as
     * the page instead of loading [pageUrl] (tests).
     */
    suspend fun sniff(
        pageUrl: String,
        html: String? = null,
        timeoutMs: Long = 25_000,
        settleMs: Long = 4_000,
    ): SniffResult {
        if (!BrowserProcess.supported) {
            return PageSniffer(context).sniff(pageUrl, html, timeoutMs, settleMs)
        }
        val args = Bundle().apply {
            putString(BackgroundBrowserProtocol.KEY_PAGE_URL, pageUrl)
            putString(BackgroundBrowserProtocol.KEY_HTML, html)
            putLong(BackgroundBrowserProtocol.KEY_TIMEOUT_MS, timeoutMs)
            putLong(BackgroundBrowserProtocol.KEY_SETTLE_MS, settleMs)
        }
        val partial = mutableListOf<String>()
        val out = try {
            browser.call(BackgroundBrowserProtocol.OP_SNIFF, args, cookiePageUrl = pageUrl, timeoutMs = timeoutMs) {
                it.getString(BackgroundBrowserProtocol.KEY_MANIFEST)?.let { url -> if (url !in partial) partial += url }
            }
        } catch (e: BackgroundBrowserException) {
            // The browser stopped early (its process died). Keep the quality lists it had
            // already found; with none, the caller goes on without the browser.
            if (partial.isEmpty()) throw e
            Log.w(TAG, "background browser stopped after ${partial.size} manifest(s); using them")
            return SniffResult(partial.toList(), pageTitle = null)
        }
        return SniffResult(
            manifests = out.getStringArrayList(BackgroundBrowserProtocol.KEY_MANIFESTS).orEmpty(),
            pageTitle = out.getString(BackgroundBrowserProtocol.KEY_TITLE),
        )
    }

    private companion object {
        const val TAG = "ManifestSniffer"
    }
}
