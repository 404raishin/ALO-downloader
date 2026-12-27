package com.alo.downloader.core.router

import com.alo.downloader.core.model.EngineType

/**
 * The user's on/off switches for the three download methods (Settings > Engines): yt-dlp,
 * gallery-dl and the page scan in the background browser. A method that is off is skipped in
 * the chain; the Telegram engine has no switch.
 */
data class EngineSwitches(
    val ytDlp: Boolean = true,
    val galleryDl: Boolean = true,
    val pageScan: Boolean = true,
    /** Read Instagram posts in ALO's browser before trying the engines. */
    val instagramBrowser: Boolean = true,
) {
    /** Engines the router may use. The page scan is not routed; it is offered separately. */
    val routable: Set<EngineType>
        get() = buildSet {
            if (ytDlp) add(EngineType.YT_DLP)
            if (galleryDl) add(EngineType.GALLERY_DL)
            if (instagramBrowser) add(EngineType.INSTAGRAM)
            add(EngineType.TELEGRAM)
            // A task whose items were picked from the page scan always runs: the user chose them.
            add(EngineType.BROWSER)
        }

    /** True when the user turned off every method. */
    val allOff: Boolean get() = !ytDlp && !galleryDl && !pageScan

    /** The engines in [order] that the switches turned off, for the "turned off" message. */
    fun turnedOff(order: List<EngineType>): List<EngineType> = order.filter { it !in routable }

    companion object {
        const val OFF_MESSAGE = "The download methods this link needs are turned off in Settings > Engines"
        const val ALL_OFF_MESSAGE = "All download methods (yt-dlp, gallery-dl, page scan) are turned off in Settings > Engines"
    }
}
