package com.alo.downloader.engine.page

import android.content.Context
import android.os.Bundle
import android.util.Log
import com.alo.downloader.core.picker.PageMedia
import com.alo.downloader.core.picker.PageScan
import com.alo.downloader.engine.browser.BackgroundBrowserClient
import com.alo.downloader.engine.browser.BackgroundBrowserException
import com.alo.downloader.engine.browser.BackgroundBrowserProtocol as P
import com.alo.downloader.engine.browser.BrowserProcess
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Opens a page in ALO's background browser and lists the images and videos on it: the last
 * fallback for websites yt-dlp and gallery-dl do not support (see `core.picker.PageMedia`).
 *
 * This is the only entry point the rest of the app uses, so the browser behind it can move
 * (for example into a separate process that copies the user's ALO logins) without touching the
 * picker or the download code.
 */
interface PageMediaScanner {
    /**
     * Loads [pageUrl] with the user's ALO logins, scrolls it and starts its videos (muted), then
     * reports what it found within about [timeoutMs]. When [html] is given it is shown as the page
     * instead of loading [pageUrl] (tests). Never throws for page errors; an empty scan means
     * nothing was found.
     */
    suspend fun scan(pageUrl: String, html: String? = null, timeoutMs: Long = DEFAULT_TIMEOUT_MS): PageScan

    companion object {
        const val DEFAULT_TIMEOUT_MS = 25_000L
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class PageMediaScannerModule {
    @Binds
    abstract fun scanner(impl: BrowserPageMediaScanner): PageMediaScanner
}

/**
 * [PageMediaScanner] on ALO's background browser. On Android 9 and newer the scan runs in the
 * separate browser process (the user's login cookies are copied in first), so a crash there, or
 * in Google Play services, ends only that process: the scan then returns what it had found so
 * far, or nothing. On older Android versions it runs inside the app.
 */
@Singleton
class BrowserPageMediaScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val browser: BackgroundBrowserClient,
) : PageMediaScanner {
    override suspend fun scan(pageUrl: String, html: String?, timeoutMs: Long): PageScan {
        if (!BrowserProcess.supported) {
            val raw = PageScanWork(context).run(pageUrl, html, timeoutMs)
            return PageMedia.parseScript(pageUrl, raw.script, raw.network)
        }
        val args = Bundle().apply {
            putString(P.KEY_PAGE_URL, pageUrl)
            putString(P.KEY_HTML, html)
            putLong(P.KEY_TIMEOUT_MS, timeoutMs)
        }
        var partial: Bundle? = null
        val out = try {
            browser.call(P.OP_SCAN, args, cookiePageUrl = pageUrl, timeoutMs = timeoutMs) { partial = it }
        } catch (e: BackgroundBrowserException) {
            Log.w(TAG, "background browser stopped during the page scan: ${e.message}")
            partial ?: return PageScan(pageUrl, null, emptyList())
        }
        return PageMedia.parseScript(pageUrl, out.getString(P.KEY_SCAN_JSON), out.getStringArrayList(P.KEY_NETWORK).orEmpty())
    }

    private companion object {
        const val TAG = "PageMediaScanner"
    }
}
