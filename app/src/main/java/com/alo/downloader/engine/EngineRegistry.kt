package com.alo.downloader.engine

import com.alo.downloader.core.engine.DownloadEngine
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.router.EngineRouter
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
) {
    private val engines: Map<EngineType, DownloadEngine> = mapOf(
        EngineType.YT_DLP to ytDlp,
        EngineType.GALLERY_DL to galleryDl,
        EngineType.TELEGRAM to telegram,
        EngineType.BROWSER to pageMedia,
    )

    /**
     * Engines to try for a link, in order. [available] leaves out the download methods the user
     * switched off (see [com.alo.downloader.core.router.EngineSwitches]); the result is empty
     * when every method the link could use is off.
     */
    fun plan(
        url: String,
        platform: Platform,
        forced: EngineType?,
        allowFallback: Boolean,
        available: Set<EngineType> = engines.keys,
    ): List<DownloadEngine> =
        EngineRouter.route(url, platform, forced, engines.keys intersect available, allowFallback).mapNotNull(engines::get)
}
