package com.alo.downloader.di

import com.alo.downloader.engine.instagram.InstagramEngine
import com.alo.downloader.engine.instagram.InstagramBrowser
import com.alo.downloader.data.cookie.CookieRepository
import com.alo.downloader.data.db.FileDao
import com.alo.downloader.data.db.TaskDao
import com.alo.downloader.download.DownloadManager
import com.alo.downloader.engine.browser.BackgroundBrowserClient
import com.alo.downloader.engine.gallerydl.GalleryDlEngine
import com.alo.downloader.engine.gallerydl.GalleryDlLister
import com.alo.downloader.engine.page.PageMediaEngine
import com.alo.downloader.engine.page.PageMediaScanner
import com.alo.downloader.engine.ytdlp.ManifestSniffer
import com.alo.downloader.engine.ytdlp.MediaInfoFetcher
import com.alo.downloader.picker.MediaLister
import com.alo.downloader.telegram.TelegramRepository
import com.alo.downloader.update.EngineUpdater
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Access to app singletons from places Hilt cannot inject into, such as instrumented
 * tests that drive the real download pipeline.
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppEntryPoint {
    fun downloadManager(): DownloadManager
    fun taskDao(): TaskDao
    fun fileDao(): FileDao
    fun engineUpdater(): EngineUpdater
    fun telegramRepository(): TelegramRepository
    fun mediaLister(): MediaLister
    fun galleryDlLister(): GalleryDlLister
    fun manifestSniffer(): ManifestSniffer
    fun backgroundBrowser(): BackgroundBrowserClient
    fun mediaInfoFetcher(): MediaInfoFetcher
    fun pageMediaScanner(): PageMediaScanner
    fun pageMediaEngine(): PageMediaEngine

    fun instagramBrowser(): InstagramBrowser

    fun instagramEngine(): InstagramEngine

    fun cookieRepository(): CookieRepository
    fun galleryDlEngine(): GalleryDlEngine
}
