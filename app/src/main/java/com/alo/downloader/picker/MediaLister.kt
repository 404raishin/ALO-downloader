package com.alo.downloader.picker

import android.content.Context
import android.util.Log
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.Platform
import com.alo.downloader.core.picker.MediaListing
import com.alo.downloader.core.picker.MediaListings
import com.alo.downloader.core.picker.PickerRules
import com.alo.downloader.core.router.EngineRouter
import com.alo.downloader.core.router.PlatformResolver
import com.alo.downloader.data.cookie.CookieRepository
import com.alo.downloader.data.settings.SettingsRepository
import com.alo.downloader.engine.gallerydl.GalleryDlLister
import com.alo.downloader.engine.ytdlp.MediaInfoFetcher
import com.alo.downloader.telegram.TelegramEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Looks at a website or Telegram link before it is downloaded and lists the media behind it,
 * asking the engines in the same order a download would try them. The first engine that can
 * read the link decides: its listing is what the picked numbers refer to.
 */
@Singleton
class MediaLister @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val cookies: CookieRepository,
    private val ytDlp: MediaInfoFetcher,
    private val galleryDl: GalleryDlLister,
    private val telegram: TelegramEngine,
) {
    /** Whether [url] should be listed before downloading (setting on, website or Telegram). */
    suspend fun wantsListing(url: String): Boolean =
        settingsRepository.current().pickMediaItems && PickerRules.appliesTo(PlatformResolver.resolve(url))

    /**
     * The listing to show in the picker, or null when the link should simply be downloaded:
     * it holds a single item, nothing could list it, or its numbering is not reliable.
     */
    suspend fun listForPicker(url: String, options: DownloadOptions, forced: EngineType?): MediaListing? {
        val platform = PlatformResolver.resolve(url)
        if (!PickerRules.appliesTo(platform)) return null
        val settings = settingsRepository.current()
        val order = EngineRouter.route(url, platform, forced, EngineType.entries.toSet(), settings.engineFallback)
        for (engine in order) {
            val outcome = try {
                listWith(engine, url, platform, options)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "$engine could not list $url", e)
                Outcome.NotReadable
            }
            when (outcome) {
                is Outcome.Listed -> return outcome.listing.takeIf { PickerRules.shouldShow(platform, it.items.size) }
                Outcome.Unpickable -> return null
                Outcome.NotReadable -> continue
            }
        }
        return null
    }

    private sealed interface Outcome {
        data class Listed(val listing: MediaListing) : Outcome
        /** The engine reads the link, but its items cannot be picked one by one. */
        data object Unpickable : Outcome
        /** The engine cannot read the link; the download would move on to the next one. */
        data object NotReadable : Outcome
    }

    private suspend fun listWith(engine: EngineType, url: String, platform: Platform, options: DownloadOptions): Outcome =
        when (engine) {
            EngineType.YT_DLP -> {
                val listOptions = options.copy(downloadPlaylist = true, playlistItems = null, itemsEngine = null)
                ytDlp.fetch(url, listOptions).fold(
                    onSuccess = { Outcome.Listed(MediaListings.fromYtDlp(it)) },
                    onFailure = { Outcome.NotReadable },
                )
            }
            EngineType.GALLERY_DL -> {
                val dir = File(context.cacheDir, "list-" + UUID.randomUUID()).apply { mkdirs() }
                try {
                    when (val r = galleryDl.list(url, options, cookies.writeCookieFile(platform, dir))) {
                        is GalleryDlLister.Result.Listed ->
                            if (r.listing.hasChildLinks) Outcome.Unpickable else Outcome.Listed(r.listing.listing)
                        // Waiting for a running download would take too long; download as usual.
                        GalleryDlLister.Result.Busy -> Outcome.Unpickable
                        is GalleryDlLister.Result.Failed -> Outcome.NotReadable
                    }
                } finally {
                    dir.deleteRecursively()
                }
            }
            EngineType.TELEGRAM -> telegram.list(url, options)?.let { Outcome.Listed(it) } ?: Outcome.NotReadable
        }

    private companion object { const val TAG = "MediaLister" }
}
