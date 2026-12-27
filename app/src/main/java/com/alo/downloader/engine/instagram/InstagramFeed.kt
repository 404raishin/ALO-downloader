package com.alo.downloader.engine.instagram

import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import android.os.Bundle
import android.util.Log
import com.alo.downloader.core.instagram.InstagramList
import com.alo.downloader.core.instagram.InstagramLinks
import com.alo.downloader.core.instagram.ListEnd
import com.alo.downloader.core.instagram.ListedProfile
import com.alo.downloader.core.model.FailureReason
import com.alo.downloader.engine.browser.BackgroundBrowserClient
import com.alo.downloader.engine.browser.BackgroundBrowserException
import java.util.UUID
import com.alo.downloader.engine.browser.BackgroundBrowserProtocol as P

/**
 * A profile, story or highlight open in the background browser, read in parts. The page lives in
 * the browser's process ([InstagramListWork]); when that process dies, the next [load] opens the
 * page again and passes over the posts it already has. [close] when done.
 */
class InstagramFeed(private val browser: BackgroundBrowserClient, private val url: String, private val html: String? = null) {
    private val id = UUID.randomUUID().toString()
    private val hold = browser.hold()

    var profile = ListedProfile(url, requireNotNull(InstagramLinks.page(url)) { "not a profile" })
        private set

    /** Reads up to [max] more posts; [onPosts] runs on the main thread whenever some arrive. */
    suspend fun load(max: Int, onPosts: (ListedProfile) -> Unit): ListEnd {
        val args = Bundle().apply {
            putString(P.KEY_SESSION, id)
            putString(P.KEY_PAGE_URL, url)
            putString(P.KEY_HTML, html)
            putInt(P.KEY_MAX, max)
            putStringArrayList(P.KEY_KNOWN, ArrayList(profile.posts.map { it.key }))
            putLong(P.KEY_TIMEOUT_MS, TIMEOUT_MS)
        }
        return try {
            val out = browser.call(P.OP_LIST, args, cookiePageUrl = null, timeoutMs = TIMEOUT_MS) { data ->
                val part = InstagramList.parse(data.getString(P.KEY_SCRIPT_JSON)) ?: return@call
                profile += part.posts
                onPosts(profile)
            }
            ListEnd(
                more = out.getBoolean(P.KEY_MORE),
                reason = out.getString(P.KEY_REASON)?.let { name -> FailureReason.entries.firstOrNull { it.name == name } },
                message = out.getString(P.KEY_ERROR),
            )
        } catch (e: BackgroundBrowserException) {
            Log.w(TAG, "listing stopped: ${e.message}")
            ListEnd(more = true, FailureReason.ENGINE_UNAVAILABLE, "ALO's browser stopped: ${e.message}")
        } catch (e: CancellationException) {
            // The page would scroll on with nobody listening.
            withContext(NonCancellable) { stop() }
            throw e
        }
    }

    /** Ends a running [load] with what it has. */
    suspend fun stop() = tell(P.OP_LIST_STOP)

    /** Closes the page, also when a download still keeps the service. */
    fun close() {
        CoroutineScope(Dispatchers.Default).launch {
            tell(P.OP_LIST_CLOSE)
            hold.close()
        }
    }

    private suspend fun tell(op: String) {
        runCatching { browser.call(op, Bundle().apply { putString(P.KEY_SESSION, id) }, cookiePageUrl = null, timeoutMs = 2_000) }
    }

    private companion object {
        const val TAG = "InstagramFeed"
        const val TIMEOUT_MS = 150_000L
    }
}
