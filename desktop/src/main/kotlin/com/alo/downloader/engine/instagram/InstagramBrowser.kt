package com.alo.downloader.engine.instagram

import com.alo.downloader.core.instagram.InstagramPageResult
import com.alo.downloader.core.model.FailureReason
import javax.inject.Inject
import javax.inject.Singleton

// Placeholder until the Windows version of this class is written.
@Singleton
class InstagramBrowser @Inject constructor() {
    suspend fun open(url: String, html: String? = null, timeoutMs: Long = 30_000L): InstagramPageResult =
        InstagramPageResult.Failed(FailureReason.ENGINE_UNAVAILABLE, "not available")

    /** Opens a profile, story or highlight to read in parts; the caller closes it. */
    fun feed(url: String, html: String? = null) = InstagramFeed(url)
}
