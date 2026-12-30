package com.alo.downloader.engine.instagram

import com.alo.downloader.core.instagram.InstagramLinks
import com.alo.downloader.core.instagram.ListEnd
import com.alo.downloader.core.instagram.ListedProfile
import com.alo.downloader.core.model.FailureReason

// Placeholder until the Windows version of this class is written.
class InstagramFeed(url: String) {
    val profile = ListedProfile(url, requireNotNull(InstagramLinks.page(url)) { "not a profile" })

    /** Reads up to [max] more posts; [onPosts] runs on the main thread whenever some arrive. */
    suspend fun load(max: Int, onPosts: (ListedProfile) -> Unit): ListEnd =
        ListEnd(more = false, FailureReason.ENGINE_UNAVAILABLE, "not available")

    suspend fun stop() = Unit

    fun close() = Unit
}
