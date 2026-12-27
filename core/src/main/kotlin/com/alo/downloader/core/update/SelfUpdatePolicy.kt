package com.alo.downloader.core.update

import com.alo.downloader.core.model.DownloadError
import com.alo.downloader.core.model.EngineType
import com.alo.downloader.core.model.FailureReason

/**
 * Sites change their pages all the time, and the yt-dlp / gallery-dl bundled in the APK go
 * stale within weeks. When a download fails in a way an engine update could fix, ALO updates
 * the engines once and retries, instead of leaving the user with a failure the published
 * engine release already fixes.
 */
object SelfUpdatePolicy {
    /** Do not hit the update servers more than this often from failed downloads. */
    const val MIN_INTERVAL_MS = 6 * 60 * 60 * 1000L

    /** Failures no engine update can fix. */
    private val notFixable = setOf(
        FailureReason.CANCELED,
        FailureReason.STORAGE,
        FailureReason.NETWORK,
        FailureReason.GEO_BLOCKED,
        FailureReason.SITE_BLOCKED,
        FailureReason.COOKIE_EXPIRED,
        FailureReason.ACCOUNT_CHECK,
    )

    private val updatable = setOf(EngineType.YT_DLP, EngineType.GALLERY_DL)

    fun shouldUpdate(error: DownloadError, triedEngines: Collection<EngineType>, lastSelfUpdate: Long, now: Long): Boolean =
        error.reason !in notFixable &&
            triedEngines.any { it in updatable } &&
            now - lastSelfUpdate >= MIN_INTERVAL_MS
}
