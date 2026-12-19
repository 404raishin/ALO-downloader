package com.alo.downloader.engine.page

import com.alo.downloader.core.picker.PageScan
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
    abstract fun scanner(impl: WebViewPageMediaScanner): PageMediaScanner
}
