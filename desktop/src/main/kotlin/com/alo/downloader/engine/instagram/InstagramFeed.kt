package com.alo.downloader.engine.instagram

import android.util.Log
import com.alo.downloader.core.instagram.InstagramLinks
import com.alo.downloader.core.instagram.InstagramList
import com.alo.downloader.core.instagram.ListEnd
import com.alo.downloader.core.instagram.ListedProfile
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.engine.browser.BackgroundBrowser
import com.alo.downloader.engine.browser.BackgroundBrowserException
import com.alo.downloader.host.browser.BrowserInstance
import java.io.Closeable

/**
 * A profile, story or highlight open in the hidden browser, read in parts. When the browser ends,
 * the next [load] opens the page again and passes over the posts it already has. [close] when done.
 */
class InstagramFeed(private val browser: BackgroundBrowser, private val url: String, private val html: String? = null) {
    private class Open(val work: InstagramListWork, val browser: BrowserInstance, val keep: Closeable) {
        fun close() {
            work.close()
            keep.close()
        }
    }

    @Volatile private var open: Open? = null
    @Volatile private var closed = false

    var profile = ListedProfile(url, requireNotNull(InstagramLinks.page(url)) { "not a profile" })
        private set

    /** Reads up to [max] more posts; [onPosts] runs on the main thread whenever some arrive. */
    suspend fun load(max: Int, onPosts: (ListedProfile) -> Unit): ListEnd = try {
        browser.use(cookiePageUrl = null, timeoutMs = TIMEOUT_MS) { use ->
            val list = open?.takeIf { it.browser === use.browser }
                ?: Open(InstagramListWork(url, html) { SocialPage(use, it) }, use.browser, use.keepPage()).also { open?.close(); open = it }
            val end = list.work.load(max, profile.posts.map { it.key }, TIMEOUT_MS) { text ->
                InstagramList.parse(text)?.let { part ->
                    profile += part.posts
                    onPosts(profile)
                }
            }
            // Do not go on in a page the site refused; the next round opens it again.
            if (end.reason != null || closed) forget()
            end
        }
    } catch (e: BackgroundBrowserException) {
        Log.w(TAG, "listing stopped: ${e.message}")
        ListEnd(more = true, FailureReason.ENGINE_UNAVAILABLE, "ALO's browser stopped: ${e.message}")
    }

    /** Ends a running [load] with what it has. */
    @Suppress("RedundantSuspendModifier")
    suspend fun stop() {
        open?.work?.stop()
    }

    fun close() {
        closed = true
        forget()
    }

    private fun forget() {
        open?.close()
        open = null
    }

    private companion object {
        const val TAG = "InstagramFeed"
        const val TIMEOUT_MS = 150_000L
    }
}
