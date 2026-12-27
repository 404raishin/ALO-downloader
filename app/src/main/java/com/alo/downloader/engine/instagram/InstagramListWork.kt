package com.alo.downloader.engine.instagram

import android.content.Context
import android.util.Log
import com.alo.downloader.core.instagram.InstagramLinks
import com.alo.downloader.core.instagram.InstagramList
import com.alo.downloader.core.instagram.InstagramPage
import com.alo.downloader.core.instagram.ListEnd
import com.alo.downloader.core.instagram.ListPart
import com.alo.downloader.core.model.FailureReason
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

/**
 * Reads the posts of a profile, story or highlight from its page, scrolling on slowly while more
 * are wanted. The page stays open between [load]s, so going on asks the site for nothing twice.
 * Runs in the background browser's process; stops at any login page or check.
 */
class InstagramListWork(context: Context, url: String, private val html: String?) {
    private val target = requireNotNull(InstagramLinks.page(url)) { "not a profile" }
    private val page = SocialPage(context, url)
    private var opened = false
    private var stopped = false

    /** The page's data had no posts ALO could read, so the grid's own links have to do. */
    private var useLinks = false
    private val isStory = target.kind == InstagramLinks.Kind.STORY || target.kind == InstagramLinks.Kind.HIGHLIGHT

    /** Hands over up to [max] posts that are not in [known], in the script's own form, as they appear. */
    suspend fun load(max: Int, known: List<String>, timeoutMs: Long, onPart: (String) -> Unit): ListEnd = withContext(Dispatchers.Main) {
        stopped = false
        if (!opened) {
            opened = true
            page.open(html, onScreen = true)
        }
        withTimeoutOrNull(timeoutMs) { read(max, known, onPart) } ?: end(more = true, null)
    }

    /** Ends a running [load] with what it has. */
    fun stop() {
        stopped = true
    }

    fun close() {
        stopped = true
        page.close()
    }

    private suspend fun read(max: Int, known: List<String>, onPart: (String) -> Unit): ListEnd {
        var given = 0
        var idle = 0
        var ticks = 0
        var last: ListPart? = null
        while (true) {
            // Uneven, like the pauses of someone looking at the pictures.
            delay(Random.nextLong(900, 1_900))
            if (page.rendererGone) return ListEnd(more = true, FailureReason.ENGINE_UNAVAILABLE, "ALO's browser stopped")
            ticks++
            if (ticks >= LINKS_AFTER && (last?.seen ?: 0) == 0 && !isStory) useLinks = true
            val ask = InstagramList.ask(target, max - given, known, links = useLinks, story = isStory && ticks >= ASK_AFTER)
            val text = page.evaluate("window.__aloList && window.__aloList.take($ask)")
            val part = InstagramList.parse(text)
            // Opened again, the page first shows posts ALO already has.
            val moved = part != null && part.seen > (last?.seen ?: 0)
            if (part != null) last = part
            val posts = part?.posts.orEmpty()
            if (posts.isNotEmpty()) {
                given += posts.size
                idle = 0
                onPart(text!!)
            } else if (moved) {
                idle = 0
            } else {
                idle++
            }
            val refused = InstagramPage.refusal(page.raw(null), last)
            if (refused != null) {
                Log.w(TAG, "listing stopped: ${refused.reason} ${refused.message}")
                return ListEnd(more = given > 0 || known.isNotEmpty(), refused.reason, refused.message)
            }
            val hasMore = (part?.left ?: 0) > 0
            if (stopped || given >= max) return end(more = hasMore || last?.hasNext != false, last)
            if (hasMore) continue
            if (isStory && given > 0) return end(more = false, last)
            if (last?.hasNext == false && idle >= DONE_IDLE) return end(more = false, last)
            if (idle >= if ((last?.seen ?: 0) == 0) FIRST_IDLE else STUCK_IDLE) {
                // The site said there is more but shows nothing: logged out, or enough for now.
                val stuck = last?.hasNext == true
                return end(more = stuck, last).copy(
                    reason = if (stuck && !page.raw(null).hadLogin) FailureReason.LOGIN_REQUIRED else null,
                )
            }
            if ((last?.seen ?: 0) > 0) page.evaluate("window.__aloList && window.__aloList.scroll(${Random.nextInt(60, 110) / 100.0})")
        }
    }

    private fun end(more: Boolean, last: ListPart?): ListEnd {
        Log.i(TAG, "listing paused: seen ${last?.seen ?: 0}, more=$more")
        return ListEnd(more)
    }

    private companion object {
        const val TAG = "InstagramList"
        const val ASK_AFTER = 4
        const val LINKS_AFTER = 9

        /** Rounds without a new post before giving up: nothing yet, enough, and nothing more. */
        const val FIRST_IDLE = 18
        const val STUCK_IDLE = 9
        const val DONE_IDLE = 2
    }
}
