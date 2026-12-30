package com.alo.downloader.engine.page

import com.alo.downloader.core.picker.PageScan
import dagger.Binds
import dagger.Module
import javax.inject.Inject
import javax.inject.Singleton

interface PageMediaScanner {
    suspend fun scan(pageUrl: String, html: String? = null, timeoutMs: Long = DEFAULT_TIMEOUT_MS): PageScan

    companion object {
        const val DEFAULT_TIMEOUT_MS = 25_000L
    }
}

@Module
abstract class PageMediaScannerModule {
    @Binds
    abstract fun scanner(impl: BrowserPageMediaScanner): PageMediaScanner
}

// Placeholder until the Windows version of this class is written.
@Singleton
class BrowserPageMediaScanner @Inject constructor() : PageMediaScanner {
    override suspend fun scan(pageUrl: String, html: String?, timeoutMs: Long) = PageScan(pageUrl, null, emptyList())
}
