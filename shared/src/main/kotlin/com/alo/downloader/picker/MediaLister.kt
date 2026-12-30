package com.alo.downloader.picker

import com.alo.downloader.core.instagram.ListedProfile
import android.content.Context
import android.util.Log
import com.alo.downloader.core.engine.ErrorClassifier
import com.alo.downloader.core.instagram.InstagramLinks
import com.alo.downloader.core.instagram.ListEnd
import com.alo.downloader.engine.browser.BrowserProcess
import com.alo.downloader.engine.instagram.InstagramBrowser
import com.alo.downloader.engine.instagram.InstagramFeed
import com.alo.downloader.engine.instagram.InstagramPace
import com.alo.downloader.core.engine.GalleryDlGeneric
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.core.picker.PageMedia
import com.alo.downloader.engine.page.PageMediaScanner
import com.alo.downloader.engine.ytdlp.MediaInfoException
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
    private val scanner: PageMediaScanner,
    private val instagram: InstagramBrowser,
    private val instagramPace: InstagramPace,
) {
    /** Whether [url] should be listed before downloading (setting on, website or Telegram). */
    suspend fun wantsListing(url: String): Boolean =
        (settingsRepository.current().pickMediaItems && PickerRules.appliesTo(PlatformResolver.resolve(url))) || wantsFeed(url)

    /**
     * Whether [url] is a profile or story ALO's own browser lists. That holds whatever the picker
     * setting says: a whole profile is never what someone wants by accident.
     */
    suspend fun wantsFeed(url: String): Boolean {
        if (InstagramLinks.page(url) == null || !BrowserProcess.supported || !settingsRepository.current().instagramBrowser) return false
        // Threads shows public profiles to anyone; Instagram shows a login form.
        return PlatformResolver.resolve(url) == Platform.THREADS || cookies.isLoggedIn(Platform.INSTAGRAM)
    }

    /** Opens [url] in ALO's browser; the caller closes it. */
    fun openFeed(url: String): InstagramFeed = instagram.feed(url)

    /** Posts to list per go; 0 means everything. */
    suspend fun feedLimit(): Int = settingsRepository.current().profileItemLimit

    /** Lists up to [max] more posts, when no download is asking the site; a refused login is marked. */
    suspend fun load(url: String, feed: InstagramFeed, max: Int, onPosts: (ListedProfile) -> Unit): ListEnd {
        instagramPace.start(feed)
        val end = try {
            feed.load(max, onPosts)
        } finally {
            instagramPace.finished()
        }
        if (end.reason != null) instagramPace.forget(feed)
        if (end.reason == FailureReason.COOKIE_EXPIRED) cookies.markExpired(PlatformResolver.resolve(url))
        return end
    }

    /**
     * The listing to show in the picker, or null when the link should simply be downloaded:
     * it holds a single item, nothing could list it, or its numbering is not reliable.
     *
     * When no engine can read a general website at all (both report it unsupported or empty),
     * the page is opened in the background browser as the last fallback ([scanPage]);
     * [onPageScan] is called when that starts, so the UI can say so.
     */
    suspend fun listForPicker(
        url: String,
        options: DownloadOptions,
        forced: EngineType?,
        onPageScan: () -> Unit = {},
    ): MediaListing? {
        val platform = PlatformResolver.resolve(url)
        if (!PickerRules.appliesTo(platform)) return null
        val settings = settingsRepository.current()
        val switches = settings.engineSwitches
        val order = EngineRouter.route(url, platform, forced, switches.routable, settings.engineFallback)
        var nothingFound = true
        for (engine in order) {
            val outcome = try {
                listWith(engine, url, platform, options)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "$engine could not list $url", e)
                Outcome.NotReadable(null)
            }
            when (outcome) {
                is Outcome.Listed -> return outcome.listing.takeIf { PickerRules.shouldShow(platform, it) }
                Outcome.Unpickable -> return null
                is Outcome.NotReadable -> if (outcome.reason !in NOTHING_FOUND) nothingFound = false
            }
        }
        // Last layer: only when the engines found nothing (not when the site refused us or the
        // network failed, which the browser would not fix), and only for general websites.
        if (!nothingFound || forced != null || !switches.pageScan || !PageMedia.scansFor(platform)) return null
        onPageScan()
        return scanPage(url)
    }

    /**
     * The folder to suggest in the picker for items of [url] (`<domain>/<title date>`), or null
     * when the user turned picker folders off.
     */
    suspend fun suggestedFolder(url: String, listing: MediaListing): String? =
        if (settingsRepository.current().pageScanFolders) PageMedia.batchFolder(url, listing.title, System.currentTimeMillis()) else null

    /** Whether the page scan may be offered for [url] (general website, switch on). */
    suspend fun canScan(url: String): Boolean =
        settingsRepository.current().usePageScan && PageMedia.scansFor(PlatformResolver.resolve(url))

    /**
     * Opens [url] in the background browser and lists the images and videos on it, or null when
     * it found none. Results may be smaller copies than the originals (whatever the page shows).
     */
    suspend fun scanPage(url: String): MediaListing? {
        val scan = try {
            scanner.scan(url)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "page scan failed for $url", e)
            return null
        }
        return PageMedia.listing(scan).takeIf { it.items.isNotEmpty() }.also {
            Log.i(TAG, "page scan: ${it?.items?.size ?: 0} item(s)")
        }
    }

    private sealed interface Outcome {
        data class Listed(val listing: MediaListing) : Outcome
        /** The engine reads the link, but its items cannot be picked one by one. */
        data object Unpickable : Outcome
        /** The engine cannot read the link ([reason], when known); the download would move on to the next one. */
        data class NotReadable(val reason: FailureReason?) : Outcome
    }

    private suspend fun listWith(engine: EngineType, url: String, platform: Platform, options: DownloadOptions): Outcome =
        when (engine) {
            EngineType.YT_DLP -> {
                val listOptions = options.copy(downloadPlaylist = true, playlistItems = null, itemsEngine = null)
                ytDlp.fetch(url, listOptions).fold(
                    onSuccess = { Outcome.Listed(MediaListings.fromYtDlp(it)) },
                    onFailure = { Outcome.NotReadable((it as? MediaInfoException)?.error?.reason) },
                )
            }
            EngineType.GALLERY_DL -> {
                val dir = File(context.cacheDir, "list-" + UUID.randomUUID()).apply { mkdirs() }
                try {
                    val cookieFile = cookies.writeCookieFile(platform, dir)
                    when (val r = galleryDl.list(url, options, cookieFile)) {
                        is GalleryDlLister.Result.Listed ->
                            if (r.listing.hasChildLinks) Outcome.Unpickable else Outcome.Listed(r.listing.listing)
                        // Waiting for a running download would take too long; download as usual.
                        GalleryDlLister.Result.Busy -> Outcome.Unpickable
                        is GalleryDlLister.Result.Failed -> {
                            val reason = ErrorClassifier.classify(r.message)
                            if (GalleryDlGeneric.shouldTry(url, platform, reason)) {
                                // No extractor for this site: gallery-dl's generic extractor reads the page's HTML.
                                when (val g = galleryDl.list(GalleryDlGeneric.url(url), options, cookieFile)) {
                                    is GalleryDlLister.Result.Listed -> Outcome.Listed(g.listing.listing)
                                    GalleryDlLister.Result.Busy -> Outcome.Unpickable
                                    is GalleryDlLister.Result.Failed -> Outcome.NotReadable(FailureReason.NO_MEDIA)
                                }
                            } else {
                                Outcome.NotReadable(reason)
                            }
                        }
                    }
                } finally {
                    dir.deleteRecursively()
                }
            }
            EngineType.TELEGRAM -> telegram.list(url, options)?.let { Outcome.Listed(it) } ?: Outcome.NotReadable(null)
            // Never routed: the page scan runs only after the engines above (see listForPicker).
            EngineType.BROWSER, EngineType.INSTAGRAM -> Outcome.NotReadable(null)
        }

    private companion object {
        const val TAG = "MediaLister"

        /** Engine answers that mean "nothing here for me", after which the page scan may run. */
        val NOTHING_FOUND = setOf(FailureReason.UNSUPPORTED_URL, FailureReason.NO_MEDIA)
    }
}
