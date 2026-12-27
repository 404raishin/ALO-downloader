package com.alo.downloader.engine

import com.alo.downloader.core.engine.DownloadEngine
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.router.EngineRouter
import com.alo.downloader.data.cookie.CookieRepository
import com.alo.downloader.engine.browser.BrowserProcess
import com.alo.downloader.engine.instagram.InstagramEngine
import com.alo.downloader.engine.gallerydl.GalleryDlEngine
import com.alo.downloader.engine.page.PageMediaEngine
import com.alo.downloader.engine.ytdlp.YtDlpEngine
import com.alo.downloader.telegram.TelegramEngine
import javax.inject.Inject
import javax.inject.Singleton

/** Knows every engine and asks [EngineRouter] which ones to try, in order, for a link. */
@Singleton
class EngineRegistry @Inject constructor(
    ytDlp: YtDlpEngine,
    galleryDl: GalleryDlEngine,
    telegram: TelegramEngine,
    pageMedia: PageMediaEngine,
    instagram: InstagramEngine,
    private val cookies: CookieRepository,
) {
    private val engines: Map<EngineType, DownloadEngine> = mapOf(
        EngineType.YT_DLP to ytDlp,
        EngineType.GALLERY_DL to galleryDl,
        EngineType.TELEGRAM to telegram,
        EngineType.BROWSER to pageMedia,
        EngineType.INSTAGRAM to instagram,
    )

    /**
     * Engines to try for a link, in order. [available] leaves out the download methods the user
     * switched off (see [com.alo.downloader.core.router.EngineSwitches]); the result is empty
     * when every method the link could use is off.
     */
    suspend fun plan(
        url: String,
        platform: Platform,
        forced: EngineType?,
        allowFallback: Boolean,
        available: Set<EngineType> = engines.keys,
    ): List<DownloadEngine> {
        val usable = if (platform == Platform.INSTAGRAM && !canBrowseInstagram()) available - EngineType.INSTAGRAM else available
        return EngineRouter.route(url, platform, forced, engines.keys intersect usable, allowFallback).mapNotNull(engines::get)
    }

    /**
     * Logged out, Instagram's page shows only its login form. Before Android 9 the page opens in
     * the app's own browser, which does not get logins imported from a file.
     */
    private suspend fun canBrowseInstagram() = cookies.isLoggedIn(Platform.INSTAGRAM) &&
        (BrowserProcess.supported || cookies.webViewLogin(Platform.INSTAGRAM).isNotEmpty())
}
