package com.alo.downloader.core.picker

import com.alo.downloader.core.media.PlaylistItems
import com.alo.downloader.core.model.DownloadOptions
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.Platform

/**
 * When ALO asks which of the media behind a link to download, what it ticks by default, and
 * how the choice becomes download options.
 *
 * Only ordinary websites ([Platform.GENERIC]) and Telegram get the picker: pages there often
 * carry icons, ads and stray GIFs next to the media the user wants. Known platforms such as
 * Instagram and X keep downloading a whole post at once.
 */
object PickerRules {
    /** Platforms whose links are listed before downloading. */
    val platforms: Set<Platform> = setOf(Platform.GENERIC, Platform.TELEGRAM)

    /** Below this many pixels on the shorter side, an image is treated as an icon or button. */
    const val SMALL_IMAGE_PX = 200

    /** Images and GIFs smaller than this are treated as decoration. */
    const val SMALL_FILE_BYTES = 20L * 1024

    private val decorationExtensions = setOf("svg", "ico")

    /** Whether links on [platform] are worth listing first at all. */
    fun appliesTo(platform: Platform): Boolean = platform in platforms

    /** Whether to show the picker for a link on [platform] that holds [itemCount] items. */
    fun shouldShow(platform: Platform, itemCount: Int): Boolean = appliesTo(platform) && itemCount > 1

    /**
     * Whether to show the picker for [listing]. What the background browser found is always
     * shown, even a single item: it may be a logo or an ad, so the user decides.
     */
    fun shouldShow(platform: Platform, listing: MediaListing): Boolean =
        if (listing.engine == EngineType.BROWSER) listing.items.isNotEmpty() else shouldShow(platform, listing.items.size)

    /** True for images and GIFs that look like icons, buttons, spacers or tracking pixels. */
    fun isLikelyNoise(item: MediaItem): Boolean {
        if (item.kind != MediaKind.IMAGE && item.kind != MediaKind.GIF) return false
        if (MediaKind.extensionOf(item.url) in decorationExtensions) return true
        val w = item.width
        val h = item.height
        if (w != null && h != null && w > 0 && h > 0 && minOf(w, h) < SMALL_IMAGE_PX) return true
        val size = item.sizeBytes
        return size != null && size in 1 until SMALL_FILE_BYTES
    }

    /**
     * Items ticked when the picker opens: everything except likely noise. If that would leave
     * nothing ticked, everything is ticked instead.
     */
    fun defaultSelection(items: List<MediaItem>): Set<Int> {
        val wanted = items.filterNot(::isLikelyNoise).map { it.index }.toSet()
        return wanted.ifEmpty { items.map { it.index }.toSet() }
    }

    /**
     * Options that download only [selected] items of [listing]. Null when nothing is selected.
     * The selection is bound to the listing's engine (see [DownloadOptions.itemsEngine]).
     */
    fun applySelection(
        options: DownloadOptions,
        listing: MediaListing,
        selected: Collection<Int>,
        /** For page-scan listings: the folder chosen in the picker ("" for none, null for automatic). */
        pageFolder: String? = null,
    ): DownloadOptions? {
        val known = listing.items.map { it.index }.toSet()
        val picked = selected.filter { it in known }
        if (picked.isEmpty()) return null
        if (listing.engine == EngineType.BROWSER) {
            // The browser's finds cannot be numbered again later (the page may change), so the
            // task keeps the picked addresses themselves. The user chose them: no archive check.
            return options.copy(
                downloadPlaylist = false,
                playlistItems = null,
                itemsEngine = EngineType.BROWSER,
                pageMedia = PageMedia.refs(listing, picked),
                pageTitle = listing.title,
                pageFolder = pageFolder,
                useArchive = false,
            )
        }
        return options.copy(
            downloadPlaylist = true,
            playlistItems = PlaylistItems.compress(picked),
            itemsEngine = listing.engine,
            // For engine listings a folder is only used when one was chosen (null: none).
            pageFolder = pageFolder?.takeIf { it.isNotEmpty() },
        )
    }

    /**
     * Engine to force and whether to allow fallbacks for a task. A picked selection only
     * means something to the engine that listed it, so it pins that engine and turns
     * fallback off.
     */
    fun engineRouting(options: DownloadOptions, forced: EngineType?, allowFallback: Boolean): Pair<EngineType?, Boolean> {
        val bound = options.itemsEngine ?: return forced to allowFallback
        return bound to false
    }

    /**
     * The 1-based item numbers [engine] should keep for these options, or null to keep
     * everything. For engines without a native item filter (Telegram).
     */
    fun pickedIndices(options: DownloadOptions, engine: EngineType): Set<Int>? {
        if (options.itemsEngine != engine) return null
        val spec = options.playlistItems?.takeIf { it.isNotBlank() } ?: return null
        return PlaylistItems.parse(spec)
    }
}

/** Short facts about an item for its tile in the picker, e.g. "1920×1080 · 1:05 · 2.4 MB". */
object MediaItemDetails {
    fun resolution(item: MediaItem): String? {
        val w = item.width ?: return null
        val h = item.height ?: return null
        return if (w > 0 && h > 0) "$w×$h" else null
    }

    fun duration(seconds: Long?): String? {
        if (seconds == null || seconds <= 0) return null
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    fun text(item: MediaItem): String = listOfNotNull(
        resolution(item),
        duration(item.durationSeconds),
        item.sizeBytes?.takeIf { it > 0 }?.let(com.alo.downloader.core.util.FileNames::humanSize),
    ).joinToString(" · ")
}
