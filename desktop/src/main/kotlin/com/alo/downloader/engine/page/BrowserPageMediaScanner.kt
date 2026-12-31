package com.alo.downloader.engine.page

import android.util.Log
import com.alo.downloader.core.picker.PageMedia
import com.alo.downloader.core.picker.PageScan
import com.alo.downloader.engine.browser.BackgroundBrowser
import com.alo.downloader.engine.browser.BackgroundBrowserException
import com.alo.downloader.engine.browser.pages
import dagger.Binds
import dagger.Module
import javax.inject.Inject
import javax.inject.Singleton

@Module
abstract class PageMediaScannerModule {
    @Binds
    abstract fun scanner(impl: BrowserPageMediaScanner): PageMediaScanner
}

/** When the browser stops early, a scan returns what it had found so far. */
@Singleton
class BrowserPageMediaScanner @Inject constructor(private val browser: BackgroundBrowser) : PageMediaScanner {
    override suspend fun scan(pageUrl: String, html: String?, timeoutMs: Long): PageScan {
        var found = PageScanRaw(null, emptyList())
        try {
            found = browser.use(cookiePageUrl = pageUrl, timeoutMs = timeoutMs) { use ->
                PageScanWork(use.pages()).run(pageUrl, html, timeoutMs) { found = it }
            }
        } catch (e: BackgroundBrowserException) {
            Log.w(TAG, "background browser stopped during the page scan: ${e.message}")
        }
        return PageMedia.parseScript(pageUrl, found.script, found.network)
    }

    private companion object {
        const val TAG = "PageMediaScanner"
    }
}
