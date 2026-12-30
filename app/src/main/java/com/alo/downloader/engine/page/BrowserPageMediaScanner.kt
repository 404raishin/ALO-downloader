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
import com.alo.downloader.engine.browser.WebViewPage
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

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
            val raw = PageScanWork { WebViewPage(context, it) }.run(pageUrl, html, timeoutMs)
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
